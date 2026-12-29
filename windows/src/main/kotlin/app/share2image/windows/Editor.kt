package app.share2image.windows

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asComposeImageBitmap
import androidx.compose.ui.graphics.asSkiaBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import app.share2image.core.CardLayout
import app.share2image.core.ShareItem
import app.share2image.core.Spotify
import app.share2image.core.SpotifyLink
import app.share2image.core.layoutFor
import kotlinx.coroutines.*
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.Image
import java.awt.Desktop
import java.net.URI
import java.nio.file.Path

/** 把解码后的图片独立交给 Compose。原始的临时解码对象用完立即释放。 */
internal fun bitmap(bytes: ByteArray): ImageBitmap =
    Image.makeFromEncoded(bytes).use { it.toComposeImageBitmap() }

/** 所有界面状态都在主线程更新。网络、图片合成和文件写入交给工作线程。 */
class Editor(
    private val scope: CoroutineScope,
    private val resolve: (SpotifyLink) -> ShareItem = { Spotify.load(it, proxy = CliSettings().read().proxy) }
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
    var image by mutableStateOf<ImageBitmap?>(null)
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
    private var task: Job? = null
    private val loader = Dispatchers.IO.limitedParallelism(2)
    private val renderer = Dispatchers.Default.limitedParallelism(1)

    val item get() = art?.item
    val canRetry get() = resource != null && !working && image == null

    /** 编辑器只持有当前预览。界面和保存任务有各自的只读句柄，换色时可以立即释放旧图。 */
    private fun clearPreview() {
        image?.asSkiaBitmap()?.close()
        image = null
        output = null
    }

    /** 用规范网址同时比较类型和 ID。仅参数变化时保留版式、已选颜色和预览。 */
    fun edit(text: String) {
        val previous = link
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
        art?.let { stale -> scope.launch(renderer) { stale.close() } }
        resource = next
        layout = layoutFor(next)
        art = null
        cover?.asSkiaBitmap()?.close()
        cover = null
        clearPreview()
        palette = emptyList()
        selected = 0
        working = false
        message = problem
        if (next != null) refresh(Spotify.shouldDebounce(previous, text))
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

    /** 点击重试或只修改绘制选项时无需等待输入。 */
    fun refresh() = refresh(debounce = false)

    /** 仅逐字输入时等待。切换链接或选色取消协程时，释放未交付的封面和预览。 */
    private fun refresh(debounce: Boolean) {
        val key = resource ?: return
        task?.cancel()
        working = true
        clearPreview()
        message = ""
        task = scope.launch {
            var pendingArt: Artwork? = null
            var pendingImage: Bitmap? = null
            try {
                val current = art ?: run {
                    if (debounce) delay(300)
                    val loaded = runInterruptible(loader) {
                        val data = resolve(key)
                        require(data.link.url == key.url) { "返回的内容与输入链接不一致。" }
                        Artwork(data).also { pendingArt = it }
                    }
                    cover = loaded.coverBitmap().asComposeImageBitmap()
                    art = loaded
                    pendingArt = null
                    layout = layoutFor(key, layout, loaded.item.tracks.isNotEmpty())
                    loaded
                }
                val index = if (cardOnly) null else selected
                val requestedLayout = layout
                val rendered = withContext(renderer) {
                    current.render(index, requestedLayout).also { pendingImage = it }
                }
                image = rendered.asComposeImageBitmap()
                pendingImage = null
                if (index != null) palette = current.colors
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (isActive) message = failureText(e)
            } finally {
                pendingImage?.close()
                pendingArt?.close()
                if (isActive) working = false
            }
        }
    }

    /** 保存时只对当前预览的不可变像素编码。切换链接或版式后不显示旧文件提示。 */
    fun save(folder: Path) {
        if (saving) return
        val key = resource ?: return
        val snapshot = image ?: return
        // 在切歌前保留像素引用。即使协程在执行前就被取消，完成回调也会释放该引用。
        val pixels = snapshot.asSkiaBitmap().makeClone()
        saving = true
        message = ""
        output = null
        scope.launch {
            try {
                val saved = withContext(Dispatchers.IO) { savePng(folder, key, pixels.pngBytes()) }
                if (image === snapshot) output = saved
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (image === snapshot) message = failureText(e)
            } finally {
                saving = false
            }
        }.invokeOnCompletion { pixels.close() }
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
