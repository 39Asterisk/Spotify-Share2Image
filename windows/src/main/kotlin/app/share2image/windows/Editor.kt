package app.share2image.windows

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import app.share2image.core.Spotify
import app.share2image.core.Track
import kotlinx.coroutines.*
import org.jetbrains.skia.Image
import java.awt.Desktop
import java.net.URI
import java.nio.file.Path

/** 把解码后的图片独立交给 Compose。原始的临时解码对象用完立即释放。 */
internal fun bitmap(bytes: ByteArray): ImageBitmap =
    Image.makeFromEncoded(bytes).use { it.toComposeImageBitmap() }

/** 保存与预览成对更新。用户导出时直接写入对应 PNG，避免重新排版。 */
private class Preview(val bytes: ByteArray, val image: ImageBitmap)

/** 所有界面状态都在主线程更新。网络、图片合成和文件写入交给工作线程。 */
class Editor(
    private val scope: CoroutineScope,
    private val resolve: (String) -> Track = Spotify::resolve
) {
    var link by mutableStateOf("")
        private set
    var cardOnly by mutableStateOf(false)
        private set
    var selected by mutableStateOf(0)
        private set
    var palette by mutableStateOf(emptyList<Int>())
        private set
    var cover by mutableStateOf<ImageBitmap?>(null)
        private set
    var message by mutableStateOf("")
        private set
    var working by mutableStateOf(false)
        private set
    var saving by mutableStateOf(false)
        private set
    var output by mutableStateOf<Path?>(null)
        private set

    private var id: String? = null
    private var art by mutableStateOf<Artwork?>(null)
    private var preview by mutableStateOf<Preview?>(null)
    private var task: Job? = null
    private val loader = Dispatchers.IO.limitedParallelism(2)

    val song get() = art?.track
    val image get() = preview?.image
    val canRetry get() = id != null && !working && preview == null

    /** 每次输入都立即校验。仅跟踪参数变化时保留同一首歌的已选颜色和预览。 */
    fun edit(text: String) {
        link = text
        val parsed = runCatching { Spotify.parse(text) }
        val next = parsed.getOrNull()
        if (next != null && id == next) return
        task?.cancel()
        id = next
        art = null
        cover = null
        preview = null
        output = null
        palette = emptyList()
        selected = 0
        working = false
        message = if (text.isBlank()) "" else parsed.exceptionOrNull()?.let(::failureText).orEmpty()
        if (next != null) refresh()
    }

    /** 切换范围时保留选色。切回带底图时继续使用上一次的选择。 */
    fun setRange(only: Boolean) {
        if (cardOnly == only) return
        cardOnly = only
        if (art != null) refresh()
    }

    /** 只允许选择当前色板的颜色。快速连点会取消旧的合成任务。 */
    fun choose(index: Int) {
        if (index in palette.indices && index != selected) {
            selected = index
            refresh()
        }
    }

    /** 延迟联网以免每次按键都发出请求。协程取消后，过时的网络或绘图结果无法覆盖新歌。 */
    fun refresh() {
        val key = id ?: return
        task?.cancel()
        working = true
        preview = null
        output = null
        message = ""
        task = scope.launch {
            try {
                val current = art ?: run {
                    delay(300)
                    val loaded = runInterruptible(loader) {
                        val track = resolve(key)
                        require(track.id == key) { "返回的歌曲与输入链接不一致。" }
                        Artwork(track) to bitmap(track.cover)
                    }
                    art = loaded.first
                    cover = loaded.second
                    loaded.first
                }
                val index = if (cardOnly) null else selected
                preview = withContext(Dispatchers.Default) {
                    val bytes = current.png(index)
                    Preview(bytes, bitmap(bytes))
                }
                if (index != null) palette = current.colors
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (isActive) message = failureText(e)
            } finally {
                if (isActive) working = false
            }
        }
    }

    /** 保存前固定曲目编号与 PNG。即使切歌，旧的保存提示也不会显示在新歌下面。 */
    fun save(folder: Path) {
        if (saving) return
        val key = id ?: return
        val snapshot = preview ?: return
        saving = true
        message = ""
        output = null
        scope.launch {
            try {
                val saved = withContext(Dispatchers.IO) { savePng(folder, key, snapshot.bytes) }
                if (preview === snapshot) output = saved
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (preview === snapshot) message = failureText(e)
            } finally {
                saving = false
            }
        }
    }

    /** 只打开规范的 Spotify 曲目地址，或由程序刚写出的图片所在目录。 */
    fun open(showFolder: Boolean) {
        val track = song ?: return
        val folder = output?.parent
        scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    val desktop = Desktop.getDesktop()
                    if (showFolder) folder?.let { desktop.open(it.toFile()) }
                    else desktop.browse(URI("https://open.spotify.com/track/${track.id}"))
                }
            } catch (e: Exception) {
                if (isActive && song === track) message = "无法打开目标，请检查 Windows 默认应用。"
            }
        }
    }
}
