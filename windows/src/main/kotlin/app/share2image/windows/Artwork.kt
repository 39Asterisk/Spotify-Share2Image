package app.share2image.windows

import app.share2image.core.TextKey
import app.share2image.core.UiLanguage
import app.share2image.core.CardLayout
import app.share2image.core.Geometry
import app.share2image.core.ListGeometry
import app.share2image.core.Palette
import app.share2image.core.ShareItem
import app.share2image.core.SpotifyLink
import org.jetbrains.skia.*
import org.jetbrains.skia.paragraph.FontCollection
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.min
import kotlin.math.roundToInt

/** 主封面只解码一次。两个版式按需缓存不可变的内容层，换色时只需合成背景。 */
class Artwork(val item: ShareItem) : AutoCloseable {
    private val cover = decodeCover(item.cover)
    private var portrait: Bitmap? = null
    private var list: Bitmap? = null
    private var layerLanguage = UiLanguage.CHINESE
    val colors: List<Int> by lazy(this) {
        check(!cover.isClosed) { TextKey.COVER_RELEASED.id }
        val pixels = coverPixels(cover)
        Palette.forResource(item.link, Palette.extract(pixels))
    }

    /** 共享只读像素，工具栏和绘制缓存各自持有独立的 Skia 句柄。 */
    @Synchronized
    internal fun coverBitmap(): Bitmap {
        check(!cover.isClosed) { TextKey.COVER_RELEASED.id }
        return cover.makeClone()
    }

    /** 命令行只编码最终的合成图。界面预览无需经过 PNG。 */
    fun png(index: Int?, layout: CardLayout = item.defaultLayout): ByteArray =
        render(index, layout).use { it.pngBytes() }

    /** null 表示仅卡片，不触发取色。歌曲保持原有内卡颜色，专辑和歌单内卡跟随选色。 */
    @Synchronized
    internal fun render(index: Int?, layout: CardLayout, language: UiLanguage = UiLanguage.CHINESE): Bitmap {
        check(!cover.isClosed) { TextKey.COVER_RELEASED.id }
        val square = layout == CardLayout.LIST
        require(!square || item.canList) { TextKey.NO_TRACKS.id }
        if (item.link is SpotifyLink.Playlist && layerLanguage != language) {
            portrait?.close()
            list?.close()
            portrait = null
            list = null
            layerLanguage = language
        }
        val localized = item.copy(subtitle = language.subtitle(item.link, item.subtitle))
        val layer = if (square) {
            list ?: drawList(localized, cover).also { list = it }
        } else {
            portrait ?: drawCard(localized, cover).also { portrait = it }
        }
        if (item.link is SpotifyLink.Track && index == null) return layer.makeClone()
        val background = index?.let { colors.getOrNull(it) ?: throw IOException(TextKey.COLOR_INVALID.id) }
        val width = layout.width(index == null)
        val height = layout.height(index == null)
        return makeBitmap(width, height) { canvas ->
            if (background != null) {
                val radius = if (square) ListGeometry.OUTER_RADIUS else Geometry.OUTER_RADIUS
                val fill = if (square) Geometry.tint(background, 50) else background
                canvas.roundedPanel(width, height, radius, fill)
                canvas.translate((width - layout.width(true)) / 2f, (height - layout.height(true)) / 2f)
            }
            if (square) canvas.listBackground(background)
            else if (item.link !is SpotifyLink.Track) {
                canvas.roundedPanel(Geometry.CARD_WIDTH, Geometry.CARD_HEIGHT, Geometry.CARD_RADIUS, Geometry.tint(background, 30))
            }
            Image.makeFromBitmap(layer).use { canvas.drawImage(it, 0f, 0f) }
        }
    }

    /** 等待正在进行的合成结束再释放缓存。已经交给界面或保存任务的快照仍然有效。 */
    @Synchronized
    override fun close() {
        if (cover.isClosed) return
        portrait?.close()
        list?.close()
        cover.close()
    }
}

/** 对点击保存时选中的不可变位图编码，不重新绘制或查询当前界面状态。 */
internal fun Bitmap.pngBytes(): ByteArray = Image.makeFromBitmap(this).use { image ->
    image.encodeToData(EncodedImageFormat.PNG)?.use { it.bytes } ?: throw IOException(TextKey.PNG_ENCODE.id)
}

/** 直接在预乘透明位图上绘制。完成后冻结像素，调用方持有并管理返回的句柄。 */
private fun makeBitmap(width: Int, height: Int, draw: (Canvas) -> Unit): Bitmap {
    Bitmap().use { bitmap ->
        if (!bitmap.allocN32Pixels(width, height)) throw IOException(TextKey.DRAWING_MEMORY.id)
        Canvas(bitmap).use { canvas ->
            canvas.clear(Color.TRANSPARENT)
            draw(canvas)
        }
        return bitmap.setImmutable().makeClone()
    }
}

