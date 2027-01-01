package app.share2image.windows

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asSkiaBitmap
import androidx.compose.ui.renderComposeScene
import androidx.compose.ui.unit.dp
import app.share2image.core.UiLanguage
import app.share2image.core.TextKey
import app.share2image.core.HttpProxy
import androidx.compose.runtime.CompositionLocalProvider
import app.share2image.core.CardLayout
import app.share2image.core.Geometry
import app.share2image.core.PlaylistTrack
import app.share2image.core.ShareItem
import app.share2image.core.Spotify
import app.share2image.core.SpotifyLink
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.awt.datatransfer.Clipboard
import java.awt.datatransfer.DataFlavor
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import javax.imageio.ImageIO

/** 测试完全离线，使用自制像素和临时文件夹，不接触用户的设置或照片。 */
class WindowsTest {
    @get:Rule val temp = TemporaryFolder()
    private val id = "0000000000000000000001"
    private val url = "https://open.spotify.com/track/$id"
    private val album = SpotifyLink.Album(id)
    private val playlist = SpotifyLink.Playlist(id)
    private val rowColors = listOf(0xEE8757, 0x388E72, 0xC97FC7, 0x5C89D3)
    private val folder get() = temp.root.toPath()
    private val settingsPath get() = folder.resolve("prefs/settings.properties")
    private val settings get() = CliSettings(settingsPath)

    /** 语言和开关分别提交，不能顺带保存尚未确认的代理输入。 */
    @Test fun instantSettingsKeepProxyDraftSeparate() = runBlocking {
        settings.save(false, "localhost:8000")
        val page = DesktopSettings(settings)
        page.load(UiLanguage.CHINESE)
        page.address = "unfinished"
        assertTrue(page.commit(page.saved.copy(language = UiLanguage.ENGLISH)))
        assertTrue(page.commit(page.saved.copy(autoPaste = true)))
        assertTrue(page.commit(page.saved.copy(cardOnly = true)))
        val saved = settings.read()
        assertEquals(UiLanguage.ENGLISH, saved.language)
        assertTrue(saved.autoPaste && saved.cardOnly)
        assertEquals("http://localhost:8000", saved.proxy.address)
        assertEquals("unfinished", page.address)
        val reopened = DesktopSettings(settings)
        reopened.load(UiLanguage.ENGLISH)
        assertEquals(saved.proxy.address, reopened.address)
        reopened.address = "localhost:9000"
        assertTrue(reopened.commit(reopened.saved.copy(proxy = HttpProxy.parse(reopened.address)), saveProxy = true))
        assertEquals("http://localhost:9000", reopened.address)
        assertEquals(reopened.address, settings.read().proxy.address)
        assertTrue(settings.read().autoPaste && settings.read().cardOnly)
    }

    /** 写入失败不改变已确认的开关状态，允许修复文件路径后重试。 */
    @Test fun failedInstantSettingsKeepPreviousValues() = runBlocking {
        val page = DesktopSettings(settings)
        page.load(UiLanguage.CHINESE)
        Files.createDirectories(settingsPath)
        assertFalse(page.commit(page.saved.copy(autoPaste = true)))
        assertFalse(page.saved.autoPaste)
        assertTrue(page.error.isNotBlank())
        assertFalse(page.saving)
        Files.delete(settingsPath)
        assertTrue(page.commit(page.saved.copy(autoPaste = true)))
        assertTrue(page.error.isEmpty())
        assertTrue(settings.read().autoPaste)
    }

    /** 以原型实测的 125% 为基准，同时覆盖整数及分数缩放、左右两侧的系统保留区域。 */
    @Test fun captionUsesWindowsInsetsAtEveryScale() {
        assertEquals(CaptionLayout(32, 0, 140, 34), CaptionLayout.fromPixels(intArrayOf(120, 40, 0, 175, 43)))
        assertEquals(CaptionLayout(32, 30, 141, 34), CaptionLayout.fromPixels(intArrayOf(96, 32, 30, 141, 34)))
        assertEquals(CaptionLayout(32, 30, 141, 34), CaptionLayout.fromPixels(intArrayOf(144, 48, 45, 212, 51)))
        assertEquals(CaptionLayout(32, 0, 141, 34), CaptionLayout.fromPixels(intArrayOf(192, 64, 0, 282, 68)))
        assertThrows(IllegalArgumentException::class.java) {
            CaptionLayout.fromPixels(intArrayOf(120, 40, 0, 0, 43))
        }
    }

