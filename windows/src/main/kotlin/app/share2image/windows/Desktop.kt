package app.share2image.windows

import app.share2image.core.UiLanguage
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asComposeImageBitmap
import androidx.compose.ui.graphics.asSkiaBitmap
import androidx.compose.ui.awt.ComposeWindow
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.share2image.core.CardLayout
import app.share2image.core.SpotifyLink
import java.awt.Dimension
import java.awt.Window as AwtWindow
import java.nio.file.Path
import javax.imageio.ImageIO
import javax.swing.JFileChooser
import javax.swing.SwingUtilities
import javax.swing.WindowConstants
import javax.swing.UIManager

internal val LocalLanguage = staticCompositionLocalOf { UiLanguage.CHINESE }

/** Windows 图形入口。文件夹选择器沿用系统样式，编辑区和预览区由 Compose Desktop 绘制。 */
fun main() {
    val initialLanguage = runCatching { CliSettings().read().language }.getOrDefault(UiLanguage.CHINESE)
    SwingUtilities.invokeLater {
        runCatching { UIManager.setLookAndFeel(UIManager.getSystemLookAndFeelClassName()) }
        val frame = ComposeWindow()
        frame.title = "Share2Image"
        frame.iconImage = ImageIO.read(Editor::class.java.getResource("/share2image.png"))
        frame.defaultCloseOperation = WindowConstants.DISPOSE_ON_CLOSE
        frame.minimumSize = Dimension(390, 480)
        frame.setSize(930, 706)
        frame.setLocationRelativeTo(null)

        var settings by mutableStateOf(false)
        var ready by mutableStateOf(false)
        val caption = WindowTitleBar(frame) { settings = true }
        frame.jMenuBar = caption
        frame.setContent {
            val dark = isSystemInDarkTheme()
            var language by remember { mutableStateOf(initialLanguage) }
            val settingsLabel = language["设置"]
            SideEffect {
                caption.useDarkTheme(dark)
                caption.setSettingsLabel(settingsLabel)
            }
            val scope = rememberCoroutineScope()
            val editor = remember { Editor(scope).apply { changeLanguage(initialLanguage) } }
            if (ready) LaunchedEffect(editor) { takeFirstDesktopLink()?.let(editor::edit) }
            MaterialTheme(colorScheme = desktopScheme(dark)) {
                CompositionLocalProvider(LocalLanguage provides language) {
                    Workspace(editor, frame)
                    if (settings) SettingsDialog(onLanguageSaved = {
                        language = it
                        editor.changeLanguage(it)
                    }) { settings = false }
                }
            }
        }
        frame.addNotify()
        try {
            caption.attach()
        } catch (problem: Throwable) {
            frame.dispose()
            if (problem !is Exception && problem !is LinkageError) throw problem
            reportTitleBarError(null, problem)
            return@invokeLater
        }
        frame.validate()
        frame.isVisible = true
        ready = true
    }
}

/** 界面跟随 Windows 深浅模式。成品底图只使用封面取色，不受这里的设置影响。 */
internal fun desktopScheme(dark: Boolean): ColorScheme = if (dark) {
    darkColorScheme(
        primary = Color(0xFF98E7C6), onPrimary = Color(0xFF16342A),
        primaryContainer = Color(0xFF193E35), surface = Color(0xFF202327),
        surfaceContainer = Color(0xFF191B20), outlineVariant = Color(0xFF383C42)
    )
} else {
    lightColorScheme(
        primary = Color(0xFF095D45), onPrimary = Color.White,
        primaryContainer = Color(0xFFDFF5EB), surface = Color.White,
        surfaceContainer = Color(0xFFF3F5F7), outlineVariant = Color(0xFFE1E5E9),
        onSurface = Color(0xFF191F24), onSurfaceVariant = Color(0xFF5C6571)
    )
}

/** 宽窗口使用原型的左右布局。窄窗口改成可滚动的单列，所有操作仍然可达。 */
@Composable
internal fun Workspace(editor: Editor, owner: AwtWindow?) {
    val lang = LocalLanguage.current
    var lastFolder by remember { mutableStateOf<Path?>(null) }
    val save: () -> Unit = {
        val chooser = JFileChooser(lastFolder?.toFile()).apply {
            dialogTitle = lang["选择 PNG 输出文件夹"]
            fileSelectionMode = JFileChooser.DIRECTORIES_ONLY
            isAcceptAllFileFilterUsed = false
        }
        if (chooser.showDialog(owner, lang["保存到这里"]) == JFileChooser.APPROVE_OPTION) {
            val chosen = chooser.selectedFile.toPath()
            lastFolder = chosen
            editor.save(chosen)
        }
    }
    Surface(Modifier.fillMaxSize()) {
        Column {
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            BoxWithConstraints(Modifier.fillMaxSize()) {
                if (maxWidth < 710.dp) {
                    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                        Tools(editor, Modifier.fillMaxWidth(), save)
                        Artboard(editor, Modifier.fillMaxWidth().height(440.dp))
                    }
                } else {
                    val toolsWidth = (maxWidth * 0.45f).coerceIn(348.dp, 460.dp)
                    Row(Modifier.fillMaxSize()) {
                        Tools(editor, Modifier.width(toolsWidth)
                            .fillMaxHeight().verticalScroll(rememberScrollState()), save)
                        VerticalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                        Artboard(editor, Modifier.weight(1f).fillMaxHeight())
                    }
                }
            }
        }
    }
}

