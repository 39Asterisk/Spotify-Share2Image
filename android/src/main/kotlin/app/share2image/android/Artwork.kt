package app.share2image.android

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
import app.share2image.core.Geometry
import app.share2image.core.Geometry.COVER_SIZE
import app.share2image.core.Geometry.INSET
import app.share2image.core.Palette
import app.share2image.core.Track
import java.nio.ByteBuffer
import kotlin.math.roundToInt

/** 由 Material 3 主题提供的作品颜色和字阶。取值在绘制前确定，手机字号不会改变导出的像素。 */
internal data class CardStyle(
    val surface: Int,
    val title: Int,
    val artist: Int,
    val typeSteps: List<Pair<Float, Float>>
)

/** 一次绘图所需的完整输入。只有「仅卡片」才允许 background 为空。 */
internal data class RenderRequest(
    val song: Song,
    val frame: Frame,
    val background: Int?,
    val style: CardStyle
)

/** 负责把压缩图片变成像素、提取封面色和绘制最终分享卡。所有方法均在后台执行。 */
internal object Artwork {
    // 本地只定义解码、分析的限制与文字行距。其他画面尺寸从双端共用的 Geometry 读取。
    private const val MAX_SOURCE_EDGE = 8192
    private const val MAX_DECODED_EDGE = 1536
    private const val PALETTE_EDGE = 512
    private const val LINE_GAP = 6

    /** 先从文件头检查尺寸，再解码到受控大小，避免小文件解压成异常大的位图。 */
    fun decode(track: Track): Song {
        require(track.title.isNotBlank() && track.artist.isNotBlank()) { "缺少歌名或艺人信息。" }
        require(track.title.length <= 1024 && track.artist.length <= 1024) { "曲目信息超出可处理长度。" }
        require(track.cover.size in 1..(8 * 1024 * 1024)) { "封面文件无效或体积过大。" }

        val source = ImageDecoder.createSource(ByteBuffer.wrap(track.cover))
        val image = ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
            val w = info.size.width
            val h = info.size.height
            require(w in 1..MAX_SOURCE_EDGE && h in 1..MAX_SOURCE_EDGE && w.toLong() * h <= 40_000_000L) {
                "原始封面尺寸超出安全范围。"
            }
            // 软件位图既可以读取像素，也可以在后台 Canvas 内再次绘制。
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            decoder.setTargetColorSpace(ColorSpace.get(ColorSpace.Named.SRGB))
            val edge = maxOf(w, h)
            if (edge > MAX_DECODED_EDGE) {
                val scale = MAX_DECODED_EDGE.toDouble() / edge
                decoder.setTargetSize((w * scale).roundToInt().coerceAtLeast(1),
                    (h * scale).roundToInt().coerceAtLeast(1))
            }
        }
        require(hasVisiblePixels(image)) { "封面完全透明，无法生成歌曲卡。" }
        return Song(track.id, track.title.trim(), track.artist.trim(), image)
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

    /** 把专辑封面等比例缩到最长边 512 像素，向双端共用的算法提供同一格式的像素数组。 */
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
        val frame = request.frame
        require((frame == Frame.FULL) == (request.background != null)) { "底图状态与导出范围不匹配。" }
        val output = createBitmap(frame.width, frame.height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(output)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)

        // 画布默认透明。整图先绘制外框；仅卡片不创建外围留白，两者的内卡都从本地坐标 (0,0) 开始。
        request.background?.let { background ->
            paint.color = background
            canvas.drawRoundRect(0f, 0f, frame.width.toFloat(), frame.height.toFloat(),
                Geometry.OUTER_RADIUS, Geometry.OUTER_RADIUS, paint)
            canvas.translate(Geometry.LEFT.toFloat(), Geometry.TOP.toFloat())
        }
        paint.color = request.style.surface
        canvas.drawRoundRect(0f, 0f, Frame.CARD.width.toFloat(), Frame.CARD.height.toFloat(),
            Geometry.CARD_RADIUS, Geometry.CARD_RADIUS, paint)
        drawCover(canvas, request.song.cover, paint)
        drawLabels(canvas, request)
        drawBrand(canvas, resources, paint)
        return output
    }

    /** 保留封面内容和长宽比，非正方形的封面居中显示，空余部分露出深色内卡。 */
    private fun drawCover(canvas: Canvas, cover: Bitmap, paint: Paint) {
        val ratio = COVER_SIZE.toFloat() / maxOf(cover.width, cover.height)
        val width = cover.width * ratio
        val height = cover.height * ratio
        val left = INSET + (COVER_SIZE - width) / 2
        val top = Geometry.COVER_TOP + (COVER_SIZE - height) / 2
        val bounds = RectF(left, top, left + width, top + height)
        // 使用抗锯齿圆角遮罩，在不拉伸位图的情况下让四角保持平滑。
        val shader = android.graphics.BitmapShader(cover, android.graphics.Shader.TileMode.CLAMP,
            android.graphics.Shader.TileMode.CLAMP)
        val transform = android.graphics.Matrix()
        transform.setScale(ratio, ratio)
        transform.postTranslate(left, top)
        shader.setLocalMatrix(transform)
        paint.shader = shader
        canvas.drawRoundRect(bounds, Geometry.COVER_RADIUS, Geometry.COVER_RADIUS, paint)
        paint.shader = null
    }

    /** 从较大的主题字阶开始试排；长歌名自动换行，所有字阶都放不下时停止导出并提示。 */
    private fun drawLabels(canvas: Canvas, request: RenderRequest) {
        val style = request.style
        val availableHeight = Geometry.TEXT_BOTTOM - Geometry.TEXT_TOP
        for ((titleSize, artistSize) in style.typeSteps) {
            val title = layout(request.song.title, titleSize, style.title, bold = true)
            val artist = layout(request.song.artist, artistSize, style.artist, bold = false)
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
        throw IllegalArgumentException("歌名或艺人名称过长，当前版式放不下完整文字。")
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

    /** 原始标识分辨率很高。先按 1/8 解码，再按双端约定的标识尺寸绘制，避免浪费内存。 */
    private fun drawBrand(canvas: Canvas, resources: Resources, paint: Paint) {
        val options = BitmapFactory.Options().apply {
            inSampleSize = 8
            inScaled = false
        }
        val logo = requireNotNull(BitmapFactory.decodeResource(resources, R.drawable.spotify_brand, options)) {
            "无法读取应用内置标识。"
        }
        try {
            val rect = RectF(INSET, Geometry.BRAND_TOP, INSET + Geometry.BRAND_WIDTH,
                Geometry.BRAND_TOP + Geometry.BRAND_HEIGHT)
            canvas.drawBitmap(logo, null, rect, paint)
        } finally {
            // 当前 Canvas 是同步写入软件位图，绘制完成后临时资源可以立即释放。
            logo.recycle()
        }
    }
}