    /** 在常规宽度和窄屏下离屏绘制设置中的项目信息。仅查看设置不应触发打开浏览器。 */
    @OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
    @Test fun projectDetailsRenderOffline() {
        val path = Files.createDirectories(Path.of(System.getProperty("preview.folder")))
        for ((width, dark) in listOf(448 to false, 304 to true)) {
            renderComposeScene(width, 260) {
                MaterialTheme(colorScheme = desktopScheme(dark)) {
                    Surface {
                        Box(Modifier.padding(24.dp)) {
                            ProjectDetails { fail("查看设置时不应打开链接") }
                        }
                    }
                }
            }.use { scene ->
                scene.encodeToData()!!.use { Files.write(path.resolve("about-$width.png"), it.bytes) }
            }
        }
    }

    /** 生成色带封面和不同的纯色缩略图，便于检查取色及曲目排列顺序。 */
    private fun coverBytes(color: Int? = null): ByteArray {
        val cover = BufferedImage(256, 256, BufferedImage.TYPE_INT_RGB)
        for (y in 0 until 256) for (x in 0 until 256) {
            val rgb = (x shl 16) or (y shl 8) or 128
            cover.setRGB(x, y, color ?: rgb)
        }
        val data = ByteArrayOutputStream()
        ImageIO.write(cover, "png", data)
        return data.toByteArray()
    }

    /** 三种资源故意使用相同 ID，防止只比较 ID 而错误复用其他类型的预览。 */
    private fun sample(link: SpotifyLink = SpotifyLink.Track(id)): ShareItem = when (link) {
        is SpotifyLink.Track -> ShareItem(link, "雨后车站 · After Rain", "示例乐队", coverBytes())
        is SpotifyLink.Album -> ShareItem(link, "晚风与海", "示例乐队", coverBytes())
        is SpotifyLink.Playlist -> ShareItem(
            link, "City Lights 城市夜曲", "晚风 创建的歌单", coverBytes(),
            listOf("暮色", "雨后车站", "约定", "序曲").mapIndexed { i, title ->
                PlaylistTrack(title, "示例乐队 ${i + 1}", coverBytes(rowColors[i]))
            },
            avatar = coverBytes(0x54A08A)
        )
    }

    /** 所有版式都核对最终 PNG 的透明圆角、尺寸和可见像素，尺寸直接对照产品规格。 */
    private fun checkPng(bytes: ByteArray, width: Int, height: Int): BufferedImage {
        val image = ImageIO.read(bytes.inputStream())
        assertEquals(width, image.width)
        assertEquals(height, image.height)
        assertEquals(0, image.getRGB(0, 0) ushr 24)
        assertEquals(255, image.getRGB(width / 2, 0) ushr 24)
        assertEquals(255, image.getRGB(width / 2, height / 2) ushr 24)
        return image
    }

    /** 设置超时等待预览或保存结束，失败时输出编辑器的报错内容。 */
    private suspend fun Editor.awaitPreview() {
        withTimeout(10_000) { while (working || saving) delay(10) }
        assertNotNull(message, image)
    }

    /** 初次启动按完整分享链接生成预览。主动清空并重新打开后，不再填充或请求示例。 */
    @Test fun desktopExampleOnlyLoadsOnce() = runBlocking {
        val directory = settingsPath.parent
        val first = Editor(this, ::sample)
        takeFirstDesktopLink(directory)?.let(first::edit)
        assertEquals("https://open.spotify.com/track/38mUTswfszVFQ952r89AP8?si=bc4bc19640ea4b77", first.link)
        first.awaitPreview()
        assertEquals("https://open.spotify.com/track/38mUTswfszVFQ952r89AP8", first.item?.link?.url)
        assertFalse(Files.exists(settingsPath))
        first.edit("")
        assertTrue(first.link.isEmpty())
        val next = Editor(this) { error("再次打开不应自动查询歌曲") }
        takeFirstDesktopLink(directory)?.let(next::edit)
        assertTrue(next.link.isEmpty())
        assertNull(next.resource)
    }

