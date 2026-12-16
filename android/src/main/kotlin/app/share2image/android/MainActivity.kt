package app.share2image.android

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.core.net.toUri
import androidx.core.view.WindowCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.launch

/** Android 的系统入口。它只负责接收链接和与系统交互，耗时的工作都由 EditorModel 调度。 */
class MainActivity : ComponentActivity() {
    // 旋转屏幕时系统重建 Activity，但同一任务的 ViewModel 仍然可用。
    private val editor by lazy { ViewModelProvider(this)[EditorModel::class.java] }

    /** 首次启动时接收外部分享，或在系统回收进程后恢复用户最后编辑的文本。 */
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (editor.state.generation == 0L) {
            if (savedInstanceState?.containsKey(KEY_LINK) == true) {
                if (savedInstanceState.getBoolean(KEY_CARD)) editor.changeFrame(Frame.CARD)
                editor.changeLink(savedInstanceState.getString(KEY_LINK).orEmpty())
            } else {
                receive(intent)
            }
        }

        // 只有页面真正回到前台时才启动系统分享，避免在后台打断用户正在做的事。
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.RESUMED) {
                editor.events.collect { event ->
                    when (event) {
                        is EditorEvent.Notice -> notifyUser(event.text)
                        is EditorEvent.OpenShare -> {
                            if (event.generation == editor.state.generation) share(event)
                        }
                    }
                }
            }
        }
        setContent { ShareEditor(editor, onOpenSong = ::openSong, onDarkChanged = ::adjustSystemBars) }
    }

    /** 应用可以单独切换深浅色。让状态栏和导航图标与当前页面保持对比，避免看不清时间和电量。 */
    private fun adjustSystemBars(dark: Boolean) {
        val bars = WindowCompat.getInsetsController(window, window.decorView)
        bars.isAppearanceLightStatusBars = !dark
        bars.isAppearanceLightNavigationBars = !dark
    }

    /** 页面已经处于前台时，新的分享不会再经过 onCreate，必须在这里接收。 */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        receive(intent)
    }

    /** 保存短文本和画布范围，不保存大图或网络响应，避免超过 Android 的状态大小限制。 */
    override fun onSaveInstanceState(outState: Bundle) {
        outState.putString(KEY_LINK, editor.state.link)
        outState.putBoolean(KEY_CARD, editor.state.frame == Frame.CARD)
        super.onSaveInstanceState(outState)
    }

    /** 仅接收文本类型的分享。遇到格式错误或不可信的扩展参数，回到可编辑的输入框。 */
    private fun receive(incoming: Intent?) {
        if (incoming?.action != Intent.ACTION_SEND || incoming.type != "text/plain") return
        val text = try {
            incoming.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString().orEmpty()
        } catch (_: RuntimeException) {
            // 其他应用可能放入了系统无法反序列化的对象，忽略它即可。
            ""
        }
        editor.receiveShare(text)
    }

    /** 通过规范的 HTTPS 歌曲地址打开 Spotify 或浏览器，不使用输入框中的任意网址。 */
    private fun openSong(song: Song) {
        if (editor.state.song !== song) return
        launchExternal(Intent(Intent.ACTION_VIEW, song.url.toUri()))
    }

    /** 发送 PNG 和原曲链接。接收应用仅能临时读取这一个 URI，不能修改相册和其他文件。 */
    private fun share(event: EditorEvent.OpenShare) {
        val send = Intent(Intent.ACTION_SEND).apply {
            type = ImageOutput.MIME
            putExtra(Intent.EXTRA_STREAM, event.uri)
            putExtra(Intent.EXTRA_TEXT, event.url)
            clipData = ClipData.newUri(contentResolver, "歌曲分享图", event.uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        launchExternal(Intent.createChooser(send, "分享歌曲图片"))
    }

    /** 统一处理设备上没有目标应用、系统策略禁止跳转两种常见情况。 */
    private fun launchExternal(target: Intent) {
        try {
            startActivity(target)
        } catch (_: ActivityNotFoundException) {
            notifyUser("手机上没有能处理此操作的应用。")
        } catch (_: SecurityException) {
            notifyUser("系统没有允许此次操作，请稍后重试。")
        }
    }

    /** 短暂显示导出结果，不让提示框阻塞用户继续编辑。 */
    private fun notifyUser(message: String) {
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
    }

    private companion object {
        // 保存状态时用固定键名，恢复时才能找到相应的字段。
        const val KEY_LINK = "editor.link"
        const val KEY_CARD = "editor.cardOnly"
    }
}
