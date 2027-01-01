package app.share2image.android

import app.share2image.core.TextKey
import app.share2image.core.Spotify

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.core.content.edit
import androidx.core.net.toUri
import androidx.core.view.WindowCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.launch

/** Android 的系统入口。它只负责接收链接和与系统交互，耗时的工作都由 EditorModel 调度。 */
class MainActivity : ComponentActivity() {
    private var pendingAutoPaste = false
    // 旋转屏幕时系统重建 Activity，但同一任务的 ViewModel 仍然可用。
    private val editor by lazy { ViewModelProvider(this)[EditorModel::class.java] }

    /** 优先恢复编辑状态或接收外部分享，只有全新安装后直接打开才加载示例。 */
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val example = takeFirstLaunchLink()
        if (!editor.restoreFrom(savedInstanceState)) {
            when {
                intent?.action != Intent.ACTION_MAIN -> receive(intent)
                editor.autoPaste -> pendingAutoPaste = true
                example != null -> editor.changeLink(example)
            }
        }

        // 只有页面真正回到前台时才启动系统分享，避免在后台打断用户正在做的事。
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.RESUMED) {
                editor.events.collect { event ->
                    when (event) {
                        is EditorEvent.Notice -> notifyUser(event.text)
                        is EditorEvent.OpenShare -> {
                            // 从后台返回前可能已经收到新分享，出队时再次核对版式和编辑会话。
                            if (event.snapshot == editor.state.shareSnapshot) share(event)
                        }
                    }
                }
            }
        }
        setContent { ShareEditor(editor, onOpenItem = ::openItem, onDarkChanged = ::adjustSystemBars) }
    }

    /** 首次进入就记录已启动。即使来自分享、恢复了空输入或下载失败，之后也不再填入示例。 */
    private fun takeFirstLaunchLink(): String? {
        val preferences = getPreferences(MODE_PRIVATE)
        if (preferences.contains("launched")) return null
        preferences.edit { putBoolean("launched", true) }
        if (intent?.action != Intent.ACTION_MAIN) return null

        // 旧版没有启动标记。用安装时间排除覆盖升级，读取失败时保持输入框为空。
        val info = try {
            @Suppress("DEPRECATION")
            packageManager.getPackageInfo(packageName, 0)
        } catch (_: PackageManager.NameNotFoundException) {
            return null
        }
        return firstInstallLink(info.firstInstallTime, info.lastUpdateTime)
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
        pendingAutoPaste = false
        setIntent(intent)
        receive(intent)
    }

    /** 启动时等窗口获得焦点再读取一次，切回前台不重复读取。 */
    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (!hasFocus || !pendingAutoPaste) return
        pendingAutoPaste = false
        if (editor.autoPaste && editor.state.link.isEmpty()) {
            Spotify.clipboardUrl(clipboardText())?.let(editor::changeLink)
        }
    }

    /** 请求编辑器保存轻量状态，系统回收进程后可恢复链接、歌单版式、范围和自选底色。 */
    override fun onSaveInstanceState(outState: Bundle) {
        editor.saveTo(outState)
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

    /** 打开当前歌曲、专辑或歌单的规范地址，不使用输入框中的任意网址。 */
    private fun openItem(item: DecodedItem) {
        if (editor.state.item !== item) return
        launchExternal(Intent(Intent.ACTION_VIEW, item.link.url.toUri()))
    }

    /** 发送 PNG 和对应链接。接收应用仅能临时读取这一个 URI，不能修改相册和其他文件。 */
    private fun share(event: EditorEvent.OpenShare) {
        val send = Intent(Intent.ACTION_SEND).apply {
            type = ImageOutput.MIME
            putExtra(Intent.EXTRA_STREAM, event.uri)
            putExtra(Intent.EXTRA_TEXT, event.snapshot.url)
            clipData = ClipData.newUri(contentResolver, editor.language[TextKey.SPOTIFY_IMAGE], event.uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        launchExternal(Intent.createChooser(send, editor.language[TextKey.SHARE_IMAGE]))
    }

    /** 统一处理设备上没有目标应用、系统策略禁止跳转两种常见情况。 */
    private fun launchExternal(target: Intent) {
        try {
            startActivity(target)
        } catch (_: ActivityNotFoundException) {
            notifyUser(TextKey.NO_APP.id)
        } catch (_: SecurityException) {
            notifyUser(TextKey.ACTION_BLOCKED.id)
        }
    }

    /** 短暂显示导出结果，不让提示框阻塞用户继续编辑。 */
    private fun notifyUser(message: String) {
        Toast.makeText(this, editor.language.message(message), Toast.LENGTH_SHORT).show()
    }
}