    /** 多个实例同时启动也只发放一个示例，首次预览尚未成功时就应记住启动状态。 */
    @Test fun concurrentLaunchesLeaveCliSettingsAlone() = runBlocking {
        settings.save(true)
        val before = Files.readAllBytes(settingsPath)
        val links = (1..8).map { async(Dispatchers.IO) { takeFirstDesktopLink(settingsPath.parent) } }.awaitAll()
        assertEquals(1, links.count { it != null })
        assertArrayEquals(before, Files.readAllBytes(settingsPath))
        settings.save(false)
        assertNull(takeFirstDesktopLink(settingsPath.parent))
    }

    /** 本地数据路径不可用时照常打开空编辑器，不替换已有的同名文件。 */
    @Test fun unavailableDesktopStorageSkipsExample() {
        val occupied = Files.writeString(folder.resolve("occupied"), "保留")
        assertNull(takeFirstDesktopLink(occupied))
        assertEquals("保留", Files.readString(occupied))
    }

    /** 缺参数、多参数和错误资源必须在任何查询之前返回用法错误。 */
    @Test fun invalidInputSkipsNetwork() {
        val invalid = listOf(
            emptyArray(), arrayOf("-s", url), arrayOf("invalid"), arrayOf("$url more"),
            arrayOf("$url>junk"), arrayOf("$url。"), arrayOf("$url?si=a$url"),
            arrayOf(("$url?si=").padEnd(Spotify.MAX_INPUT_LENGTH + 1, 'x')),
            arrayOf("$url?si=a,$url?si=b"), arrayOf("$url?si=a，$url?si=b"),
            arrayOf(url.replace("/track/", "/artist/")), arrayOf("--cover", url), arrayOf("--list", album.url),
            arrayOf("--list", "--cover", playlist.url), arrayOf(playlist.url, "--list"), arrayOf("--cover")
        )
        for (args in invalid) {
            val code = runCli(args, folder, settings, { error("不应查询歌曲") }, { fail() }, {})
            assertEquals(2, code)
        }
        assertEquals(1, runCli(arrayOf(url), folder, settings, { throw IOException("离线") }, { fail() }, {}))
        assertTrue(temp.root.listFiles().isNullOrEmpty())
    }

    /** 只有首次使用可以默认导出整图。已有配置损坏时必须在查歌前报错，重新保存后才能继续。 */
    @Test fun cliRejectsBrokenSettingsBeforeLookup() {
        assertFalse(settings.cardOnly())
        Files.createDirectories(settingsPath.parent)
        val broken = listOf("", "  \n", "# 仅有注释", "cli.cardOnl=true", "cli.cardOnly=", "cli.cardOnly=invalid")
        for (content in broken) {
            Files.writeString(settingsPath, content)
            val errors = mutableListOf<String>()
            val code = runCli(arrayOf(url), folder, settings,
                resolve = { throw AssertionError("配置损坏时不应查询歌曲：$content") },
                output = { fail("配置损坏时不应输出成品路径") },
                error = errors::add)
            assertEquals(1, code)
            assertTrue(errors.single().contains("cli.cardOnly"))
            assertEquals(content, Files.readString(settingsPath))
        }
        assertFalse(temp.root.listFiles().orEmpty().any { it.isFile })
        settings.save(false)
        assertFalse(settings.cardOnly())
    }

