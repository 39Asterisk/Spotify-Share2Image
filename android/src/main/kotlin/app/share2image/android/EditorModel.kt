package app.share2image.android

import app.share2image.core.TextKey
import app.share2image.core.UiLanguage
import android.app.Application
import android.graphics.Bitmap
import android.net.Uri
import android.os.Bundle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.edit
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import app.share2image.core.CardLayout
import app.share2image.core.HttpProxy
import app.share2image.core.Palette
import app.share2image.core.ShareItem
import app.share2image.core.Spotify
import app.share2image.core.SpotifyLink
import app.share2image.core.layoutFor
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.io.IOException

/** 界面发起的两种导出请求。保存写入相册，分享仅创建临时文件。 */
internal enum class Destination { GALLERY, SHARE }

/** 所有需要在屏幕旋转后保留的编辑内容。图片不写入系统 Bundle，防止超过系统大小限制。 */
internal data class EditorState(
    val link: String = "",
    val resource: SpotifyLink? = null,
    val item: DecodedItem? = null,
    val appearance: Appearance = Appearance.SYSTEM,
    val language: UiLanguage = UiLanguage.CHINESE,
    val frame: Frame = Frame.FULL,
    val preferredLayout: CardLayout? = null,
    val palette: List<Int> = emptyList(),
    val confirmedColor: ConfirmedColor? = null,
    val renderAttempt: Long = 0,
    val fetching: Boolean = false,
    val extracting: Boolean = false,
    val exporting: Boolean = false,
    val inputError: String? = null,
    val fetchError: String? = null,
    val paletteError: String? = null,
    // 每次更换资源或重新加载都加一。即使用户先输入 A 再输入 B 又返回 A，也能分清新旧任务。
    val generation: Long = 0,
    val fromShare: Long = 0
) {
    /** 新歌单默认显示列表，空歌单即使之前选择过列表也只能导出封面。 */
    val layout: CardLayout get() = layoutFor(resource, preferredLayout, item?.tracks?.isNotEmpty() ?: true)

    /** 自动推荐色在第一项，自选色根据当前色板中的实际位置显示。 */
    val appliedIndex: Int get() = confirmedColor?.indexIn(palette) ?: 0

    /** 使用已确认的底色计算快照。只有资源和成图所需的底色都就绪后才允许导出。 */
    val shareSnapshot: ShareSnapshot?
        get() = snapshotForShare(item?.link, generation, fromShare, layout, frame, palette.getOrNull(appliedIndex), language)
}

/** 一次性事件从后台交给当前可见的 Activity，屏幕旋转不应重复弹出分享菜单。 */
internal sealed interface EditorEvent {
    data class Notice(val text: String) : EditorEvent
    data class OpenShare(val uri: Uri, val snapshot: ShareSnapshot) : EditorEvent
}

/**
 * 管理一次编辑会话。所有 state 赋值都在主线程执行，网络、图像计算和写文件则在后台执行。
 * AndroidViewModel 不持有 Activity，屏幕旋转时可以保留仍在工作的任务。
 */
