package app.share2image.windows

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import app.share2image.core.CardLayout
import app.share2image.core.ShareItem
import app.share2image.core.Spotify
import app.share2image.core.SpotifyLink
import app.share2image.core.layoutFor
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
    private val resolve: (SpotifyLink) -> ShareItem = Spotify::load
) {
    var link by mutableStateOf("")
        private set
    var resource by mutableStateOf<SpotifyLink?>(null)
        private set
    var layout by mutableStateOf(CardLayout.COVER)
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

    private var art by mutableStateOf<Artwork?>(null)
    private var preview by mutableStateOf<Preview?>(null)
    private var task: Job? = null
    private val loader = Dispatchers.IO.limitedParallelism(2)

    val item get() = art?.item
    val image get() = preview?.image
    val canRetry get() = resource != null && !working && preview == null

    /** 用规范网址同时比较类型和 ID。仅参数变化时保留版式、已选颜色和预览。 */
    fun edit(text: String) {
        // 超长文本交给核心返回错误，但不在输入框保留或排版，也不截成可能指向其他资源的半条链接。
        val tooLong = text.length > Spotify.MAX_INPUT_LENGTH
        link = if (tooLong) "" else text
        var problem = ""
        val next = try {
            Spotify.parseLink(text)
        } catch (e: IllegalArgumentException) {
            if (tooLong || text.isNotBlank()) problem = failureText(e)
            null
        }
        if (next != null && resource?.url == next.url) return
        task?.cancel()
        resource = next
        layout = layoutFor(next)
        art = null
        cover = null
        preview = null
        output = null
        palette = emptyList()
        selected = 0
        working = false
        message = problem
        if (next != null) refresh()
    }

    /** 歌单可切换版式。加载期间也可以选择，已有封面和曲目直接复用，不重发请求。 */
    fun changeLayout(value: CardLayout) {
        if (resource !is SpotifyLink.Playlist || value == layout) return
        if (value == CardLayout.LIST && item?.listUnavailable == true) return
        layout = value
        if (art != null) refresh()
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

    /** 延迟联网以免每次按键都发出请求。协程取消后，过时的网络或绘图结果无法覆盖新预览。 */
    fun refresh() {
        val key = resource ?: return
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
                        val data = resolve(key)
                        require(data.link.url == key.url) { "返回的内容与输入链接不一致。" }
                        Artwork(data) to bitmap(data.cover)
                    }
                    art = loaded.first
                    cover = loaded.second
                    layout = layoutFor(key, layout, loaded.first.item.tracks.isNotEmpty())
                    loaded.first
                }
                val index = if (cardOnly) null else selected
                val requestedLayout = layout
                preview = withContext(Dispatchers.Default) {
                    val bytes = current.png(index, requestedLayout)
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

    /** 保存前固定资源类型、编号和 PNG。切换链接或版式后不显示旧文件提示。 */
    fun save(folder: Path) {
        if (saving) return
        val key = resource ?: return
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

    /** 只打开规范的 Spotify 资源地址，或由程序刚写出的图片所在目录。 */
    fun open(showFolder: Boolean) {
        val current = item ?: return
        val folder = output?.parent
        scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    val desktop = Desktop.getDesktop()
                    if (showFolder) folder?.let { desktop.open(it.toFile()) }
                    else desktop.browse(URI(current.link.url))
                }
            } catch (e: Exception) {
                if (isActive && item === current) message = "无法打开目标，请检查 Windows 默认应用。"
            }
        }
    }
}