    /** 接受带 UTF-8 签名的设置。非法编码、转义或过长配置即使含有效选项也不能用于导出。 */
    @Test fun settingsValidateEncodingAndSizeBeforeLookup() {
        Files.createDirectories(settingsPath.parent)
        val valid = "cli.cardOnly=true\n"
        Files.writeString(settingsPath, "\uFEFF$valid")
        assertTrue(settings.cardOnly())
        val boundary = ("#" + "x".repeat(64 * 1024 - valid.length - 2) + "\n$valid").toByteArray()
        Files.write(settingsPath, boundary)
        assertTrue(settings.cardOnly())
        val bad = listOf(
            boundary + 0x20.toByte(),
            byteArrayOf(35, 0xFF.toByte(), 10) + valid.toByteArray(),
            ("other=\\u00G0\n" + valid).toByteArray()
        )
        for (bytes in bad) {
            Files.write(settingsPath, bytes)
            val errors = mutableListOf<String>()
            assertEquals(1, runCli(arrayOf(playlist.url), folder, settings,
                resolve = { throw AssertionError("配置错误时不应查询歌单") },
                output = { fail("配置错误时不应生成图片") }, error = errors::add))
            assertTrue(errors.single().contains("重新保存"))
            assertArrayEquals(bytes, Files.readAllBytes(settingsPath))
        }
    }

    /** 验证代理与导出范围一起保存，非法输入不会覆盖旧值。 */
    @Test fun proxySettingsRoundTrip() {
        settings.save(true, "127.0.0.1:7890")
        val saved = CliSettings(settingsPath).read()
        assertTrue(saved.cardOnly)
        assertEquals("http://127.0.0.1:7890", saved.proxy.address)
        assertThrows(IllegalArgumentException::class.java) { settings.save(false, "socks://localhost:1080") }
        assertEquals(saved.proxy.address, settings.read().proxy.address)
        settings.save(false, "")
        assertNull(settings.read().proxy.route)
        Files.writeString(settingsPath, "cli.cardOnly=true\nhttp.proxy=localhost:65536\n")
        assertThrows(IOException::class.java) { settings.read() }
    }

    /** 设置可以反复替换，遇到同名空目录时保留目录，不遗留未写完的文件。 */
    @Test fun settingsPreserveExistingDirectory() {
        settings.save(true)
        assertTrue(settings.cardOnly())
        settings.save(false)
        assertFalse(settings.cardOnly())
        val directory = Files.createDirectory(settingsPath.resolveSibling("occupied.properties"))
        val blocked = CliSettings(directory)
        assertThrows(IOException::class.java) { blocked.cardOnly() }
        assertThrows(IOException::class.java) { blocked.save(true) }
        assertTrue(Files.isDirectory(directory))
        assertTrue(Files.list(settingsPath.parent).use { files -> files.noneMatch { it.toString().endsWith(".part") } })
    }

    /** 同一命令在两种持久设置下生成两种尺寸，并验证已有文件没有被覆盖。 */
    @Test fun cliSavesConfiguredSize() {
        val output = mutableListOf<String>()
        val args = arrayOf("$url?si=example&utm_source=copy-link")
        assertEquals(0, runCli(args, folder, settings, ::sample, output::add, ::fail))
        settings.save(true)
        assertTrue(settings.cardOnly())
        assertEquals(0, runCli(args, folder, settings, ::sample, output::add, ::fail))
        assertEquals(listOf("$id.song.png", "$id.song-2.png"), output.map { Path.of(it).fileName.toString() })
        val full = ImageIO.read(Path.of(output.first()).toFile())
        val card = ImageIO.read(Path.of(output.last()).toFile())
        assertEquals(Geometry.WIDTH, full.width)
        assertEquals(Geometry.HEIGHT, full.height)
        assertEquals(Geometry.CARD_WIDTH, card.width)
        assertEquals(Geometry.CARD_HEIGHT, card.height)
        assertEquals(0, card.getRGB(0, 0) ushr 24)
        assertEquals(0, full.getRGB(0, 0) ushr 24)
        // 每隔一段距离比较内卡像素。圆角半透明区会和外层颜色混合，所以只核对不透明点。
        for (y in 0 until card.height step 9) for (x in 0 until card.width step 9) {
            val pixel = card.getRGB(x, y)
            if (pixel ushr 24 == 255) assertEquals(pixel, full.getRGB(x + Geometry.LEFT, y + Geometry.TOP))
        }
    }