/** 同一行的两个选项等宽显示。选中项由编辑器状态决定，不能使用的版式禁用点击。 */
@Composable
internal fun RowScope.ChoiceButton(label: String, active: Boolean, enabled: Boolean = true, onSelect: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    OutlinedButton(
        onClick = onSelect, enabled = enabled,
        modifier = Modifier.weight(1f).semantics { selected = active }, shape = RoundedCornerShape(10.dp),
        contentPadding = PaddingValues(horizontal = 6.dp, vertical = 8.dp),
        border = BorderStroke(1.dp, if (active) colors.primary else colors.outlineVariant),
        colors = ButtonDefaults.outlinedButtonColors(
            containerColor = if (active) colors.primaryContainer else colors.surface,
            contentColor = if (active) colors.primary else colors.onSurface
        )
    ) { Text(label) }
}

/** 链接、版式、范围与选色均直接反映当前状态。仅就绪时允许导出。 */
@Composable
private fun Tools(editor: Editor, modifier: Modifier, save: () -> Unit) {
    val lang = LocalLanguage.current
    val colors = MaterialTheme.colorScheme
    val playlist = editor.resource is SpotifyLink.Playlist
    val groupGap = if (playlist) 14.dp else 22.dp
    Column(modifier.padding(horizontal = 24.dp, vertical = groupGap)) {
        ResourceSummary(editor)
        Spacer(Modifier.height(groupGap))
        Heading(lang["分享链接"])
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(
            value = editor.link, onValueChange = editor::edit,
            modifier = Modifier.fillMaxWidth(), singleLine = true,
            placeholder = { Text(lang["粘贴 Spotify 歌曲、专辑或歌单链接"], fontSize = 13.sp) },
            shape = RoundedCornerShape(10.dp), textStyle = MaterialTheme.typography.bodyMedium,
            trailingIcon = {
                if (editor.link.isNotEmpty()) {
                    TextButton(onClick = { editor.edit("") }) { Text(lang["清空"], fontSize = 12.sp) }
                }
            },
            colors = OutlinedTextFieldDefaults.colors(
                unfocusedContainerColor = colors.surfaceContainer,
                unfocusedBorderColor = colors.outlineVariant
            )
        )
        if (editor.working) LinearProgressIndicator(Modifier.fillMaxWidth())
        if (editor.message.isNotBlank()) {
            Text(lang.message(editor.message), Modifier.padding(top = 8.dp), style = MaterialTheme.typography.bodySmall,
                color = colors.error)
            if (editor.canRetry) TextButton(onClick = editor::refresh) { Text(lang["重试"]) }
        }
        if (playlist) {
            Spacer(Modifier.height(groupGap))
            Heading(lang["导出版式"])
            val unavailable = editor.item?.listUnavailable == true
            Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                ChoiceButton(lang[CardLayout.LIST.label], editor.layout == CardLayout.LIST, enabled = !unavailable) {
                    editor.changeLayout(CardLayout.LIST)
                }
                ChoiceButton(lang[CardLayout.COVER.label], editor.layout == CardLayout.COVER) {
                    editor.changeLayout(CardLayout.COVER)
                }
            }
            if (unavailable) Caption(lang["未能获取歌单曲目，已切换为封面卡片。"])
        }
        Spacer(Modifier.height(groupGap))
        Heading(lang["导出范围"])
        Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            ChoiceButton(lang["带底图"], !editor.cardOnly) { editor.setRange(false) }
            ChoiceButton(lang["仅卡片"], editor.cardOnly) { editor.setRange(true) }
        }
        Spacer(Modifier.height(groupGap))
        if (editor.cardOnly) {
            Caption(lang["保留内卡和圆角，移除四周底图。"])
        } else {
            PalettePicker(editor)
        }
        Spacer(Modifier.height(groupGap))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            val enabled = editor.image != null && !editor.saving
            val button = Modifier.weight(1f).height(46.dp)
            val shape = RoundedCornerShape(10.dp)
            val padding = PaddingValues(horizontal = 8.dp)
            Button(onClick = save, enabled = enabled, modifier = button, shape = shape,
                contentPadding = padding) {
                Text(if (editor.saving && !editor.copying) lang["正在保存…"] else lang["另存为PNG"])
            }
            Button(onClick = { editor.copyImage() }, enabled = enabled, modifier = button, shape = shape,
                contentPadding = padding) {
                Text(if (editor.copying) lang["正在复制…"] else lang["导出至剪贴板"])
            }
        }
        Spacer(Modifier.height(8.dp))
        Caption(lang["请仅导出你有权使用的内容"])
        if (editor.copied) {
            Text(lang["图片已复制到剪贴板"], Modifier.padding(top = 10.dp),
                color = colors.primary, style = MaterialTheme.typography.bodySmall)
        }
        editor.output?.let { path ->
            Text(if (lang == UiLanguage.ENGLISH) "Saved ${path.fileName}" else "已保存 ${path.fileName}", Modifier.padding(top = 10.dp),
                color = colors.primary, style = MaterialTheme.typography.bodySmall)
            TextButton(onClick = { editor.open(true) }) { Text(lang["打开输出目录"]) }
        }
    }
}

