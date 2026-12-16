package app.share2image.android

import android.app.Activity
import android.app.Instrumentation
import android.content.ContextWrapper
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Bundle
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.ui.graphics.toArgb
import androidx.core.content.FileProvider
import androidx.core.graphics.createBitmap
import app.share2image.core.Spotify
import app.share2image.core.TrackLoader
import app.share2image.core.TrackSource
import kotlinx.coroutines.runBlocking
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.net.URI
import java.util.UUID

/**
 * 仅打包到 androidTest 的设备测试。用 Android 自带的 Instrumentation 在真实系统上测试位图和文件。
 * 不联网，不打开第三方应用，不申请权限，也不写入用户相册。
 */
class ShareImageTest : Instrumentation() {
    // 测试不启动界面。直接从与作品相同的 Material 3 默认主题取得颜色和字阶。
    private val colors = darkColorScheme()
    private val font = Typography()
    private val style = CardStyle(
        surface = colors.surface.toArgb(),
        title = colors.onSurface.toArgb(),
        artist = colors.onSurfaceVariant.toArgb(),
        typeSteps = listOf(font.headlineSmall.fontSize.value * 3f to font.titleLarge.fontSize.value * 3f)
    )
    private val tint = colors.primary.toArgb()

    /** 通知系统在独立的测试线程执行 onStart，不占用应用主线程。 */
    override fun onCreate(arguments: Bundle?) {
        super.onCreate(arguments)
        start()
    }

    /** 把通过结果或第一处失败的调用栈返回给 adb，避免终端只显示测试进程已退出。 */
    override fun onStart() {
        val result = Bundle()
        val code = try {
            runBlocking { checkExports() }
            result.putString("stream", "通过：链接和页面解析、封面与取色、双尺寸、PNG 回读、模拟相册与撤销、分享 URI。")
            Activity.RESULT_OK
        } catch (failure: Throwable) {
            result.putString("stream", "失败：" + failure.stackTraceToString().take(6000))
            Activity.RESULT_CANCELED
        }
        finish(code, result)
    }

    /** 只在随机新建的私有缓存目录操作。两个范围依次测试，以免低内存手机同时加载多张大图。 */
    private suspend fun checkExports() {
        val song = testSong()
        val root = File(targetContext.cacheDir, "share-images/check-${UUID.randomUUID()}")
        check(root.mkdirs()) { "无法创建独立的测试缓存" }
        try {
            check(Artwork.analyze(song.cover) == listOf(tint)) { "纯色封面取色发生变化" }
            for (frame in Frame.entries) {
                val background = if (frame == Frame.FULL) tint else null
                val image = Artwork.render(targetContext.resources, RenderRequest(song, frame, background, style))
                try {
                    checkPixels(image, frame)
                    if (frame == Frame.FULL) checkSharing(root, image, song.id) else checkGallery(root, image, song.id)
                } finally {
                    image.recycle()
                }
            }
        } finally {
            song.cover.recycle()
            // 只清理本次测试用 UUID 隔离的目录，不扫描或清空应用原有的分享缓存。
            root.deleteRecursively()
        }
    }

    /** 在测试中生成一张纯色小封面，再走正式的 PNG 解码流程，不依赖网络或用户已有歌曲。 */
    private fun testSong(): Song {
        val cover = createBitmap(32, 32)
        val bytes = ByteArrayOutputStream()
        try {
            cover.eraseColor(tint)
            check(cover.compress(Bitmap.CompressFormat.PNG, 100, bytes))
        } finally {
            cover.recycle()
        }
        return parseTestPage(bytes.toByteArray())
    }