    /** 直接通过命令行入口检查三种资源的自动识别、歌单强制版式、两种导出范围和重名保护。 */
    @Test fun cliSelectsLayoutAndFileNames() {
        val output = mutableListOf<String>()
        val args = listOf(
            arrayOf(album.url + "?si=test"), arrayOf(playlist.url), arrayOf("--cover", playlist.url),
            arrayOf("--list", playlist.url), arrayOf("--cover", playlist.url), arrayOf(album.url)
        )
        args.forEachIndexed { index, input ->
            if (index == 3) settings.save(true)
            assertEquals(0, runCli(input, folder, settings, ::sample, output::add, ::fail))
        }
        val expected = listOf(
            "$id.album.png", "$id.playlist.png", "$id.playlist-2.png",
            "$id.playlist-3.png", "$id.playlist-4.png", "$id.album-2.png"
        )
        assertEquals(expected, output.map { Path.of(it).fileName.toString() })
        val sizes = listOf(1080 to 1920, 1080 to 1080, 1080 to 1920, 1000 to 1000, 954 to 1296, 954 to 1296)
        sizes.forEachIndexed { index, (w, h) -> checkPng(Files.readAllBytes(Path.of(output[index])), w, h) }
        // 留下完全离线的样张，便于人工复核文字、圆角与渐变效果。
        val path = Files.createDirectories(Path.of(System.getProperty("preview.folder")))
        listOf("album", "playlist-list", "playlist-cover").forEachIndexed { index, name ->
            Files.write(path.resolve("$name.png"), Files.readAllBytes(Path.of(output[index])))
        }
        assertTrue(settings.cardOnly())
    }

    /** 验证命令行提示、回退说明和导出的歌单署名使用已保存的语言。 */
    @Test fun cliUsesSavedLanguageForMessagesAndPlaylistCredits() {
        settings.save(false, language = UiLanguage.ENGLISH)
        val errors = mutableListOf<String>()
        assertEquals(2, runCli(emptyArray(), folder, settings, ::sample, { fail() }, errors::add))
        assertTrue(errors.single().startsWith("Usage: ssti"))
        val item = sample(playlist).copy(subtitle = "阿明 创建的歌单", tracks = emptyList())
        val files = mutableListOf<String>()
        assertEquals(0, runCli(arrayOf(playlist.url), folder, settings, { item }, files::add, errors::add))
        assertEquals("Tracks unavailable. Exported the cover card.", errors.last())
        val expected = Artwork(item.copy(subtitle = "Playlist by 阿明")).use { it.png(0, CardLayout.COVER) }
        assertArrayEquals(expected, Files.readAllBytes(Path.of(files.single())))
    }

    /** 曲目不可用时给出提示，仍能导出封面。返回同 ID 的其他资源则必须终止。 */
    @Test fun cliHandlesUnavailableListAndRejectsWrongType() {
        val noRows = sample(playlist).copy(tracks = emptyList())
        val warnings = mutableListOf<String>()
        val files = mutableListOf<String>()
        assertEquals(0, runCli(arrayOf(playlist.url), folder, settings, { noRows }, files::add, warnings::add))
        assertTrue(warnings.single().contains("封面"))
        checkPng(Files.readAllBytes(Path.of(files.single())), 1080, 1920)
        assertEquals(0, runCli(arrayOf("--cover", playlist.url), folder, settings, { noRows }, files::add, ::fail))
        assertEquals(1, runCli(arrayOf(album.url), folder, settings, { noRows }, { fail() }, {}))
        assertEquals(2, temp.root.listFiles()?.size)
    }

    /** 列表的缩略图与原始顺序一致。头像和缩略图损坏时可使用短列表，并且不能出现其他曲目。 */
    @Test fun playlistRowsAndOptionalImages() {
        val item = sample(playlist)
        val square = checkPng(Artwork(item).use { it.png(null) }, 1000, 1000)
        rowColors.forEachIndexed { index, rgb ->
            assertEquals(rgb, square.getRGB(90, 390 + 150 * index) and 0xFFFFFF)
        }
        assertEquals(0x54A08A, square.getRGB(381, 204) and 0xFFFFFF)
        assertNotEquals(square.getRGB(960, 50), square.getRGB(960, 900))
        val corrupt = byteArrayOf(1, 2, 3)
        val short = item.copy(
            tracks = listOf(PlaylistTrack("雨后".repeat(100), "唱片公司", corrupt), PlaylistTrack("海风", "乐队")),
            avatar = corrupt
        )
        val preview = checkPng(Artwork(short).use { it.png(0) }, 1080, 1080)
        assertEquals(preview.getRGB(960, 740), preview.getRGB(130, 740))
        assertThrows(IllegalArgumentException::class.java) { Artwork(sample(album)).use { it.png(0, CardLayout.LIST) } }
        assertThrows(IllegalArgumentException::class.java) {
            Artwork(item.copy(tracks = emptyList())).use { it.png(null, CardLayout.LIST) }
        }
    }

