package app.share2image.windows

import app.share2image.core.TextKey
import app.share2image.core.UiLanguage

import androidx.compose.ui.awt.ComposeWindow
import java.awt.Color
import java.awt.Dimension
import java.awt.Font
import java.awt.Graphics
import java.awt.Graphics2D
import java.awt.RenderingHints
import java.awt.event.ComponentAdapter
import java.awt.event.ComponentEvent
import java.awt.event.WindowAdapter
import java.awt.event.WindowEvent
import java.nio.file.Path
import javax.swing.JButton
import javax.swing.JMenuBar
import javax.swing.JOptionPane
import javax.swing.SwingUtilities
import kotlin.math.roundToInt

/** 只在图形窗口创建后初始化。命令行、离屏预览和安装程序均不会加载 Windows App SDK。 */
private object NativeTitleBar {
    init {
        val directory = Path.of(checkNotNull(System.getProperty("skiko.library.path")))
        require(directory.isAbsolute) { TextKey.APP_DIR_MISSING.id }
        // Share2Image.exe 的内嵌清单提供 WinRT 激活映射。先从 EXE 所在目录加载同版运行时。
        System.load(directory.parent.resolve("Microsoft.WindowsAppRuntime.dll").toString())
        System.load(directory.resolve("TitleBridge.dll").toString())
    }

    /** 返回 DPI、标题栏高度、左保留宽度、齿轮右边距和宽度，长度单位为物理像素。 */
    external fun sync(handle: Long, attach: Boolean, dark: Boolean): IntArray?
}

/** 以右侧为锚点换算两个边界，避免独立舍入宽度和边距后造成偏移。 */
internal data class CaptionLayout(val height: Int, val left: Int, val right: Int, val gearWidth: Int) {
    companion object {
        /** AWT 使用逻辑坐标，原生按钮组和交互区已经按当前显示器的 DPI 缩放。 */
        fun fromPixels(pixels: IntArray): CaptionLayout {
            val (dpi, height, left, right, width) = pixels
            require(dpi > 0 && height > 0 && left >= 0 && right > 0 && width > 0)
            /** 使用与 Win32 MulDiv 一致的正数舍入规则。 */
            fun dip(px: Int) = (px * 96.0 / dpi).roundToInt()
            return CaptionLayout(dip(height), dip(left), dip(right), dip(right + width) - dip(right))
        }
    }
}