/** 组件可能在编辑器换图后才退出。复制只读句柄共享像素，直到组件不再绘制这张图。 */
@Composable
private fun ImageBitmap.forDisplay(): ImageBitmap {
    val displayed = remember(this) { asSkiaBitmap().makeClone().asComposeImageBitmap() }
    DisposableEffect(displayed) {
        onDispose { displayed.asSkiaBitmap().close() }
    }
    return displayed
}

/** 三类资源共用同一个预览摘要。只在界面上省略长文字，成图由各版式自行排版。 */
@Composable
private fun ResourceSummary(editor: Editor) {
    val lang = LocalLanguage.current
    Row(verticalAlignment = Alignment.CenterVertically) {
        val cover = editor.cover
        Box(Modifier.size(60.dp).clip(RoundedCornerShape(9.dp))
            .background(MaterialTheme.colorScheme.surfaceContainer), contentAlignment = Alignment.Center) {
            if (cover != null) Image(cover.forDisplay(), lang["分享封面"], Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
            else Text("♫", fontSize = 28.sp, color = MaterialTheme.colorScheme.primary)
        }
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            val placeholder = when {
                !editor.working -> lang["还未选择分享内容"]
                lang == UiLanguage.ENGLISH -> "Loading…"
                else -> "正在获取${editor.resource?.label}…"
            }
            Text(editor.item?.title ?: placeholder,
                fontSize = 19.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(editor.item?.let { lang.subtitle(it.link, it.subtitle) } ?: lang["粘贴链接以自动识别"], fontSize = 13.sp, maxLines = 2,
                color = MaterialTheme.colorScheme.onSurfaceVariant, overflow = TextOverflow.Ellipsis)
        }
        if (editor.item != null) TextButton(onClick = { editor.open(false) }) { Text("Spotify ↗") }
    }
}

/** 左侧各组使用同一字阶。 */
@Composable
internal fun Heading(text: String) {
    Text(text, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
}

/** 统一的次级说明和尺寸标注。 */
@Composable
internal fun Caption(text: String) {
    Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

/** 框外的点阵只用于预览透明区域，保存文件时不参与任何绘制。 */
@Composable
private fun Artboard(editor: Editor, modifier: Modifier) {
    val lang = LocalLanguage.current
    val colors = MaterialTheme.colorScheme
    val image = editor.image
    Box(modifier.background(colors.surfaceContainer)) {
        Canvas(Modifier.matchParentSize()) {
            val step = 15.dp.toPx()
            for (x in 0..(size.width / step).toInt()) {
                for (y in 0..(size.height / step).toInt()) {
                    drawCircle(colors.outlineVariant, 0.9.dp.toPx(), Offset((x + 0.5f) * step, (y + 0.5f) * step))
                }
            }
        }
        Column(Modifier.fillMaxSize().padding(22.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                val type = editor.resource?.label.orEmpty()
                Caption(when {
                    lang == UiLanguage.CHINESE -> "${type}分享卡"
                    type.isEmpty() -> "Preview"
                    else -> "${lang[type]} card"
                })
                val w = editor.layout.width(editor.cardOnly)
                val h = editor.layout.height(editor.cardOnly)
                Caption("PNG · $w × $h")
            }
            Box(Modifier.weight(1f).fillMaxWidth().padding(vertical = 18.dp), contentAlignment = Alignment.Center) {
                if (image != null) Image(image.forDisplay(), lang["预览"], Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
                else if (editor.working) CircularProgressIndicator()
                else Caption(if (editor.link.isBlank()) lang["粘贴分享链接后在这里预览"] else lang["等待有效的分享信息"])
            }
            Caption(when {
                editor.cardOnly -> lang["仅卡片 · 透明圆角"]
                editor.layout == CardLayout.LIST -> lang["带底图 · 1:1"]
                else -> lang["带底图 · 9:16"]
            })
        }
    }
}
