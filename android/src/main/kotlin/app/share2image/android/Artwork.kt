package app.share2image.android

import app.share2image.core.TextKey
import android.content.res.Resources
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.ColorSpace
import android.graphics.ImageDecoder
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.text.Layout
import android.text.StaticLayout
import android.text.TextDirectionHeuristics
import android.text.TextPaint
import androidx.core.graphics.createBitmap
import androidx.core.graphics.scale
import androidx.core.graphics.withTranslation
import app.share2image.core.UiLanguage
import app.share2image.core.CardLayout
import app.share2image.core.Geometry
import app.share2image.core.Geometry.COVER_SIZE
import app.share2image.core.Geometry.INSET
import app.share2image.core.ListGeometry
import app.share2image.core.Palette
import app.share2image.core.ShareItem
import app.share2image.core.SpotifyLink
import java.nio.ByteBuffer
import kotlin.math.roundToInt

/** 歌单列表的一行。小封面不可用时保留文字和行号，避免打乱原来的顺序。 */
internal data class DecodedTrack(val title: String, val artist: String, val cover: Bitmap?)

/** 每份内容只解码一次。版式切换和预览重试均可复用这些只读位图，不必保留下载的压缩数据。 */
internal data class DecodedItem(
    val link: SpotifyLink,
    val title: String,
    val subtitle: String,
    val cover: Bitmap,
    val tracks: List<DecodedTrack>,
    val avatar: Bitmap?
)

/** 由 Material 3 主题提供的作品颜色和字阶。取值在绘制前确定，手机字号不会改变导出的像素。 */
internal data class CardStyle(
    val surface: Int,
    val title: Int,
    val artist: Int,
    val typeSteps: List<Pair<Float, Float>>
)

/** 一次绘图所需的完整输入。只有「仅卡片」才允许 background 为空。 */
internal data class RenderRequest(
    val item: DecodedItem,
    val layout: CardLayout,
    val frame: Frame,
    val background: Int?,
    val style: CardStyle,
    val language: UiLanguage = UiLanguage.CHINESE
) {
    val subtitle get() = language.subtitle(item.link, item.subtitle)
    val width: Int get() = layout.width(frame.cardOnly)
    val height: Int get() = layout.height(frame.cardOnly)
}

/** 负责把压缩图片变成像素、提取封面色和绘制最终分享卡。所有方法均在后台执行。 */
internal object Artwork {
    // 本地只定义解码、分析的限制与文字行距。其他画面尺寸从双端共用的 Geometry 读取。
    private const val MAX_SOURCE_EDGE = 8192
    private const val MAX_DECODED_EDGE = 1536
    private const val PALETTE_EDGE = 512
    private const val LINE_GAP = 6
    private var brandLogo: Bitmap? = null

    /** 主封面必须有效。只为能显示列表的歌单解码头像和前四行缩略图。 */
    fun decode(item: ShareItem): DecodedItem {
        require(item.title.isNotBlank() && item.subtitle.isNotBlank()) { TextKey.MISSING_METADATA.id }
        require(item.title.length <= 1024 && item.subtitle.length <= 1024) { TextKey.METADATA_LENGTH.id }
        val cover = decodeImage(item.cover, MAX_DECODED_EDGE)
        val tracks = if (item.canList) item.tracks.take(ListGeometry.MAX_TRACKS).map { row ->
            DecodedTrack(row.title, row.artist, thumbnail(row.cover, ListGeometry.THUMB))
        } else emptyList()
        val avatar = if (item.canList) thumbnail(item.avatar, ListGeometry.AVATAR) else null
        return DecodedItem(item.link, item.title.trim(), item.subtitle.trim(), cover, tracks, avatar)
    }

    /** 只分配缩略图实际需要的像素。可选图片缺失或损坏时不影响歌单其余部分。 */
    private fun thumbnail(bytes: ByteArray?, edge: Float): Bitmap? {
        if (bytes == null) return null
        return try {
            decodeImage(bytes, edge.toInt())
        } catch (_: Exception) {
            null
        }
    }