/** 用抗锯齿圆角填充整个画布，四个角的外侧保持透明。 */
private fun Canvas.roundedPanel(width: Int, height: Int, radius: Float, fill: Int) {
    Paint().use { paint ->
        paint.color = fill
        paint.isAntiAlias = true
        drawRRect(RRect.makeXYWH(0f, 0f, width.toFloat(), height.toFloat(), radius), paint)
    }
}

/** 以完整原图为来源，等比例缩放，避免专辑封面被剪切或拉长。 */
private fun Canvas.fit(image: Image, left: Float, top: Float, width: Float, height: Float) {
    val scale = min(width / image.width, height / image.height)
    val w = scale * image.width
    val h = scale * image.height
    val target = Rect.makeXYWH(left + (width - w) / 2, top + (height - h) / 2, w, h)
    val source = Rect.makeWH(image.width.toFloat(), image.height.toFloat())
    // 大图缩小很多时先分层过滤，避免细线和小字边缘出现锯齿。
    val sampling = if (scale < 0.5f) FilterMipmap(FilterMode.LINEAR, MipmapMode.LINEAR)
        else SamplingMode.MITCHELL
    drawImageRect(image, source, target, sampling, null, true)
}

/** 先检查尺寸再实际解码，防止损坏的压缩流或完全透明的图片留下空白。 */
private fun decodeCover(bytes: ByteArray): Bitmap {
    val image = try {
        Image.makeFromEncoded(bytes)
    } catch (e: Exception) {
        throw IOException(TextKey.COVER_DECODE.id, e)
    }
    image.use {
        if (image.width !in 1..4096 || image.height !in 1..4096) {
            throw IOException(TextKey.COVER_DIMENSIONS.id)
        }
        Bitmap.makeFromImage(image).use { bitmap ->
            if (!image.isOpaque) {
                val raw = bitmap.readPixels() ?: throw IOException(TextKey.PIXELS_READ.id)
                require((3 until raw.size step 4).any { raw[it].toInt() != 0 }) { TextKey.TRANSPARENT_IMAGE.id }
            }
            return bitmap.setImmutable().makeClone()
        }
    }
}

/** 在方形范围内等比画图。半径为边长的一半时就是圆形头像，绘制后恢复原有裁剪区域。 */
private fun Canvas.squareImage(bitmap: Bitmap, left: Float, top: Float, side: Float, radius: Float) {
    save()
    try {
        clipRRect(RRect.makeXYWH(left, top, side, side, radius), true)
        Image.makeFromBitmap(bitmap).use { fit(it, left, top, side, side) }
    } finally {
        restore()
    }
}

/** 将缩略图转成核心要求的非预乘 ARGB，避免半透明像素被错误当作深色。 */
private fun coverPixels(cover: Bitmap): IntArray = Image.makeFromBitmap(cover).use { image ->
    val scale = min(1f, 512f / maxOf(image.width, image.height))
    val w = (image.width * scale).roundToInt().coerceAtLeast(1)
    val h = (image.height * scale).roundToInt().coerceAtLeast(1)
    makeBitmap(w, h) { it.fit(image, 0f, 0f, w.toFloat(), h.toFloat()) }.use { bitmap ->
        val info = ImageInfo(w, h, ColorType.BGRA_8888, ColorAlphaType.UNPREMUL)
        val raw = bitmap.readPixels(info, w * 4, 0, 0) ?: throw IOException(TextKey.EXTRACT_ERROR.id)
        val argb = IntArray(w * h)
        ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN).asIntBuffer().get(argb)
        argb
    }
}

/** 读取打包进应用的标识，找不到时明确报错，避免发布出缺失资源的成品。 */
private val brand by lazy {
    Artwork::class.java.getResourceAsStream("/spotify_brand.png")?.use { it.readBytes() }
        ?: throw IOException(TextKey.LOGO_MISSING.id)
}

/** 竖版沿用原卡片尺寸。单曲直接画出完整内卡，专辑和歌单保留透明背景，合成时再染色。 */
private fun drawCard(item: ShareItem, cover: Bitmap): Bitmap = makeBitmap(Geometry.CARD_WIDTH, Geometry.CARD_HEIGHT) { canvas ->
    if (item.link is SpotifyLink.Track) {
        canvas.roundedPanel(Geometry.CARD_WIDTH, Geometry.CARD_HEIGHT, Geometry.CARD_RADIUS, Color.makeRGB(21, 22, 27))
    }
    canvas.squareImage(cover, Geometry.INSET, Geometry.COVER_TOP, Geometry.COVER_SIZE.toFloat(), Geometry.COVER_RADIUS)
    drawCredits(canvas, item.title, item.subtitle)
    Image.makeFromEncoded(brand).use { logo ->
        canvas.fit(logo, Geometry.INSET, Geometry.BRAND_TOP, Geometry.BRAND_WIDTH, Geometry.BRAND_HEIGHT)
    }
}