    /** 解码后可以丢弃原压缩数据。清理绘制缓存后，已交付的内卡和工具栏封面仍能独立使用。 */
    @Test fun immutableSnapshotsOutliveArtwork() {
        val item = sample()
        val art = Artwork(item)
        item.cover.fill(0)
        art.coverBitmap().use { cover ->
            art.use {
                assertTrue(it.colors.size > 1)
                it.render(null, CardLayout.COVER)
            }.use { card ->
                assertTrue(cover.isImmutable && card.isImmutable)
                assertEquals(256, ImageIO.read(cover.pngBytes().inputStream()).width)
                checkPng(card.pngBytes(), 954, 1296)
            }
        }
        assertThrows(IllegalStateException::class.java) { art.render(0, CardLayout.COVER) }
    }

    /** 在独立剪贴板中验证失败重试、透明圆角和图像生命周期。 */
    @Test fun clipboardExportsCurrentCardAndAllowsRetry() = runBlocking {
        val editor = Editor(this, ::sample)
        val clipboard = Clipboard("test")
        editor.copyImage { fail("没有预览时不应复制") }
        editor.setRange(true)
        editor.edit(album.url)
        editor.awaitPreview()
        editor.copyImage { error("busy") }
        editor.awaitPreview()
        assertTrue(UiLanguage.CHINESE.message(editor.message).contains("剪贴板"))
        assertFalse(editor.copied)
        editor.copyImage { clipboard.setContents(it, null) }
        assertTrue(editor.copying)
        editor.copyImage { fail("不能重复导出") }
        editor.awaitPreview()
        assertTrue(editor.copied)
        assertTrue(editor.message.isEmpty())
        editor.edit("")
        assertFalse(editor.copied)
        val image = clipboard.getData(DataFlavor.imageFlavor) as BufferedImage
        assertEquals(954, image.width)
        assertEquals(1296, image.height)
        assertEquals(0, image.getRGB(0, 0) ushr 24)
        assertEquals(255, image.getRGB(477, 648) ushr 24)
    }

    /** 保存请求排队后立即更换资源，仍应写入点击时的预览，且不能给新资源显示旧文件路径。 */
    @Test fun saveEncodesOnlyTheSelectedPreview() = runBlocking {
        val editor = Editor(this, ::sample)
        editor.edit(playlist.url)
        editor.awaitPreview()
        val initial = editor.image!!.asSkiaBitmap()
        val cover = editor.cover!!.asSkiaBitmap()
        editor.choose(1)
        assertTrue(initial.isClosed)
        assertFalse(cover.isClosed)
        editor.awaitPreview()
        val snapshot = editor.image!!.asSkiaBitmap()
        assertTrue(snapshot.isImmutable)
        val expected = snapshot.pngBytes()
        assertArrayEquals(Artwork(editor.item!!).use { it.png(1, CardLayout.LIST) }, expected)
        editor.save(folder)
        editor.edit(album.url)
        assertTrue(snapshot.isClosed && cover.isClosed)
        editor.awaitPreview()
        assertNull(editor.output)
        assertArrayEquals(expected, Files.readAllBytes(folder.resolve("$id.playlist.png")))
        assertEquals(1920, editor.image?.height)
    }

    /** 缺失曲目时锁定封面版式。下载尚未结束时选择封面，也不能在返回后被默认列表覆盖。 */
    @Test fun editorUsesAvailableLayout() = runBlocking {
        val editor = Editor(this) { sample(it).copy(tracks = emptyList()) }
        editor.edit(playlist.url)
        editor.awaitPreview()
        assertTrue(editor.item!!.listUnavailable)
        editor.changeLayout(CardLayout.LIST)
        assertEquals(CardLayout.COVER, editor.layout)
        assertEquals(1920, editor.image?.height)
        val loading = Editor(this, ::sample)
        loading.edit(playlist.url)
        loading.changeLayout(CardLayout.COVER)
        loading.awaitPreview()
        assertEquals(CardLayout.COVER, loading.layout)
        assertEquals(1920, loading.image?.height)
    }