    /** 先从文件头检查尺寸，再按用途解码到受控大小，避免小文件解压成异常大的位图。 */
    private fun decodeImage(bytes: ByteArray, maxEdge: Int): Bitmap {
        require(bytes.size in 1..(8 * 1024 * 1024)) { TextKey.COVER_FILE.id }
        val source = ImageDecoder.createSource(ByteBuffer.wrap(bytes))
        val image = ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
            val w = info.size.width
            val h = info.size.height
            require(w in 1..MAX_SOURCE_EDGE && h in 1..MAX_SOURCE_EDGE && w.toLong() * h <= 40_000_000L) {
                TextKey.COVER_SIZE.id
            }
            // 软件位图既可以读取像素，也可以在后台 Canvas 内再次绘制。
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            decoder.setTargetColorSpace(ColorSpace.get(ColorSpace.Named.SRGB))
            val edge = maxOf(w, h)
            if (edge > maxEdge) {
                val scale = maxEdge.toDouble() / edge
                decoder.setTargetSize((w * scale).roundToInt().coerceAtLeast(1),
                    (h * scale).roundToInt().coerceAtLeast(1))
            }
        }
        require(hasVisiblePixels(image)) { TextKey.COVER_TRANSPARENT.id }
        return image
    }

    /** 逐行寻找可见像素。只用一行的内存，且不透明图片不用额外扫描。 */
    private fun hasVisiblePixels(image: Bitmap): Boolean {
        if (!image.hasAlpha()) return true
        val row = IntArray(image.width)
        for (y in 0 until image.height) {
            image.getPixels(row, 0, row.size, 0, y, row.size, 1)
            if (row.any { (it ushr 24) > 0 }) return true
        }
        return false
    }

    /** 把主封面等比例缩到最长边不超过 512 像素，向双端共用的算法提供同一格式的像素数组。 */
    fun analyze(cover: Bitmap): List<Int> {
        val ratio = minOf(1.0, PALETTE_EDGE.toDouble() / maxOf(cover.width, cover.height))
        val width = (cover.width * ratio).roundToInt().coerceAtLeast(1)
        val height = (cover.height * ratio).roundToInt().coerceAtLeast(1)
        val sample = cover.scale(width, height, filter = true)
        val pixels = IntArray(width * height)
        try {
            sample.getPixels(pixels, 0, width, 0, 0, width, height)
        } finally {
            // 缩放前后尺寸相同时 Android 可能直接返回封面本身，原封面还要用，不能回收。
            if (sample !== cover) sample.recycle()
        }
        return Palette.extract(pixels).distinct().take(6).also { require(it.isNotEmpty()) }
    }

    /** 按指定范围生成一次完整图片。UI 等比缩小这张图，点击保存时直接把同一张图编码为 PNG。 */
    fun render(resources: Resources, request: RenderRequest): Bitmap {
        require((request.frame == Frame.FULL) == (request.background != null)) { TextKey.BACKGROUND_MISMATCH.id }
        val list = request.layout == CardLayout.LIST
        require(!list || (request.item.link is SpotifyLink.Playlist && request.item.tracks.isNotEmpty())) {
            TextKey.NO_TRACKS.id
        }
        val output = createBitmap(request.width, request.height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(output)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)

        // 画布默认透明。整图先绘制外框；仅卡片不创建外围留白，两者的内卡都从本地坐标 (0,0) 开始。
        request.background?.let { background ->
            val radius = if (list) ListGeometry.OUTER_RADIUS else Geometry.OUTER_RADIUS
            paint.color = if (list) Geometry.tint(background, 50) else background
            canvas.drawRoundRect(0f, 0f, request.width.toFloat(), request.height.toFloat(), radius, radius, paint)
            if (list) canvas.translate(ListGeometry.MARGIN.toFloat(), ListGeometry.MARGIN.toFloat())
            else canvas.translate(Geometry.LEFT.toFloat(), Geometry.TOP.toFloat())
        }
        if (list) {
            drawTrackList(canvas, request, paint)
        } else {
            // 歌曲沿用原来的深色内卡。专辑和歌单封面卡根据已选择的底色生成同色系深色。
            paint.color = if (request.item.link is SpotifyLink.Track) request.style.surface
                else Geometry.tint(request.background, 30)
            canvas.drawRoundRect(0f, 0f, Geometry.CARD_WIDTH.toFloat(), Geometry.CARD_HEIGHT.toFloat(),
                Geometry.CARD_RADIUS, Geometry.CARD_RADIUS, paint)
            drawCover(canvas, request.item.cover, paint, INSET, Geometry.COVER_TOP,
                COVER_SIZE.toFloat(), Geometry.COVER_RADIUS)
            drawLabels(canvas, request)
        }
        drawBrand(canvas, resources, paint, list)
        return output
    }

    /** 保留封面内容和长宽比，非正方形的封面居中显示，空余部分露出深色内卡。 */
    internal fun drawCover(
        canvas: Canvas, cover: Bitmap, paint: Paint, x: Float, y: Float, side: Float, radius: Float
    ) {
        val ratio = side / maxOf(cover.width, cover.height)
        val width = cover.width * ratio
        val height = cover.height * ratio
        val left = x + (side - width) / 2
        val top = y + (side - height) / 2
        val bounds = RectF(left, top, left + width, top + height)
        // 使用抗锯齿圆角遮罩，在不拉伸位图的情况下让四角保持平滑。
        val shader = android.graphics.BitmapShader(cover, android.graphics.Shader.TileMode.CLAMP,
            android.graphics.Shader.TileMode.CLAMP)
        val transform = android.graphics.Matrix()
        transform.setScale(ratio, ratio)
        transform.postTranslate(left, top)
        shader.setLocalMatrix(transform)
        paint.shader = shader
        canvas.drawRoundRect(bounds, radius, radius, paint)
        paint.shader = null
    }

    /** 竖版标题和署名从较大的主题字阶开始试排，自动换行，所有字阶都放不下时停止导出并提示。 */
    private fun drawLabels(canvas: Canvas, request: RenderRequest) {
        val style = request.style
        val availableHeight = Geometry.TEXT_BOTTOM - Geometry.TEXT_TOP
        for ((titleSize, artistSize) in style.typeSteps) {
            val title = layout(request.item.title, titleSize, style.title, bold = true)
            val artist = layout(request.subtitle, artistSize, style.artist, bold = false)
            val height = title.height + LINE_GAP + artist.height
            if (height > availableHeight) continue
            if (!fitsWidth(title) || !fitsWidth(artist)) continue
            // 行数较少时，让整组文字在封面和底部标志之间垂直居中。
            val top = Geometry.TEXT_TOP + (availableHeight - height) / 2f
            // 离开这个作用域时自动恢复坐标原点，确保下一步绘制的标志不会跟着文字偏移。
            canvas.withTranslation(INSET, top) {
                title.draw(this)
                translate(0f, title.height.toFloat() + LINE_GAP)
                artist.draw(this)
            }
            return
        }
        throw IllegalArgumentException(TextKey.TITLE_LAYOUT.id)
    }

    /** 交给 Android 的文字排版引擎处理中文、组合字符、表情和从右到左的语言。 */
    private fun layout(text: String, size: Float, color: Int, bold: Boolean): StaticLayout {
        val paint = TextPaint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
            this.color = color
            textSize = size
            typeface = if (bold) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
        }
        return StaticLayout.Builder.obtain(text, 0, text.length, paint, COVER_SIZE)
            .setTextDirection(TextDirectionHeuristics.FIRSTSTRONG_LTR)
            .setAlignment(Layout.Alignment.ALIGN_NORMAL)
            .setIncludePad(false)
            .setUseLineSpacingFromFallbacks(true)
            .build()
    }

    /** 特殊字形可能比整行更宽，因此除了总高度还要逐行检查宽度。 */
    private fun fitsWidth(text: StaticLayout): Boolean =
        (0 until text.lineCount).all { line -> text.getLineMax(line) <= COVER_SIZE }

    /** 内置标识在 drawable-nodpi 下且没有主题变体。首次使用按 1/8 解码，后续绘图共享只读位图。 */
    @Synchronized
    private fun brand(resources: Resources): Bitmap {
        brandLogo?.let { return it }
        val options = BitmapFactory.Options().apply {
            inSampleSize = 8
            inScaled = false
        }
        return requireNotNull(BitmapFactory.decodeResource(resources, R.drawable.spotify_brand, options)) {
            TextKey.LOGO_LOAD.id
        }.also { brandLogo = it }
    }

    /** 两种版式使用同一张标识，按各自的尺寸和位置绘制。 */
    private fun drawBrand(canvas: Canvas, resources: Resources, paint: Paint, list: Boolean) {
        val rect = if (list) {
            val edge = ListGeometry.SIDE - ListGeometry.INSET
            RectF(edge - ListGeometry.BRAND_WIDTH, edge - ListGeometry.BRAND_HEIGHT, edge, edge)
        } else {
            RectF(INSET, Geometry.BRAND_TOP, INSET + Geometry.BRAND_WIDTH,
                Geometry.BRAND_TOP + Geometry.BRAND_HEIGHT)
        }
        canvas.drawBitmap(brand(resources), null, rect, paint)
    }
}
