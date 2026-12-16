package app.share2image.android

import android.app.Application
import android.graphics.Bitmap
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.edit
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import app.share2image.core.Geometry
import app.share2image.core.Spotify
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

/** 外观只决定应用按钮、文字和背景的颜色，不改变已经做好的分享图。 */
internal enum class Appearance(val label: String) {
    SYSTEM("跟随系统"), LIGHT("浅色"), DARK("深色")
}

/** 两种输出共用相同内卡。像素尺寸也用来核对导出前是否拿到了正确图片。 */
internal enum class Frame(val label: String, val width: Int, val height: Int) {
    FULL("带底图", Geometry.WIDTH, Geometry.HEIGHT),
    CARD("仅卡片", Geometry.CARD_WIDTH, Geometry.CARD_HEIGHT);

    /** 用同一处存放的宽高显示尺寸，避免界面文字与生成文件不一致。 */
    val dimensions: String get() = "$width × $height"
}

/** 界面发起的两种导出请求。保存写入相册，分享仅创建临时文件。 */
internal enum class Destination { GALLERY, SHARE }

/** 同一首歌只解码一次封面。图片的所有权归应用，供多个预览和后台保存任务安全读取。 */
internal data class Song(
    val id: String,
    val title: String,
    val artist: String,
    val cover: Bitmap
) {
    /** 始终重建官方地址，不把用户输入中的跟踪参数继续分享出去。 */
    val url: String get() = "https://open.spotify.com/track/$id"
}

/** 所有需要在屏幕旋转后保留的编辑内容。图片不写入系统 Bundle，防止超过系统大小限制。 */
internal data class EditorState(
    val link: String = "",
    val id: String? = null,
    val song: Song? = null,
    val appearance: Appearance = Appearance.SYSTEM,
    val frame: Frame = Frame.FULL,
    val palette: List<Int> = emptyList(),
    val appliedIndex: Int = 0,
    val fetching: Boolean = false,
    val extracting: Boolean = false,
    val exporting: Boolean = false,
    val inputError: String? = null,
    val fetchError: String? = null,
    val paletteError: String? = null,
    // 每次更换曲目都加一。即使用户先输入 A 再输入 B 又返回 A，也能分清新旧任务。
    val generation: Long = 0,
    val fromShare: Long = 0
)

/** 一次性事件从后台交给当前可见的 Activity，屏幕旋转不应重复弹出分享菜单。 */
internal sealed interface EditorEvent {
    data class Notice(val text: String) : EditorEvent
    data class OpenShare(val uri: Uri, val url: String, val generation: Long) : EditorEvent
}

/**
 * 管理一次编辑会话。所有 state 赋值都在主线程执行，网络、图像计算和写文件则在后台执行。
 * AndroidViewModel 不持有 Activity，屏幕旋转时可以保留仍在工作的任务。
 */
internal class EditorModel(app: Application) : AndroidViewModel(app) {
    private val preferences = app.getSharedPreferences("appearance", Application.MODE_PRIVATE)
    private val eventQueue = Channel<EditorEvent>(Channel.BUFFERED)
    val events = eventQueue.receiveAsFlow()

    var state by mutableStateOf(EditorState(appearance = readAppearance()))
        private set

    private var queryJob: Job? = null
    private var paletteJob: Job? = null
    // 有些网络实现即使收到取消请求也要等到超时再退出。限流可避免快速粘贴耗尽线程和内存。
    private val querySlots = Semaphore(2)
    private val renderLock = Mutex()

    /** 若旧版本保存的选项已失效，安全地退回跟随系统。 */
    private fun readAppearance(): Appearance {
        val name = preferences.getString("mode", null)
        return Appearance.entries.firstOrNull { it.name == name } ?: Appearance.SYSTEM
    }

    /** 将用户的明暗偏好写入应用私有配置，并让 Compose 自动更新当前界面。 */
    fun changeAppearance(value: Appearance) {
        preferences.edit { putString("mode", value.name) }
        state = state.copy(appearance = value)
    }

    /** 外部应用传来新链接后先返回制作页，再交给与手动粘贴相同的校验流程。 */
    fun receiveShare(text: String) {
        state = state.copy(fromShare = state.fromShare + 1)
        if (text.isBlank()) {
            replaceSource("", null, "未收到歌曲链接，请重新分享或粘贴网址。")
        } else {
            changeLink(text)
        }
    }

    /** 接收输入框的每次变化。非法地址立即清空旧预览，合法地址只在曲目变化时重新联网。 */
    fun changeLink(text: String) {
        if (text.length > 8192) {
            replaceSource("", null, "地址过长，请粘贴单条 Spotify 歌曲链接。")
            return
        }
        if (text.isBlank()) {
            replaceSource("", null, null)
            return
        }
        val id = try {
            Spotify.parse(text.trim())
        } catch (error: IllegalArgumentException) {
            replaceSource(text, null, error.message ?: "请检查 Spotify 歌曲链接。")
            return
        }
        if (state.id == id) {
            // 仅分享跟踪参数不同，继续使用原封面和已经确认的颜色。
            state = state.copy(link = text)
            return
        }
        replaceSource(text, id, null)
    }