    /** 验证语言与代理、导出范围共同保存以及未知语言回退。 */
    @Test fun languageSettingsRoundTrip() {
        assertEquals(UiLanguage.CHINESE, settings.read().language)
        assertFalse(settings.read().autoPaste)
        settings.save(true, "localhost:8080", UiLanguage.ENGLISH, autoPaste = true)
        val saved = CliSettings(settingsPath).read()
        assertTrue(saved.autoPaste)
        assertEquals(album.url, app.share2image.core.Spotify.clipboardUrl("分享 ${album.url}?si=abc"))
        assertEquals(null, app.share2image.core.Spotify.clipboardUrl("https://example.com"))
        assertEquals(null, app.share2image.core.Spotify.clipboardUrl("${album.url} ${playlist.url}"))
        assertEquals(UiLanguage.ENGLISH, saved.language)
        assertTrue(saved.cardOnly)
        assertEquals("http://localhost:8080", saved.proxy.address)
        assertEquals("Copy to clipboard", saved.language[TextKey.COPY_IMAGE])
        assertEquals("Playlist by 阿明", saved.language.subtitle(playlist, "阿明 创建的歌单"))
        assertEquals("中文", saved.language.subtitle(album, "中文"))
        Files.writeString(settingsPath, "cli.cardOnly=false\nui.language=unknown\n")
        assertEquals(UiLanguage.CHINESE, settings.read().language)
    }

    /** 版式与范围独立，同一歌单只读取一次。改成同编号的专辑或歌曲也要清除旧图并重新加载。 */
    @OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
    @Test fun editorKeepsLayoutAndPaletteForSameResource() = runBlocking {
        var requests = 0
        val editor = Editor(this) { requests++; sample(it) }
        editor.edit(playlist.url)
        editor.awaitPreview()
        assertEquals(CardLayout.LIST, editor.layout)
        assertEquals(1080, editor.image?.height)
        val path = Files.createDirectories(Path.of(System.getProperty("preview.folder")))
        renderComposeScene(930, 680) {
            MaterialTheme(colorScheme = desktopScheme(false)) { Workspace(editor, null) }
        }.use { scene ->
            scene.encodeToData()!!.use { Files.write(path.resolve("editor-playlist.png"), it.bytes) }
        }
        editor.changeLanguage(UiLanguage.ENGLISH)
        editor.awaitPreview()
        renderComposeScene(710, 680) {
            CompositionLocalProvider(LocalLanguage provides UiLanguage.ENGLISH) {
                MaterialTheme(colorScheme = desktopScheme(false)) { Workspace(editor, null) }
            }
        }.use { scene ->
            scene.encodeToData()!!.use { Files.write(path.resolve("editor-en.png"), it.bytes) }
        }
        editor.changeLanguage(UiLanguage.CHINESE)
        editor.awaitPreview()
        assertEquals(1, requests)
        editor.choose(1)
        editor.awaitPreview()
        val palette = editor.palette
        editor.save(folder)
        editor.awaitPreview()
        assertEquals(folder.resolve("$id.playlist.png"), editor.output)
        val full = checkPng(Files.readAllBytes(editor.output!!), 1080, 1080)
        assertEquals(Geometry.tint(palette[1], 50), full.getRGB(540, 8))
        editor.changeLayout(CardLayout.COVER)
        assertNull(editor.output)
        assertNull(editor.image)
        editor.awaitPreview()
        assertEquals(1920, editor.image?.height)
        editor.edit(playlist.url + "?si=new")
        assertEquals(CardLayout.COVER, editor.layout)
        editor.setRange(true)
        editor.awaitPreview()
        assertEquals(954, editor.image?.width)
        editor.changeLayout(CardLayout.LIST)
        editor.awaitPreview()
        assertEquals(1000, editor.image?.height)
        editor.setRange(false)
        editor.awaitPreview()
        assertSame(palette, editor.palette)
        assertEquals(1, editor.selected)
        assertEquals(1, requests)
        editor.edit(album.url)
        assertNull(editor.image)
        editor.awaitPreview()
        editor.changeLayout(CardLayout.LIST)
        assertEquals(CardLayout.COVER, editor.layout)
        assertEquals(1920, editor.image?.height)
        assertEquals(0, editor.selected)
        editor.edit(url)
        editor.awaitPreview()
        assertTrue(editor.item?.link is SpotifyLink.Track)
        assertEquals(3, requests)
    }

