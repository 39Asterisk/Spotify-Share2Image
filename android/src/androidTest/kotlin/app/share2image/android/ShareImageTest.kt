package app.share2image.android

import app.share2image.core.UiLanguage
import android.app.Activity
import android.app.Application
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
import androidx.lifecycle.viewModelScope
import app.share2image.core.CardLayout
import app.share2image.core.Geometry
import app.share2image.core.PlaylistTrack
import app.share2image.core.ShareItem
import app.share2image.core.Spotify
import app.share2image.core.SpotifyLink
import app.share2image.core.TrackLoader
import app.share2image.core.TrackSource
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.job
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.net.URI
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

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
            runBlocking {
                checkRecoveryRules()
                val track = testTrack()
                val album = ShareItem(SpotifyLink.Album(track.id), "专辑", "艺人", track.cover)
                val playlist = testPlaylist(track)
                checkEditorRecovery(track)
                checkCancelledLoad(track)
                checkCancelledPalette(playlist)
                checkLayoutChanges(track, album, playlist)
                checkExports(track)
                checkExports(album)
                checkExports(playlist)
            }
            result.putString("stream", "已通过解析、分阶段重试、取消过期下载和取色、版式与选色恢复、分享快照、三种资源的八种输出组合、PNG 回读、模拟相册与撤销、分享 URI。")
            Activity.RESULT_OK
        } catch (failure: Throwable) {
            result.putString("stream", "失败：" + failure.stackTraceToString().take(6000))
            Activity.RESULT_CANCELED
        }
        finish(code, result)
    }

    /** 让主线程在等待期间仍能处理协程回调。出现异常卡住时，超时后立即报告失败。 */
    private suspend fun EditorModel.awaitWork() = withTimeout(10_000) {
        while (state.fetching || state.extracting) delay(10)
    }

    /** 通过真实的编辑器验证断网、取色和绘图重试。独立模型模拟系统回收进程后从 Bundle 恢复。 */
    private suspend fun checkEditorRecovery(track: ShareItem) = withContext(Dispatchers.Main) {
        val app = targetContext.applicationContext as Application
        val downloads = AtomicInteger()
        val analyses = AtomicInteger()
        val chosen = colors.secondary.toArgb()
        val other = colors.tertiary.toArgb()
        val editor = EditorModel(app, resolve = {
            // 只允许第二次下载成功，后续若错误地重新联网会立刻失败。
            if (downloads.incrementAndGet() != 2) throw IOException("模拟断网")
            track
        }, analyze = {
            when (analyses.incrementAndGet()) {
                1 -> throw IOException("模拟取色失败")
                2 -> emptyList() // 分析器没有返回颜色时也要给出重试入口。
                else -> listOf(tint, chosen, other)
            }
        })
        editor.changeLink(SpotifyLink.Track(track.id).url)
        editor.awaitWork()
        check(editor.state.fetchError != null && downloads.get() == 1)
        val previous = editor.language
        val beforeLanguageChange = editor.state
        try {
            val next = UiLanguage.entries.first { it != previous }
            editor.changeLanguage(next)
            check(EditorModel(app).language == next)
            check(editor.state == beforeLanguageChange.copy(language = next))
        } finally {
            editor.changeLanguage(previous)
        }
        editor.retry(editor.state.generation)
        editor.awaitWork()
        val song = checkNotNull(editor.state.item)
        check(editor.state.paletteError != null && analyses.get() == 1)
        editor.retry(editor.state.generation)
        editor.awaitWork()
        check(editor.state.paletteError != null && editor.state.shareSnapshot == null && analyses.get() == 2)
        editor.retry(editor.state.generation)
        editor.awaitWork()
        check(editor.state.item === song && editor.state.paletteError == null)
        check(downloads.get() == 2 && analyses.get() == 3)
        editor.applyColor(editor.state.generation, 1)

        // 故意不给可用字阶，触发真实的排版错误。重试只能改变绘图编号。
        val before = editor.state
        val request = RenderRequest(song, CardLayout.COVER, Frame.FULL, chosen, style)
        val failed = runCatching {
            editor.render(request.copy(style = style.copy(typeSteps = emptyList()))).recycle()
        }.exceptionOrNull()
        check(failed is IllegalArgumentException)
        editor.retry(before.generation)
        check(editor.state == before.copy(renderAttempt = before.renderAttempt + 1))
        editor.render(request).recycle()
        check(downloads.get() == 2 && analyses.get() == 3)

        val full = Bundle().also(editor::saveTo)
        editor.changeFrame(Frame.CARD)
        val card = Bundle().also(editor::saveTo)
        // 仅卡片恢复时不取色，切回整图后按新顺序找回自选色。
        val restored = EditorModel(app, resolve = { track }, analyze = { listOf(tint, other, chosen) })
        check(restored.restoreFrom(card))
        restored.awaitWork()
        check(restored.state.frame == Frame.CARD && restored.state.palette.isEmpty())
        restored.changeFrame(Frame.FULL)
        restored.awaitWork()
        check(restored.state.appliedIndex == 2)
        restored.applyColor(restored.state.generation, 0)
        check(restored.restoreFrom(card)) // 同一模型旋转，不能用原先的自选色覆盖刚确认的自动色。
        check(restored.state.frame == Frame.FULL && restored.state.confirmedColor == null)

        // 原始测试封面只有一种颜色，旧的自选色应自动失效。
        val changed = EditorModel(app, resolve = { track })
        check(changed.restoreFrom(full))
        changed.awaitWork()
        check(changed.state.palette == listOf(tint) && changed.state.appliedIndex == 0)
        check(changed.state.confirmedColor == null)
        editor.receiveShare(SpotifyLink.Track(track.id.reversed()).url)
        check(editor.state.confirmedColor == null)
        editor.changeLink("")
    }

    /** 粘贴 A、编辑一个字符、系统再次分享 A。中间编辑不联网，第一次 A 晚到的错误也不能覆盖新图。 */
    private suspend fun checkCancelledLoad(track: ShareItem) = withContext(Dispatchers.Main) {
        val app = targetContext.applicationContext as Application
        val started = CompletableDeferred<Unit>()
        val release = CountDownLatch(1)
        val downloads = AtomicInteger()
        val editor = EditorModel(app, resolve = {
            if (downloads.incrementAndGet() == 1) {
                started.complete(Unit)
                try {
                    check(release.await(15, TimeUnit.SECONDS))
                } catch (_: InterruptedException) {
                    // 模拟已收到取消信号、仍需一段时间才能结束的阻塞式网络读取。
                    check(release.await(15, TimeUnit.SECONDS))
                }
                throw IOException("过期请求失败")
            }
            track
        })
        try {
            editor.changeFrame(Frame.CARD)
            editor.changeLink(track.link.url)
            withTimeout(10_000) { started.await() }
            val pending = editor.viewModelScope.coroutineContext.job.children.toList()
            check(pending.isNotEmpty())
            editor.changeLink(track.link.url.dropLast(1) + "Z")
            editor.receiveShare(track.link.url)
            editor.awaitWork()
            val loaded = checkNotNull(editor.state.item)
            release.countDown()
            withTimeout(10_000) { pending.joinAll() }
            check(downloads.get() == 2 && editor.state.item === loaded && editor.state.fetchError == null)
        } finally {
            release.countDown()
        }
    }

    /** 让已取消的第一次取色晚于第二次报错，验证旧错误不会覆盖新色板。只在后台线程等待闩锁。 */
    private suspend fun checkCancelledPalette(playlist: ShareItem) = withContext(Dispatchers.Main) {
        val app = targetContext.applicationContext as Application
        val started = CompletableDeferred<Unit>()
        val release = CountDownLatch(1)
        val analyses = AtomicInteger()
        val editor = EditorModel(app, resolve = { playlist }, analyze = {
            if (analyses.incrementAndGet() == 1) {
                started.complete(Unit)
                check(release.await(15, TimeUnit.SECONDS))
                throw IOException("已取消的分析现在才报错")
            }
            listOf(tint)
        })
        try {
            editor.changeLink(playlist.link.url)
            withTimeout(10_000) { started.await() }
            // 只等待本次切换前的任务，不能靠固定延时猜测旧回调是否已经执行。
            val pending = editor.viewModelScope.coroutineContext.job.children.toList()
            check(pending.isNotEmpty())
            editor.changeFrame(Frame.CARD)
            editor.changeFrame(Frame.FULL)
            editor.awaitWork()
            check(analyses.get() == 2 && editor.state.palette == listOf(tint))
            release.countDown()
            withTimeout(10_000) { pending.joinAll() }
            check(editor.state.paletteError == null && editor.state.palette == listOf(tint))
        } finally {
            release.countDown()
        }
    }

    /** 刻意使用相同 ID，验证类型切换必须重载，而同一歌单切换版式、范围或跟踪参数只需重绘。 */
    private suspend fun checkLayoutChanges(track: ShareItem, album: ShareItem, playlist: ShareItem) =
        withContext(Dispatchers.Main) {
            val app = targetContext.applicationContext as Application
            val downloads = AtomicInteger()
            val analyses = AtomicInteger()
            val editor = EditorModel(app, resolve = { resource ->
                downloads.incrementAndGet()
                when (resource) {
                    is SpotifyLink.Track -> track
                    is SpotifyLink.Album -> album
                    is SpotifyLink.Playlist -> playlist
                }
            }, analyze = {
                analyses.incrementAndGet()
                listOf(tint, colors.secondary.toArgb())
            })
            editor.changeLink(track.link.url)
            editor.awaitWork()
            editor.applyColor(editor.state.generation, 1)
            editor.receiveShare(album.link.url)
            check(editor.state.item == null && editor.state.confirmedColor == null)
            editor.awaitWork()
            editor.changeLayout(CardLayout.LIST)
            check(editor.state.item?.link?.url == album.link.url && editor.state.layout == CardLayout.COVER)
            editor.receiveShare(playlist.link.url)
            editor.awaitWork()
            val loaded = checkNotNull(editor.state.item)
            check(loaded.link.url == playlist.link.url && editor.state.layout == CardLayout.LIST)
            val automatic = checkNotNull(editor.state.shareSnapshot)
            editor.applyColor(editor.state.generation, 1)
            val selected = checkNotNull(editor.state.shareSnapshot)
            check(automatic != selected)
            val originalLanguage = editor.language
            try {
                editor.changeLanguage(UiLanguage.entries.first { it != originalLanguage })
                check(editor.state.shareSnapshot != selected)
                check(editor.state.item === loaded && editor.state.appliedIndex == 1)
            } finally {
                editor.changeLanguage(originalLanguage)
            }
            check(editor.state.shareSnapshot == selected)
            editor.changeLayout(CardLayout.COVER)
            check(editor.state.shareSnapshot != selected)
            editor.changeFrame(Frame.CARD)
            val inner = checkNotNull(editor.state.shareSnapshot)
            editor.changeLink(playlist.link.url + "?si=second")
            check(editor.state.layout == CardLayout.COVER && editor.state.item === loaded)
            check(editor.state.shareSnapshot == inner)
            editor.receiveShare(playlist.link.url)
            check(editor.state.shareSnapshot != inner && editor.state.item === loaded)
            val saved = Bundle().also(editor::saveTo)
            editor.changeFrame(Frame.FULL)
            editor.changeLayout(CardLayout.LIST)
            check(editor.state.appliedIndex == 1 && editor.state.item === loaded)
            check(analyses.get() == 3 && downloads.get() == 3)

            val restored = EditorModel(app, resolve = { playlist })
            check(restored.restoreFrom(saved))
            restored.awaitWork()
            check(restored.state.frame == Frame.CARD && restored.state.layout == CardLayout.COVER)
            val empty = EditorModel(app, resolve = { playlist.copy(tracks = emptyList()) })
            empty.receiveShare(playlist.link.url)
            empty.awaitWork()
            empty.changeLayout(CardLayout.LIST)
            check(empty.state.item?.tracks?.isEmpty() == true && empty.state.layout == CardLayout.COVER)
            editor.changeLink("invalid")
            check(editor.state.item == null && editor.state.preferredLayout == null)
        }

    /** 在独立缓存目录中依次检查每种版式和范围，以免低内存手机同时加载多张大图。 */
    private suspend fun checkExports(source: ShareItem) {
        val item = Artwork.decode(source)
        val root = File(targetContext.cacheDir, "share-images/check-${UUID.randomUUID()}")
        check(root.mkdirs()) { "无法创建独立的测试缓存" }
        try {
            check(Artwork.analyze(item.cover) == listOf(tint)) { "纯色封面取色发生变化" }
            val layouts = if (source.canList) CardLayout.entries else listOf(CardLayout.COVER)
            for (layout in layouts) for (frame in Frame.entries) {
                val background = if (frame == Frame.FULL) tint else null
                val request = RenderRequest(item, layout, frame, background, style)
                val image = Artwork.render(targetContext.resources, request)
                try {
                    checkPixels(image, request)
                    val english = request.copy(language = UiLanguage.ENGLISH)
                    val translated = Artwork.render(targetContext.resources, english)
                    try {
                        checkPixels(translated, english)
                        if (source.link is SpotifyLink.Playlist) {
                            check(english.subtitle == "Playlist by 测试用户")
                            check(!image.sameAs(translated))
                        } else {
                            check(image.sameAs(translated))
                        }
                    } finally {
                        translated.recycle()
                    }
                    if (frame == Frame.FULL) checkSharing(root, image, request) else checkGallery(root, image, request)
                } finally {
                    image.recycle()
                }
            }
        } finally {
            item.cover.recycle()
            item.avatar?.recycle()
            item.tracks.forEach { it.cover?.recycle() }
            // 只清理本次测试用 UUID 隔离的目录，不扫描或清空应用原有的分享缓存。
            root.deleteRecursively()
        }
    }

    /** 在测试中生成一张纯色小封面，再走正式的 PNG 解码流程，不依赖网络或用户已有歌曲。 */
    private fun testTrack(): ShareItem = parseTestPage(solidImage(tint))

    /** 固定五行，覆盖只取前四行、过长标题、缺失缩略图、损坏图和创建者头像。 */
    private fun testPlaylist(track: ShareItem): ShareItem {
        val image = solidImage(colors.tertiary.toArgb())
        val rows = listOf(
            PlaylistTrack("很长的歌曲名".repeat(50), "艺人 A", image),
            PlaylistTrack("第二首", "艺人 B"),
            PlaylistTrack("第三首", "艺人 C", byteArrayOf(1)),
            PlaylistTrack("第四首", "艺人 D", image),
            PlaylistTrack("第五首", "艺人 E", image)
        )
        return ShareItem(SpotifyLink.Playlist(track.id), "测试歌单", "测试用户 创建的歌单",
            track.cover, rows, image)
    }

    /** 用指定色值生成 PNG，后面通过抽查固定像素验证绘制位置。 */
    private fun solidImage(color: Int): ByteArray {
        val cover = createBitmap(32, 32)
        val bytes = ByteArrayOutputStream()
        try {
            cover.eraseColor(color)
            check(cover.compress(Bitmap.CompressFormat.PNG, 100, bytes))
        } finally {
            cover.recycle()
        }
        return bytes.toByteArray()
    }

    /** 使用真实的链接和网页解析器，替换联网步骤，检查设备上的 jsoup 能否读取 HTML 和中文实体。 */
    private fun parseTestPage(cover: ByteArray): ShareItem {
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
        val song = TrackLoader(source).load(SpotifyLink.Track(id))
        check(song.id == trackId && song.title == "测试 & Song" && song.artist == "艺人")
        return ShareItem(SpotifyLink.Track(id), song.title, song.artist, song.cover)
    }

    /** 用实际约定的尺寸独立检查成图，避免生产常量改错后测试也跟着错误地通过。 */
    private fun checkPixels(image: Bitmap, request: RenderRequest) {
        val full = request.frame == Frame.FULL
        val list = request.layout == CardLayout.LIST
        val width = if (full) 1080 else if (list) 1000 else 954
        val height = if (list) width else if (full) 1920 else 1296
        check(image.width == width && image.height == height) { "${request.frame.label} 的像素尺寸不符" }
        check((image.getPixel(0, 0) ushr 24) == 0) { "圆角外应当透明" }
        if (list) {
            val offset = if (full) 40 else 0
            val accent = colors.tertiary.toArgb()
            if (full) check(image.getPixel(width / 2, 8) == Geometry.tint(tint, 50))
            check(image.getPixel(width / 2, 8 + offset) != image.getPixel(width / 2, height - offset - 8))
            check(image.getPixel(offset + 169, offset + 169) == tint)
            check(image.getPixel(offset + 381, offset + 206) == accent)
            check(image.getPixel(offset + 90, offset + 410) == accent)
            check(request.item.tracks.size == 4 && request.item.tracks[2].cover == null)
        } else {
            val inner = if (request.item.link is SpotifyLink.Track) style.surface else Geometry.tint(request.background, 30)
            if (full) check(image.getPixel(width / 2, 8) == tint)
            check(image.getPixel(width / 2, if (full) 320 else 8) == inner)
            check(image.getPixel(width / 2, height / 2) == tint) { "封面未出现在卡片中央" }
        }
    }

    /** 检查编码格式、回读尺寸和像素，避免只检查文件扩展名而漏掉空文件或错误格式。 */
    private fun checkPng(bytes: ByteArray, request: RenderRequest) {
        val options = BitmapFactory.Options()
        val decoded = checkNotNull(BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)) { "图片无法解码" }
        try {
            check(options.outMimeType == "image/png") { "输出并非 PNG" }
            checkPixels(decoded, request)
        } finally {
            decoded.recycle()
        }
    }

    /** 验证相册成功发布的顺序，再模拟最后一步失败，检查半成品是否已撤销。 */
    private suspend fun checkGallery(root: File, image: Bitmap, request: RenderRequest) {
        val link = request.item.link
        val saved = File(root, "saved.png")
        val name = "${link.id}.${link.fileTag}.png"
        val gallery = RecordingGallery(saved, name, failPublish = false)
        ImageOutput.save(gallery.isolatedContext(targetContext), image, link)
        check(gallery.calls == listOf("创建", "写入", "发布"))
        checkPng(saved.readBytes(), request)

        val failed = File(root, "failed.png")
        val unavailable = RecordingGallery(failed, name, failPublish = true)
        try {
            ImageOutput.save(unavailable.isolatedContext(targetContext), image, link)
            error("发布被拒绝时仍报告成功")
        } catch (_: IOException) {
            check(unavailable.calls == listOf("创建", "写入", "发布", "撤销"))
            check(!failed.exists()) { "发布失败后没有清理未完成文件" }
        }
    }

    /** 调用真实的分享文件入口并从 content URI 回读。只替换缓存目录，避免清理到用户已有的旧缓存。 */
    private suspend fun checkSharing(root: File, image: Bitmap, request: RenderRequest) {
        val authority = "${targetContext.packageName}.images"
        // 先用正式上下文加载清单规定的共享路径，随后测试文件仍需位于此路径的子目录内。
        FileProvider.getUriForFile(targetContext, authority, File(root, "probe.png"))
        val isolated = object : ContextWrapper(targetContext) {
            /** 让应用的缓存清理逻辑只看见本轮测试新建的目录。 */
            override fun getCacheDir(): File = root
        }
        val uri = ImageOutput.prepareShare(isolated, image, request.item.link)
        check(uri.scheme == "content" && uri.authority == authority)
        val resolver = targetContext.contentResolver
        check(resolver.getType(uri) == "image/png")
        val bytes = checkNotNull(resolver.openInputStream(uri)).use { it.readBytes() }
        checkPng(bytes, request)
    }
}