    /** 用户主动重试时重新获取同一首歌，旧任务即便完成也不能覆盖新结果。 */
    fun retry() {
        val id = state.id ?: return
        replaceSource(state.link, id, null)
    }

    /** 取消过时的工作，重置与旧图有关的全部状态，再启动新的请求。 */
    private fun replaceSource(text: String, id: String?, error: String?) {
        queryJob?.cancel()
        paletteJob?.cancel()
        val generation = state.generation + 1
        state = EditorState(
            link = text, id = id, inputError = error, generation = generation,
            frame = state.frame, appearance = state.appearance, fromShare = state.fromShare,
            fetching = id != null, exporting = state.exporting
        )
        if (id == null) return

        queryJob = viewModelScope.launch {
            // 留出短暂的连续输入时间。在此期间重新输入就不会发送多余的请求。
            delay(300)
            try {
                val song = querySlots.withPermit {
                    val track = runInterruptible(Dispatchers.IO) { Spotify.resolve(id) }
                    ensureActive()
                    require(track.id == id) { "返回的曲目与链接不匹配，请重新加载。" }
                    withContext(Dispatchers.Default) { Artwork.decode(track) }
                }
                if (generation != state.generation) return@launch
                state = state.copy(song = song, fetching = false)
                startPaletteIfNeeded()
            } catch (cancelled: CancellationException) {
                // 取消属于正常换歌操作，不把它显示成网络失败。
                throw cancelled
            } catch (failure: Exception) {
                if (generation != state.generation) return@launch
                val hint = when (failure) {
                    is IOException, is IllegalArgumentException ->
                        failure.message?.take(180) ?: "加载失败，请检查网络后重试。"
                    else -> "歌曲或封面暂时无法加载，请重试。"
                }
                state = state.copy(fetching = false, fetchError = hint)
            } catch (_: OutOfMemoryError) {
                if (generation == state.generation) {
                    state = state.copy(fetching = false, fetchError = "暂时没有足够内存读取封面，请稍后重试。")
                }
            }
        }
    }

    /** 仅在需要底图时分析封面。重新开启底图会优先复用这首歌已经计算好的调色板。 */
    private fun startPaletteIfNeeded() {
        val current = state
        val song = current.song ?: return
        if (current.frame == Frame.CARD || current.extracting || current.palette.isNotEmpty()) return
        state = current.copy(extracting = true, paletteError = null)
        paletteJob = viewModelScope.launch {
            try {
                val palette = withContext(Dispatchers.Default) { Artwork.analyze(song.cover) }
                if (state.generation != current.generation || state.frame != Frame.FULL) return@launch
                state = state.copy(extracting = false, palette = palette)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                paletteFailed(current.generation)
            } catch (_: OutOfMemoryError) {
                paletteFailed(current.generation)
            }
        }
    }

    /** 取色失败时保持原有导出范围，交给用户决定重试或切换为仅卡片。 */
    private fun paletteFailed(generation: Long) {
        if (state.generation != generation || state.frame != Frame.FULL) return
        state = state.copy(extracting = false, paletteError = "无法提取底色，可以重试或选择「仅卡片」。")
    }

    /** 选「仅卡片」时停止尚未完成的取色，但保留已确认的颜色供用户切回使用。 */
    fun changeFrame(value: Frame) {
        if (value == state.frame) return
        paletteJob?.cancel()
        state = state.copy(frame = value, extracting = false, paletteError = null)
        startPaletteIfNeeded()
    }

    /** 弹窗中点击确定后才保存选色，防止过期弹窗把上一首歌的选择带进新歌。 */
    fun applyColor(generation: Long, index: Int) {
        if (generation != state.generation || index !in state.palette.indices) return
        state = state.copy(appliedIndex = index)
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
        if (current.exporting || current.song !== request.song || request.frame != current.frame) return
        val selected = if (current.frame == Frame.CARD) null else current.palette.getOrNull(current.appliedIndex)
        if (request.background != selected || image.width != current.frame.width || image.height != current.frame.height) return
        state = state.copy(exporting = true)
        viewModelScope.launch {
            try {
                val event = withContext(Dispatchers.IO) {
                    val app = getApplication<Application>()
                    when (destination) {
                        Destination.GALLERY -> {
                            ImageOutput.save(app, image, request.song.id)
                            EditorEvent.Notice("已保存到相册的 Share2Image 文件夹")
                        }
                        Destination.SHARE -> {
                            val uri = ImageOutput.prepareShare(app, image, request.song.id)
                            EditorEvent.OpenShare(uri, request.song.url, current.generation)
                        }
                    }
                }
                // 用户若在写入分享缓存期间已经换歌，绝不弹出旧歌的分享窗口。
                if (event is EditorEvent.Notice || current.generation == state.generation) {
                    eventQueue.send(event)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                eventQueue.send(EditorEvent.Notice("写入 PNG 失败，请检查手机存储空间后重试。"))
            } catch (_: OutOfMemoryError) {
                eventQueue.send(EditorEvent.Notice("暂时没有足够内存导出，请稍后重试。"))
            } finally {
                state = state.copy(exporting = false)
            }
        }
    }
}
