package app.share2image.windows

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.renderComposeScene
import app.share2image.core.Geometry
import app.share2image.core.Track
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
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
    private val folder get() = temp.root.toPath()
    private val settings get() = CliSettings(folder.resolve("prefs/settings.properties"))

    /** 每条色带由数学公式生成，使取色和透明圆角的检查可重复。 */
    private fun track(key: String = id): Track {
        val cover = BufferedImage(256, 256, BufferedImage.TYPE_INT_RGB)
        for (y in 0 until 256) for (x in 0 until 256) {
            val rgb = (x shl 16) or (y shl 8) or 128
            cover.setRGB(x, y, rgb)
        }
        val data = ByteArrayOutputStream()
        ImageIO.write(cover, "png", data)
        return Track(key, "雨后车站 · After Rain", "示例乐队", data.toByteArray())
    }

    /** 缺参数、多参数和错误资源必须在任何查询之前返回用法错误。 */
    @Test fun invalidInputSkipsNetwork() {
        for (args in listOf(emptyArray(), arrayOf("-s", url), arrayOf("invalid"), arrayOf("$url more"))) {
            val code = runCli(args, folder, settings, { error("不应查询歌曲") }, { fail() }, {})
            assertEquals(2, code)
        }
        assertEquals(1, runCli(arrayOf(url), folder, settings, { throw IOException("离线") }, { fail() }, {}))
        assertTrue(temp.root.listFiles().isNullOrEmpty())
    }

    /** 同一命令在两种持久设置下生成两种尺寸，并验证已有文件没有被覆盖。 */
    @Test fun cliSavesConfiguredSize() {
        val output = mutableListOf<String>()
        val args = arrayOf("$url?si=example&utm_source=copy-link")
        assertEquals(0, runCli(args, folder, settings, ::track, output::add, ::fail))
        settings.save(true)
        assertTrue(settings.cardOnly())
        assertEquals(0, runCli(args, folder, settings, ::track, output::add, ::fail))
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

    /** 多个调用者同时写入同一文件夹时，每次调用都获得独立文件。 */
    @Test fun concurrentSavesHaveDistinctPaths() = runBlocking {
        val names = (1..8).map { index ->
            async(Dispatchers.IO) { savePng(folder, id, byteArrayOf(index.toByte())) }
        }.awaitAll()
        assertEquals(8, names.distinct().size)
        assertEquals(8, temp.root.listFiles()?.size)
        names.forEachIndexed { i, path -> assertEquals(i + 1, Files.readAllBytes(path).single().toInt()) }
    }

    /** 确认空白图片和超长文本不会被静默导出。 */
    @Test fun malformedArtworkFails() {
        val blank = ByteArrayOutputStream()
        ImageIO.write(BufferedImage(32, 32, BufferedImage.TYPE_INT_ARGB), "png", blank)
        assertThrows(IllegalArgumentException::class.java) { Artwork(track().copy(cover = blank.toByteArray())) }
        assertThrows(IOException::class.java) { Artwork(track().copy(title = "文字".repeat(320))) }
        assertThrows(IOException::class.java) { Artwork(track().copy(cover = byteArrayOf(1, 2, 3))) }
    }

    /** 真实组件离屏绘制一次，并验证切范围、同曲参数修改和清空后的状态。 */
    @OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
    @Test fun editorKeepsSelectionAndClearsStalePreview() = runBlocking {
        val editor = Editor(this, ::track)
        editor.edit(url)
        withTimeout(10000) { while (editor.working) delay(10) }
        assertNotNull(editor.message, editor.image)
        assertTrue(editor.palette.size > 1)
        editor.choose(1)
        withTimeout(10000) { while (editor.working) delay(10) }
        editor.edit("$url?si=123")
        assertEquals(1, editor.selected)
        val path = Files.createDirectories(Path.of(System.getProperty("preview.folder")))
        renderComposeScene(930, 680) {
            MaterialTheme(colorScheme = desktopScheme(false)) { Workspace(editor, null) }
        }.use { scene ->
            scene.encodeToData()!!.use { Files.write(path.resolve("editor.png"), it.bytes) }
        }
        editor.setRange(true)
        withTimeout(10000) { while (editor.working) delay(10) }
        assertEquals(Geometry.CARD_WIDTH, editor.image?.width)
        editor.setRange(false)
        withTimeout(10000) { while (editor.working) delay(10) }
        assertEquals(1, editor.selected)
        assertEquals(Geometry.WIDTH, editor.image?.width)
        editor.edit("")
        assertNull(editor.image)
        assertNull(editor.song)
        assertTrue(editor.palette.isEmpty())
    }
}