    /** 使用真实的链接和网页解析器，替换联网步骤，检查设备上的 jsoup 能否读取 HTML 和中文实体。 */
    private fun parseTestPage(cover: ByteArray): Song {
        val trackId = "0123456789ABCDEFGHIJKL"
        val url = "https://open.spotify.com/track/$trackId"
        val coverUrl = "https://i.scdn.co/image/local-test"
        val source = object : TrackSource {
            /** 每次只返回同一首虚构歌曲的固定页面，不请求任何服务器。 */
            override fun readPage(id: String): String {
                check(id == trackId)
                return """
                    <html><head>
                      <meta property="og:url" content="$url">
                      <meta property="og:title" content="测试 &amp; Song">
                      <meta property="music:musician_description" content="艺人">
                      <meta property="og:image" content="$coverUrl">
                    </head></html>
                """.trimIndent()
            }

            /** 要求解析器准确识别图片地址，只返回测试中预先生成的字节。 */
            override fun readCover(url: URI): ByteArray {
                check(url.toString() == coverUrl)
                return cover
            }
        }
        val id = Spotify.parse("$url?si=test&utm_source=copy-link")
        val song = Artwork.decode(TrackLoader(source).load(id))
        check(song.id == trackId && song.title == "测试 & Song" && song.artist == "艺人")
        return song
    }

    /** 用实际约定的尺寸独立检查成图，避免生产常量改错后测试也跟着错误地通过。 */
    private fun checkPixels(image: Bitmap, frame: Frame) {
        val full = frame == Frame.FULL
        val width = if (full) 1080 else 954
        val height = if (full) 1920 else 1296
        check(image.width == width && image.height == height) { "${frame.label} 的像素尺寸不符" }
        check((image.getPixel(0, 0) ushr 24) == 0) { "圆角外应当透明" }
        check(image.getPixel(width / 2, 8) == if (full) tint else style.surface) { "底图或内卡颜色不正确" }
        check(image.getPixel(width / 2, height / 2) == tint) { "封面未出现在卡片中央" }
    }

    /** 检查编码格式、回读尺寸和像素，避免只检查文件扩展名而漏掉空文件或错误格式。 */
    private fun checkPng(bytes: ByteArray, frame: Frame) {
        val options = BitmapFactory.Options()
        val decoded = checkNotNull(BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)) { "图片无法解码" }
        try {
            check(options.outMimeType == "image/png") { "输出并非 PNG" }
            checkPixels(decoded, frame)
        } finally {
            decoded.recycle()
        }
    }

    /** 验证相册成功发布的顺序，再模拟最后一步失败，检查半成品是否已撤销。 */
    private suspend fun checkGallery(root: File, image: Bitmap, id: String) {
        val saved = File(root, "saved.png")
        val gallery = RecordingGallery(saved, failPublish = false)
        ImageOutput.save(gallery.isolatedContext(targetContext), image, id)
        check(gallery.calls == listOf("创建", "写入", "发布"))
        checkPng(saved.readBytes(), Frame.CARD)

        val failed = File(root, "failed.png")
        val unavailable = RecordingGallery(failed, failPublish = true)
        try {
            ImageOutput.save(unavailable.isolatedContext(targetContext), image, id)
            error("发布被拒绝时仍报告成功")
        } catch (_: IOException) {
            check(unavailable.calls == listOf("创建", "写入", "发布", "撤销"))
            check(!failed.exists()) { "发布失败后没有清理未完成文件" }
        }
    }

    /** 调用真实的分享文件入口并从 content URI 回读。只替换缓存目录，避免清理到用户已有的旧缓存。 */
    private suspend fun checkSharing(root: File, image: Bitmap, id: String) {
        val authority = "${targetContext.packageName}.images"
        // 先用正式上下文加载清单规定的共享路径，随后测试文件仍需位于此路径的子目录内。
        FileProvider.getUriForFile(targetContext, authority, File(root, "probe.png"))
        val isolated = object : ContextWrapper(targetContext) {
            /** 让应用的缓存清理逻辑只看见本轮测试新建的目录。 */
            override fun getCacheDir(): File = root
        }
        val uri = ImageOutput.prepareShare(isolated, image, id)
        check(uri.scheme == "content" && uri.authority == authority)
        val resolver = targetContext.contentResolver
        check(resolver.getType(uri) == "image/png")
        val bytes = checkNotNull(resolver.openInputStream(uri)).use { it.readBytes() }
        checkPng(bytes, Frame.FULL)
    }
}