/** 上方保留底图的色相，向下渐变到深灰。圆角直接绘制在透明画布上，仅卡片四角仍透明。 */
private fun Canvas.listBackground(background: Int?) {
    val side = ListGeometry.SIDE.toFloat()
    val colors = intArrayOf(ListGeometry.topColor(background), ListGeometry.BOTTOM)
    Shader.makeLinearGradient(Point(0f, 0f), Point(0f, side), colors).use { gradient ->
        Paint().use { paint ->
            paint.isAntiAlias = true
            paint.shader = gradient
            drawRRect(RRect.makeXYWH(0f, 0f, side, side, ListGeometry.RADIUS), paint)
        }
    }
}

/** 头像和曲目小图可选。失效时交给调用方隐藏头像或显示序号，不影响主封面与其他曲目。 */
private fun Canvas.optionalPicture(bytes: ByteArray?, x: Float, y: Float, side: Float, radius: Float): Boolean {
    if (bytes == null) return false
    return try {
        decodeCover(bytes).use { squareImage(it, x, y, side, radius) }
        true
    } catch (_: Exception) {
        false
    }
}

/** 在透明内容层逐渐减弱第四行底部的不透明度。随后单独绘制标识，确保它不受渐隐影响。 */
private fun Canvas.fadeLastRow() {
    val start = ListGeometry.FADE_START
    val end = ListGeometry.FADE_END
    val colors = intArrayOf(Color.TRANSPARENT, Color.makeARGB(192, 0, 0, 0))
    Shader.makeLinearGradient(Point(0f, start), Point(0f, end), colors).use { gradient ->
        Paint().use { paint ->
            paint.shader = gradient
            paint.blendMode = BlendMode.DST_OUT
            drawRect(Rect.makeXYWH(0f, start, ListGeometry.SIDE.toFloat(), end - start), paint)
        }
    }
}

/** 画出方形歌单内容层。复用一套字体，按原始顺序展示最多四首歌，不足四首不补假数据。 */
private fun drawList(item: ShareItem, cover: Bitmap): Bitmap = with(ListGeometry) {
    makeBitmap(SIDE, SIDE) { canvas ->
        canvas.squareImage(cover, INSET, INSET, COVER, 16f)
        FontCollection().use { fonts ->
            fonts.setDefaultFontManager(FontMgr.default)
            canvas.listLine(fonts, item.title, HEADER_X, TITLE_Y, TITLE_SIZE.toInt(), bold = true)
            val hasAvatar = canvas.optionalPicture(item.avatar, HEADER_X, OWNER_Y - AVATAR / 2, AVATAR, AVATAR / 2)
            val ownerLeft = if (hasAvatar) HEADER_X + AVATAR + 16f else HEADER_X
            canvas.listLine(fonts, item.subtitle, ownerLeft, OWNER_Y, OWNER_SIZE.toInt(), Color.makeRGB(232, 234, 238))

            item.tracks.take(MAX_TRACKS).forEachIndexed { index, track ->
                val top = ROW_TOP + ROW_STEP * index
                if (!canvas.optionalPicture(track.cover, INSET, top, THUMB, 10f)) {
                    Paint().use { paint ->
                        paint.isAntiAlias = true
                        paint.color = Color.makeRGB(37, 43, 51)
                        canvas.drawRRect(RRect.makeXYWH(INSET, top, THUMB, THUMB, 10f), paint)
                    }
                    canvas.listLine(fonts, (index + 1).toString(), INSET, top + THUMB / 2, 42, centered = true)
                }
                canvas.listLine(fonts, track.title, TEXT_X, top + ROW_TITLE_Y, ROW_TITLE_SIZE.toInt())
                canvas.listLine(fonts, track.artist, TEXT_X, top + ROW_ARTIST_Y, ROW_ARTIST_SIZE.toInt(),
                    Color.makeRGB(185, 188, 193))
            }
        }
        if (item.tracks.size >= MAX_TRACKS) canvas.fadeLastRow()
        Image.makeFromEncoded(brand).use { logo ->
            canvas.fit(logo, SIDE - INSET - BRAND_WIDTH, SIDE - INSET - BRAND_HEIGHT, BRAND_WIDTH, BRAND_HEIGHT)
        }
    }
}