    /** 长度刚好达到上限仍可加载，多一个字符则清空输入和旧预览，不能截断后误用旧图。 */
    @Test fun editorDiscardsOversizedInput() = runBlocking {
        var requests = 0
        val editor = Editor(this) { requests++; sample(it) }
        val allowed = (playlist.url + "?si=").padEnd(Spotify.MAX_INPUT_LENGTH, 'x')
        editor.edit(allowed)
        editor.awaitPreview()
        assertEquals(allowed, editor.link)
        editor.save(folder)
        editor.awaitPreview()
        assertNotNull(editor.output)
        editor.edit(allowed + "x")
        assertTrue(editor.link.isEmpty())
        assertFalse(editor.working)
        assertNull(editor.resource)
        assertNull(editor.image)
        assertNull(editor.output)
        assertTrue(editor.palette.isEmpty())
        assertTrue(UiLanguage.CHINESE.message(editor.message).contains("过长"))
        assertEquals(1, requests)
    }

    /** 多个调用者同时写入同一文件夹时，每次调用都获得独立文件。 */
    @Test fun concurrentSavesHaveDistinctPaths() = runBlocking {
        val names = (1..8).map { index ->
            async(Dispatchers.IO) { savePng(folder, SpotifyLink.Track(id), byteArrayOf(index.toByte())) }
        }.awaitAll()
        assertEquals(8, names.distinct().size)
        assertEquals(8, temp.root.listFiles()?.size)
        names.forEachIndexed { i, path -> assertEquals(i + 1, Files.readAllBytes(path).single().toInt()) }
    }

    /** 确认空白图片和超长文本不会被静默导出。 */
    @Test fun malformedArtworkFails() {
        val blank = ByteArrayOutputStream()
        ImageIO.write(BufferedImage(32, 32, BufferedImage.TYPE_INT_ARGB), "png", blank)
        assertThrows(IllegalArgumentException::class.java) { Artwork(sample().copy(cover = blank.toByteArray())).use { it.png(null) } }
        assertThrows(IOException::class.java) { Artwork(sample().copy(title = "文字".repeat(320))).use { it.png(null) } }
        assertThrows(IOException::class.java) { Artwork(sample().copy(cover = byteArrayOf(1, 2, 3))).use { it.png(null) } }
    }

    /** 真实组件离屏绘制一次，并验证切范围、同曲参数修改和清空后的状态。 */
    @OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
    @Test fun editorKeepsSelectionAndClearsStalePreview() = runBlocking {
        val editor = Editor(this, ::sample)
        editor.edit(url)
        editor.awaitPreview()
        assertTrue(editor.palette.size > 1)
        editor.choose(1)
        editor.awaitPreview()
        editor.edit("$url?si=123")
        assertEquals(1, editor.selected)
        val path = Files.createDirectories(Path.of(System.getProperty("preview.folder")))
        renderComposeScene(930, 680) {
            MaterialTheme(colorScheme = desktopScheme(false)) { Workspace(editor, null) }
        }.use { scene ->
            scene.encodeToData()!!.use { Files.write(path.resolve("editor.png"), it.bytes) }
        }
        editor.setRange(true)
        editor.awaitPreview()
        assertEquals(Geometry.CARD_WIDTH, editor.image?.width)
        editor.setRange(false)
        editor.awaitPreview()
        assertEquals(1, editor.selected)
        assertEquals(Geometry.WIDTH, editor.image?.width)
        editor.edit("")
        assertNull(editor.image)
        assertNull(editor.item)
        assertTrue(editor.palette.isEmpty())
    }
}
