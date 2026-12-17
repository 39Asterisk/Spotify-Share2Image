package app.share2image.windows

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

/** 两个版式各自缓存一份内容层。切换底色只需重画背景，不重新排版或下载图片。 */
class Artwork(val item: ShareItem) {
    init {
        // 编辑器随后也要解码封面显示在工具栏里，因此在此先校验主图，不能等到首次预览时再检查。
        decodeCover(item.cover).use { it.checkPixels() }
    }

    private val portrait by lazy { drawCard(item) }
    private val list by lazy { drawList(item) }
    val colors: List<Int> by lazy {
        val pixels = coverPixels(item.cover)
        Palette.forResource(item.link, Palette.extract(pixels))
    }

    /** null 表示仅卡片，不触发取色。歌曲保持原有内卡颜色，专辑和歌单内卡跟随选色。 */
    fun png(index: Int?, layout: CardLayout = item.defaultLayout): ByteArray {
        val square = layout == CardLayout.LIST
        require(!square || item.canList) { "没有可展示的歌单曲目，请选择封面卡片。" }
        val layer = if (square) list else portrait
        if (item.link is SpotifyLink.Track && index == null) return layer
        val background = index?.let { colors.getOrNull(it) ?: throw IOException("当前封面没有这个颜色，请重新选择。") }
        val width = layout.width(index == null)
        val height = layout.height(index == null)
        return makePng(width, height) { canvas ->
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
            Image.makeFromEncoded(layer).use { canvas.drawImage(it, 0f, 0f) }
        }
    }
}

/** 离屏绘制的资源都在同一个调用内释放。预览和命令行均可在没有显示器的环境运行。 */
private fun makePng(width: Int, height: Int, draw: (Canvas) -> Unit): ByteArray {
    Surface.makeRasterN32Premul(width, height).use { surface ->
        surface.canvas.clear(Color.TRANSPARENT)
        draw(surface.canvas)
        surface.makeImageSnapshot().use { image ->
            return image.encodeToData(EncodedImageFormat.PNG)?.use { it.bytes }
                ?: throw IOException("无法编码 PNG 图片。")
        }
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

/** 对外部图片先检查尺寸，再申请绘图内存。 */
private fun decodeCover(bytes: ByteArray): Image {
    val image = try {
        Image.makeFromEncoded(bytes)
    } catch (e: Exception) {
        throw IOException("无法识别封面，请重试。", e)
    }
    if (image.width !in 1..4096 || image.height !in 1..4096) {
        image.close()
        throw IOException("封面尺寸无效或超过 4096 像素。")
    }
    return image
}

/** 即使只导出内卡也要实际解码，避免损坏的压缩流或完全透明的图片留下空白。 */
private fun Image.checkPixels() {
    Bitmap.makeFromImage(this).use { bitmap ->
        if (!isOpaque) {
            val raw = bitmap.readPixels() ?: throw IOException("无法读取封面像素。")
            require((3 until raw.size step 4).any { raw[it].toInt() != 0 }) { "图片完全透明。" }
        }
    }
}

/** 在方形范围内等比画图。半径为边长的一半时就是圆形头像，绘制后恢复原有裁剪区域。 */
private fun Canvas.squareImage(image: Image, left: Float, top: Float, side: Float, radius: Float) {
    save()
    try {
        clipRRect(RRect.makeXYWH(left, top, side, side, radius), true)
        fit(image, left, top, side, side)
    } finally {
        restore()
    }
}

/** 将缩略图转成核心要求的非预乘 ARGB，避免半透明像素被错误当作深色。 */
private fun coverPixels(bytes: ByteArray): IntArray = decodeCover(bytes).use { image ->
    val scale = min(1f, 512f / maxOf(image.width, image.height))
    val w = (image.width * scale).roundToInt().coerceAtLeast(1)
    val h = (image.height * scale).roundToInt().coerceAtLeast(1)
    Surface.makeRasterN32Premul(w, h).use { surface ->
        surface.canvas.clear(Color.TRANSPARENT)
        surface.canvas.fit(image, 0f, 0f, w.toFloat(), h.toFloat())
        surface.makeImageSnapshot().use { thumbnail ->
            Bitmap.makeFromImage(thumbnail).use { bitmap ->
                val info = ImageInfo(w, h, ColorType.BGRA_8888, ColorAlphaType.UNPREMUL)
                val raw = bitmap.readPixels(info, w * 4, 0, 0) ?: throw IOException("封面取色失败。")
                val argb = IntArray(w * h)
                ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN).asIntBuffer().get(argb)
                argb
            }
        }
    }
}

/** 读取打包进应用的标识，找不到时明确报错，避免发布出缺失资源的成品。 */
private val brand by lazy {
    Artwork::class.java.getResourceAsStream("/spotify_brand.png")?.use { it.readBytes() }
        ?: throw IOException("缺少标识资源，请重新安装完整的 Share2Image。")
}

/** 竖版沿用原卡片尺寸。单曲直接画出完整内卡，专辑和歌单保留透明背景，合成时再染色。 */
private fun drawCard(item: ShareItem): ByteArray = makePng(Geometry.CARD_WIDTH, Geometry.CARD_HEIGHT) { canvas ->
    if (item.link is SpotifyLink.Track) {
        canvas.roundedPanel(Geometry.CARD_WIDTH, Geometry.CARD_HEIGHT, Geometry.CARD_RADIUS, Color.makeRGB(21, 22, 27))
    }
    decodeCover(item.cover).use { cover ->
        canvas.squareImage(cover, Geometry.INSET, Geometry.COVER_TOP, Geometry.COVER_SIZE.toFloat(), Geometry.COVER_RADIUS)
    }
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
        decodeCover(bytes).use { image ->
            image.checkPixels()
            squareImage(image, x, y, side, radius)
        }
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
private fun drawList(item: ShareItem): ByteArray = with(ListGeometry) {
    makePng(SIDE, SIDE) { canvas ->
        decodeCover(item.cover).use { canvas.squareImage(it, INSET, INSET, COVER, 16f) }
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