/** 让 Skia 的子窗口从标题栏下方开始。标题栏只画应用标识和设置，三键由 Windows 覆盖绘制。 */
internal class WindowTitleBar(
    private val frame: ComposeWindow, private var language: UiLanguage, openSettings: () -> Unit
) : JMenuBar() {
    private var layoutInfo = CaptionLayout(0, 0, 0, 0)
    private var dark = false
    private var attached = false
    private var pending = false
    private var failed = false
    private val gear = object : JButton("\uE713") {
        /** 使用 Windows 字体中的齿轮符号，保留标准按钮的焦点、键盘操作与辅助功能。 */
        override fun paintComponent(g: Graphics) {
            val graphics = g.create() as Graphics2D
            try {
                graphics.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
                if (model.isRollover || model.isPressed || isFocusOwner) {
                    graphics.color = Color(when {
                        dark -> if (model.isPressed) 0x335A4E else 0x283F38
                        model.isPressed -> 0xCDE7DE
                        else -> 0xE6F1ED
                    })
                    graphics.fillRoundRect(2, 2, width - 4, height - 4, 8, 8)
                }
                graphics.font = font
                graphics.color = Color(when {
                    !frame.isActive -> if (dark) 0x95A59E else 0x6A7773
                    dark -> 0x98E7C6
                    else -> 0x095D45
                })
                val fm = graphics.fontMetrics
                graphics.drawString(text, (width - fm.stringWidth(text)) / 2, (height - fm.height) / 2 + fm.ascent)
            } finally {
                graphics.dispose()
            }
        }
    }

    init {
        layout = null
        isBorderPainted = false
        border = null
        isOpaque = true
        gear.font = Font("Segoe Fluent Icons", Font.PLAIN, 16).let {
            if (it.canDisplay('\uE713')) it else Font("Segoe MDL2 Assets", Font.PLAIN, 16)
        }
        updateLanguage(language)
        gear.isRolloverEnabled = true
        gear.addActionListener { openSettings() }
        add(gear)
    }

    /** 原生层返回标准高度，菜单栏不额外占用一行。 */
    override fun getPreferredSize() = Dimension(0, layoutInfo.height)

    /** 右保留区包含 Windows 按钮组及其与齿轮之间的间距。 */
    override fun doLayout() {
        gear.setBounds(width - layoutInfo.right - layoutInfo.gearWidth, 0, layoutInfo.gearWidth, height)
    }

    /** 有系统图标时只画标题，避免留下两份图标。 */
    override fun paintComponent(g: Graphics) {
        val graphics = g.create() as Graphics2D
        try {
            graphics.color = if (dark) Color(0x202327) else Color.WHITE
            graphics.fillRect(0, 0, width, height)
            graphics.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC)
            graphics.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON)
            val left = layoutInfo.left
            if (left == 0) graphics.drawImage(frame.iconImage, 12, (height - 18) / 2, 18, 18, null)
            graphics.font = Font("Segoe UI", Font.BOLD, 13)
            graphics.color = Color(when {
                !frame.isActive -> if (dark) 0xA2ACA8 else 0x697873
                dark -> 0xF0F4F2
                else -> 0x19251F
            })
            val fm = graphics.fontMetrics
            graphics.drawString(frame.title, if (left == 0) 38 else left + 4, (height - fm.height) / 2 + fm.ascent)
        } finally {
            graphics.dispose()
        }
    }

    /** 必须在创建 AWT peer 之后、首次显示窗口之前绑定，避免标准标题栏闪现。 */
    fun attach() {
        refresh()
        attached = true
        frame.addComponentListener(object : ComponentAdapter() {
            /** 窗口缩放后，原生拖动区和设置区必须使用新的客户区宽度。 */
            override fun componentResized(e: ComponentEvent) = scheduleRefresh()
        })
        frame.addPropertyChangeListener("graphicsConfiguration") { scheduleRefresh() }
        frame.addWindowStateListener { scheduleRefresh() }
        frame.addWindowListener(object : WindowAdapter() {
            /** 在窗口显示后再次提交区域，覆盖 SDK 初始化时对输入区域的重置。 */
            override fun windowOpened(e: WindowEvent) = scheduleRefresh()
            /** 切回窗口时恢复前景色。 */
            override fun windowActivated(e: WindowEvent) = repaint()
            /** 失去焦点时弱化图标。 */
            override fun windowDeactivated(e: WindowEvent) = repaint()
        })
    }

    /** 设置页使用页面内的返回按钮，隐藏齿轮并将键盘焦点交给内容区。 */
    fun showSettingsButton(visible: Boolean) {
        if (gear.isVisible == visible) return
        gear.isVisible = visible
        if (!visible) frame.contentPane.requestFocusInWindow()
        repaint()
    }

    /** 同步更新设置按钮的悬停提示和读屏名称。 */
    fun updateLanguage(value: UiLanguage) {
        language = value
        val label = value[TextKey.SETTINGS]
        gear.toolTipText = label
        gear.accessibleContext.accessibleName = label
    }

    /** 与 Compose 编辑器使用同一深浅模式，同时更新系统标题栏的按钮主题。 */
    fun useDarkTheme(value: Boolean) {
        if (dark != value) {
            dark = value
            if (attached) scheduleRefresh()
        }
    }

    /** 合并一次窗口变更产生的多个 AWT 事件，最小化和已销毁的窗口不参与布局。 */
    private fun scheduleRefresh() {
        if (pending || failed) return
        pending = true
        SwingUtilities.invokeLater {
            pending = false
            if (frame.isShowing && !frame.isMinimized) {
                try {
                    refresh()
                } catch (problem: IllegalStateException) {
                    failed = true
                    reportTitleBarError(frame, problem, language)
                }
            }
        }
    }

    /** 更新 SDK 的命中区域后再排列 Swing 按钮。 */
    private fun refresh() {
        val handle = frame.windowHandle
        check(handle != 0L) { TextKey.WINDOW_HANDLE.id }
        val metrics = checkNotNull(NativeTitleBar.sync(handle, !attached, dark)) { TextKey.WINDOW_ATTACH.id }
        val next = CaptionLayout.fromPixels(metrics)
        if (next != layoutInfo) {
            layoutInfo = next
            frame.rootPane.revalidate()
            revalidate()
        }
        repaint()
    }
}

/** 原生初始化失败时说明实际故障，避免悄悄切换到模拟按钮。 */
internal fun reportTitleBarError(owner: ComposeWindow?, problem: Throwable, lang: UiLanguage) {
    val cause = problem.cause ?: problem
    val advice = when {
        cause is UnsatisfiedLinkError || cause.message?.startsWith("GetWindowIdFromWindow") == true ->
            TextKey.TITLEBAR_REINSTALL
        else -> TextKey.TITLEBAR_RESTART
    }
    val details = cause.message?.let(lang::message) ?: cause.javaClass.simpleName
    JOptionPane.showMessageDialog(owner, lang[TextKey.TITLEBAR_FAILED] + "\n" + lang[advice] + "\n\n" + details,
        "Share2Image", JOptionPane.ERROR_MESSAGE)
}
