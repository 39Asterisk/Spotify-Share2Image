package app.share2image.windows

import app.share2image.core.Geometry
import app.share2image.core.Palette
import app.share2image.core.Track
import org.jetbrains.skia.*
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.min
import kotlin.math.roundToInt

/** 预先画好内卡。只有带底图时才会触发取色，点击其他色块也只需重新合成外层。 */
class Artwork(val track: Track) {
    private val card = drawCard(track)
    val colors: List<Int> by lazy {
        val pixels = coverPixels(track.cover)
        Palette.extract(pixels).also { require(it.isNotEmpty()) { "未取得有效底色，可选择仅卡片。" } }
    }

    /** null 明确表示仅卡片，0 表示自动推荐色。返回的字节直接用于预览和保存。 */
    fun png(index: Int?): ByteArray {
        if (index == null) return card
        val background = colors.getOrNull(index) ?: throw IOException("当前封面没有这个颜色，请重新选择。")
        return makePng(Geometry.WIDTH, Geometry.HEIGHT) { canvas ->
            canvas.roundedPanel(Geometry.WIDTH, Geometry.HEIGHT, Geometry.OUTER_RADIUS, background)
            Image.makeFromEncoded(card).use { layer ->
                canvas.drawImage(layer, Geometry.LEFT.toFloat(), Geometry.TOP.toFloat())
            }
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

/** 对不可信图片先检查尺寸，再申请绘图内存。解码失败和全透明封面都不应产出空白卡片。 */
private fun decodeCover(bytes: ByteArray): Image {
    val image = try {
        Image.makeFromEncoded(bytes)
    } catch (e: Exception) {
        throw IOException("无法识别专辑封面，请重试。", e)
    }
    if (image.width !in 1..4096 || image.height !in 1..4096) {
        image.close()
        throw IOException("专辑封面尺寸无效或超过 4096 像素。")
    }
    return image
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

/** 先画独立内卡。其背景、文字和图标完全不依赖外层的颜色或系统深浅主题。 */
private fun drawCard(track: Track): ByteArray = makePng(Geometry.CARD_WIDTH, Geometry.CARD_HEIGHT) { canvas ->
    canvas.roundedPanel(Geometry.CARD_WIDTH, Geometry.CARD_HEIGHT, Geometry.CARD_RADIUS, Color.makeRGB(21, 22, 27))
    decodeCover(track.cover).use { cover ->
        // 即使只导出内卡也先验证解码结果，防止损坏的压缩流只携带有效文件头。
        Bitmap.makeFromImage(cover).use { bitmap ->
            if (!cover.isOpaque) {
                val raw = bitmap.readPixels() ?: throw IOException("无法读取封面像素。")
                require((3 until raw.size step 4).any { raw[it].toInt() != 0 }) { "专辑封面完全透明。" }
            }
        }
        canvas.save()
        val side = Geometry.COVER_SIZE.toFloat()
        canvas.clipRRect(RRect.makeXYWH(Geometry.INSET, Geometry.COVER_TOP, side, side, Geometry.COVER_RADIUS), true)
        canvas.fit(cover, Geometry.INSET, Geometry.COVER_TOP, side, side)
        canvas.restore()
    }
    drawCredits(canvas, track.title, track.artist)
    Image.makeFromEncoded(brand).use { logo ->
        canvas.fit(logo, Geometry.INSET, Geometry.BRAND_TOP, Geometry.BRAND_WIDTH, Geometry.BRAND_HEIGHT)
    }
}