internal class EditorModel @JvmOverloads constructor(
    app: Application,
    private val resolve: ((SpotifyLink) -> ShareItem)? = null,
    private val analyze: (Bitmap) -> List<Int> = Artwork::analyze
) : AndroidViewModel(app) {
    private companion object {
        const val KEY_PROXY = "http.proxy"
        const val KEY_APPEARANCE = "mode"
        const val KEY_LANGUAGE = "ui.language"
        const val KEY_AUTO_PASTE = "ui.autoPaste"
        const val KEY_LINK = "editor.link"
        const val KEY_CARD = "editor.cardOnly"
        const val KEY_LAYOUT = "editor.playlistLayout"
        const val KEY_COLOR_URL = "editor.colorUrl"
        const val KEY_COLOR = "editor.color"
    }

    private val preferences = app.getSharedPreferences("appearance", Application.MODE_PRIVATE)
    val language get() = state.language
    var autoPaste by mutableStateOf(preferences.all[KEY_AUTO_PASTE] == true)
        private set

    /** 保存下次启动时是否检查剪贴板的偏好。 */
    fun changeAutoPaste(enabled: Boolean) {
        preferences.edit { putBoolean(KEY_AUTO_PASTE, enabled) }
        autoPaste = enabled
    }

    /** 立即保存语言偏好，保留当前编辑状态。 */
    fun changeLanguage(value: UiLanguage) {
        preferences.edit { putString(KEY_LANGUAGE, value.tag) }
        state = state.copy(language = value)
    }

    var proxyAddress by mutableStateOf(preferences.all[KEY_PROXY] as? String ?: "")
        private set

    /** 仅在用户确认后更新私有配置，已经开始的加载继续使用原来的代理。 */
    fun changeProxy(address: String) {
        val proxy = HttpProxy.parse(address)
        preferences.edit { putString(KEY_PROXY, proxy.address) }
        proxyAddress = proxy.address
    }

    private val eventQueue = Channel<EditorEvent>(Channel.BUFFERED)
    val events = eventQueue.receiveAsFlow()

    // getString 遇到旧版本存入的非字符串会抛异常。先取原始值，由恢复规则检查类型。
    var state by mutableStateOf(EditorState(
        appearance = appearanceFor(preferences.all[KEY_APPEARANCE]),
        language = UiLanguage.from(preferences.all[KEY_LANGUAGE] as? String)
    ))
        private set

    private var queryJob: Job? = null
    private var paletteJob: Job? = null
    // 有些网络实现即使收到取消请求也要等到超时再退出。限流可避免快速粘贴耗尽线程和内存。
    private val querySlots = Semaphore(2)
    private val renderLock = Mutex()

    /** 只保存短文本、范围、歌单版式和确认的自选色。弹窗试色、封面和预览均不写入系统状态。 */
    fun saveTo(out: Bundle) {
        val current = state
        out.putString(KEY_LINK, current.link)
        out.putBoolean(KEY_CARD, current.frame == Frame.CARD)
        out.putString(KEY_LAYOUT, current.preferredLayout?.name)
        out.putString(KEY_COLOR_URL, current.confirmedColor?.url)
        current.confirmedColor?.let { out.putInt(KEY_COLOR, it.argb) }
    }

    /** 旋转时沿用现有会话。进程重建时先恢复链接，再暂存同一对象的版式和选色。 */
    fun restoreFrom(saved: Bundle?): Boolean {
        if (state.generation != 0L) return true
        if (saved?.containsKey(KEY_LINK) != true) return false
        changeFrame(if (saved.getBoolean(KEY_CARD)) Frame.CARD else Frame.FULL)
        updateLink(saved.getString(KEY_LINK).orEmpty())
        val resource = state.resource ?: return true
        if (resource is SpotifyLink.Playlist) {
            val name = saved.getString(KEY_LAYOUT)
            state = state.copy(preferredLayout = CardLayout.entries.firstOrNull { it.name == name })
        }
        val url = saved.getString(KEY_COLOR_URL)
        if (url != null && saved.containsKey(KEY_COLOR)) {
            val color = ConfirmedColor(url, saved.getInt(KEY_COLOR))
            state = state.copy(confirmedColor = color.forResource(resource))
        }
        return true
    }

    /** 将用户的明暗偏好写入应用私有配置，并让 Compose 自动更新当前界面。 */
    fun changeAppearance(value: Appearance) {
        preferences.edit { putString(KEY_APPEARANCE, value.name) }
        state = state.copy(appearance = value)
    }

    /** 外部应用传来新链接后先返回制作页，再交给与手动粘贴相同的校验流程。 */
    fun receiveShare(text: String) {
        state = state.copy(fromShare = state.fromShare + 1)
        if (text.isBlank()) {
            replaceSource("", null, TextKey.LINK_MISSING.id)
        } else {
            updateLink(text)
        }
    }

    /** 输入框逐字编辑时短暂等待，粘贴完整网址后直接加载。 */
    fun changeLink(text: String) = updateLink(text, fromInput = true)

    /** 系统分享和恢复也要先校验链接。非法地址立即清空旧预览，仅跟踪参数变化时不重复联网。 */
    private fun updateLink(text: String, fromInput: Boolean = false) {
        if (text.length > Spotify.MAX_INPUT_LENGTH) {
            replaceSource("", null, TextKey.LINK_TOO_LONG.id)
            return
        }
        if (text.isBlank()) {
            replaceSource("", null, null)
            return
        }
        val resource = try {
            Spotify.parseLink(text.trim())
        } catch (error: IllegalArgumentException) {
            replaceSource(text, null, error.message ?: TextKey.LINK_INVALID.id)
            return
        }
        if (state.resource?.url == resource.url) {
            state = state.copy(link = text)
            return
        }
        replaceSource(text, resource, null, debounce = fromInput && Spotify.shouldDebounce(state.link, text))
    }

    /** 只重试失败的阶段。绘图失败时变更预览任务编号，保留原封面和选色，不会重新下载。 */
    fun retry(generation: Long) {
        val current = state
        val resource = current.resource ?: return
        if (current.generation != generation || current.fetching || current.extracting) return
        when (retryStage(current.item != null, current.frame == Frame.FULL, current.palette)) {
            RetryStage.LOAD -> replaceSource(current.link, resource, null)
            RetryStage.PALETTE -> startPaletteIfNeeded()
            RetryStage.PREVIEW -> state = current.copy(renderAttempt = current.renderAttempt + 1)
        }
    }

    /** 取消过时的工作，重置与旧图有关的全部状态，再启动新的请求。 */
    private fun replaceSource(text: String, resource: SpotifyLink?, error: String?, debounce: Boolean = false) {
        queryJob?.cancel()
        paletteJob?.cancel()
        val generation = state.generation + 1
        state = EditorState(
            link = text, resource = resource, inputError = error, generation = generation,
            frame = state.frame, appearance = state.appearance, language = state.language, fromShare = state.fromShare,
            preferredLayout = state.preferredLayout.takeIf { state.resource?.url == resource?.url },
            confirmedColor = state.confirmedColor?.forResource(resource),
            fetching = resource != null, exporting = state.exporting
        )
        if (resource == null) return

        queryJob = viewModelScope.launch {
            if (debounce) delay(300)
            try {
                val item = querySlots.withPermit {
                    val address = proxyAddress
                    val source = runInterruptible(Dispatchers.IO) {
                        resolve?.invoke(resource) ?: Spotify.load(resource, proxy = HttpProxy.parse(address))
                    }
                    ensureActive()
                    require(source.link.url == resource.url) { TextKey.WRONG_RESOURCE.id }
                    withContext(Dispatchers.Default) { Artwork.decode(source) }
                }
                if (generation != state.generation) return@launch
                state = state.copy(item = item, fetching = false)
                startPaletteIfNeeded()
            } catch (cancelled: CancellationException) {
                // 切换链接时会主动取消旧请求，不把它显示成网络失败。
                throw cancelled
            } catch (failure: Exception) {
                if (generation != state.generation) return@launch
                val hint = when (failure) {
                    is IOException, is IllegalArgumentException ->
                        failure.message?.take(180) ?: TextKey.LOAD_ERROR.id
                    else -> TextKey.CONTENT_ERROR.id
                }
                state = state.copy(fetching = false, fetchError = hint)
            } catch (_: OutOfMemoryError) {
                if (generation == state.generation) {
                    state = state.copy(fetching = false, fetchError = TextKey.COVER_MEMORY.id)
                }
            }
        }
    }

    /** 仅在需要底图时分析封面。重新开启底图会优先复用已经计算好的调色板。 */
    private fun startPaletteIfNeeded() {
        val current = state
        val item = current.item ?: return
        if (current.frame == Frame.CARD || current.extracting || current.palette.isNotEmpty()) return
        state = current.copy(extracting = true, paletteError = null)
        paletteJob = viewModelScope.launch {
            val palette = try {
                withContext(Dispatchers.Default) {
                    Palette.forResource(item.link, analyze(item.cover))
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                emptyList()
            } catch (_: OutOfMemoryError) {
                emptyList()
            }
            // 连续切换「带底图 → 仅卡片 → 带底图」时资源序号不变。旧任务即便在取消后抛出
            // 普通异常，也不能结束新任务的加载状态或用旧错误覆盖新色板。
            ensureActive()
            if (state.generation != current.generation || state.frame != Frame.FULL) return@launch
            state = if (palette.isEmpty()) {
                state.copy(extracting = false, paletteError = TextKey.PALETTE_ERROR.id)
            } else {
                state.copy(extracting = false, paletteError = null, palette = palette,
                    confirmedColor = state.confirmedColor?.forResource(item.link, palette))
            }
        }
    }

    /** 选「仅卡片」时停止尚未完成的取色，但保留已确认的颜色供用户切回使用。 */
    fun changeFrame(value: Frame) {
        if (value == state.frame) return
        paletteJob?.cancel()
        state = state.copy(frame = value, extracting = false, paletteError = null)
        startPaletteIfNeeded()
    }

    /** 歌单版式只影响预览，不重新加载图片或清空底色。没有曲目的歌单只显示封面。 */
    fun changeLayout(value: CardLayout) {
        if (state.resource !is SpotifyLink.Playlist || state.layout == value) return
        if (value == CardLayout.LIST && state.item?.tracks?.isEmpty() == true) return
        state = state.copy(preferredLayout = value)
    }

    /** 弹窗中点击确定后才保存选色，防止过期弹窗把上一条链接的选择带入新资源。 */
    fun applyColor(generation: Long, index: Int) {
        val resource = state.resource ?: return
        if (generation != state.generation || index !in state.palette.indices) return
        val color = if (index == 0) null else ConfirmedColor(resource.url, state.palette[index])
        state = state.copy(confirmedColor = color)
    }

    /** 图片在后台逐张绘制，串行锁限制同时驻留内存的大图数量。 */
    suspend fun render(request: RenderRequest): Bitmap = withContext(Dispatchers.Default) {
        renderLock.withLock {
            ensureActive()
            Artwork.render(getApplication<Application>().resources, request)
        }
    }

    /** 仅导出当前已确认的预览快照。这里再次校验，可挡住快速连点和过期弹窗回调。 */
    fun export(request: RenderRequest, image: Bitmap, destination: Destination) {
        val current = state
        if (current.exporting || current.item !== request.item || request.frame != current.frame ||
            request.layout != current.layout) return
        val snapshot = current.shareSnapshot ?: return
        if (snapshot.playlistLanguage != null && request.language != snapshot.playlistLanguage) return
        if (request.background != snapshot.background || image.width != request.width || image.height != request.height) return
        state = state.copy(exporting = true)
        viewModelScope.launch {
            try {
                val event = withContext(Dispatchers.IO) {
                    val app = getApplication<Application>()
                    when (destination) {
                        Destination.GALLERY -> {
                            ImageOutput.save(app, image, request.item.link)
                            EditorEvent.Notice(TextKey.GALLERY_SAVED.id)
                        }
                        Destination.SHARE -> {
                            val uri = ImageOutput.prepareShare(app, image, request.item.link)
                            EditorEvent.OpenShare(uri, snapshot)
                        }
                    }
                }
                // 相册按点击时的图片保存并提示结果。若写缓存期间已换链接、版式、范围或底色，
                // 就不再请求系统弹出旧图片的分享窗口。
                if (event is EditorEvent.Notice || snapshot == state.shareSnapshot) {
                    eventQueue.send(event)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                eventQueue.send(EditorEvent.Notice(TextKey.GALLERY_ERROR.id))
            } catch (_: OutOfMemoryError) {
                eventQueue.send(EditorEvent.Notice(TextKey.EXPORT_MEMORY.id))
            } finally {
                state = state.copy(exporting = false)
            }
        }
    }
}
