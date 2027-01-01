package app.share2image.windows

import app.share2image.core.TextKey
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
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asComposeImageBitmap
import androidx.compose.ui.graphics.asSkiaBitmap
import androidx.compose.ui.awt.ComposeWindow
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.share2image.core.CardLayout
import app.share2image.core.Spotify
import app.share2image.core.SpotifyLink
import java.awt.Dimension
import java.awt.Toolkit
import java.awt.datatransfer.DataFlavor
import java.awt.Window as AwtWindow
import java.nio.file.Path
import javax.imageio.ImageIO
import javax.swing.JFileChooser
import javax.swing.SwingUtilities
import javax.swing.WindowConstants
import javax.swing.UIManager

internal val LocalLanguage = staticCompositionLocalOf { UiLanguage.CHINESE }

/** Windows 图形入口。文件夹选择器沿用系统样式，编辑区和预览区由 Compose Desktop 绘制。 */
@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
fun main() {
    val initial = runCatching { CliSettings().read() }.getOrNull()
    val initialLanguage = initial?.language ?: UiLanguage.CHINESE
    SwingUtilities.invokeLater {
        runCatching { UIManager.setLookAndFeel(UIManager.getSystemLookAndFeelClassName()) }
        val frame = ComposeWindow()
        frame.title = "Share2Image"
        frame.iconImage = ImageIO.read(Editor::class.java.getResource("/share2image.png"))
        frame.defaultCloseOperation = WindowConstants.DISPOSE_ON_CLOSE
        frame.minimumSize = Dimension(390, 480)
        frame.setSize(930, 706)
        frame.setLocationRelativeTo(null)

        var settings by mutableStateOf<DesktopSettings?>(null)
        var ready by mutableStateOf(false)
        val caption = WindowTitleBar(frame, initialLanguage) {
            if (settings == null) settings = DesktopSettings()
        }
        val back: () -> Unit = { if (settings?.saving != true) settings = null }
        frame.jMenuBar = caption
        frame.setContent(onPreviewKeyEvent = { event ->
            if (settings != null && event.key == Key.Escape && event.type == KeyEventType.KeyDown) {
                back()
                true
            } else false
        }) {
            val dark = isSystemInDarkTheme()
            var language by remember { mutableStateOf(initialLanguage) }
            val page = settings
            SideEffect {
                caption.showSettingsButton(page == null)
                caption.useDarkTheme(dark)
                caption.updateLanguage(language)
            }
            val scope = rememberCoroutineScope()
            val workspace = remember { WorkspaceState() }
            val editor = remember { Editor(scope).apply { changeLanguage(initialLanguage) } }
            if (ready) LaunchedEffect(editor) {
                val example = takeFirstDesktopLink()
                val url = if (initial?.autoPaste == true) Spotify.clipboardUrl(clipboardText()) else null
                if (editor.link.isEmpty()) (url ?: example)?.let(editor::edit)
            }
            MaterialTheme(colorScheme = desktopScheme(dark)) {
                CompositionLocalProvider(LocalLanguage provides language) {
                    if (page == null) {
                        Workspace(editor, frame, workspace)
                    } else {
                        SettingsPage(page, onLanguageSaved = {
                            language = it
                            editor.changeLanguage(it)
                        }, back = back)
                    }
                }
            }
        }
        frame.addNotify()
        try {
            caption.attach()
        } catch (problem: Throwable) {
            frame.dispose()
            if (problem !is Exception && problem !is LinkageError) throw problem
            reportTitleBarError(null, problem, initialLanguage)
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

/** 在设置页往返时保留滚动位置和上一次使用的导出目录。 */
internal class WorkspaceState {
    val scroll = ScrollState(0)
    var lastFolder: Path? = null
}

/** 宽窗口使用原型的左右布局。窄窗口改成可滚动的单列，所有操作仍然可达。 */
@Composable
internal fun Workspace(editor: Editor, owner: AwtWindow?, state: WorkspaceState = remember { WorkspaceState() }) {
    val lang = LocalLanguage.current
    val save: () -> Unit = {
        val chooser = JFileChooser(state.lastFolder?.toFile()).apply {
            locale = java.util.Locale.forLanguageTag(lang.tag)
            updateUI()
            dialogTitle = lang[TextKey.CHOOSE_FOLDER]
            fileSelectionMode = JFileChooser.DIRECTORIES_ONLY
            isAcceptAllFileFilterUsed = false
        }
        if (chooser.showDialog(owner, lang[TextKey.SAVE_HERE]) == JFileChooser.APPROVE_OPTION) {
            val chosen = chooser.selectedFile.toPath()
            state.lastFolder = chosen
            editor.save(chosen)
        }
    }
    Surface(Modifier.fillMaxSize()) {
        Column {
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            BoxWithConstraints(Modifier.fillMaxSize()) {
                if (maxWidth < 710.dp) {
                    Column(Modifier.fillMaxSize().verticalScroll(state.scroll)) {
                        Tools(editor, Modifier.fillMaxWidth(), save)
                        Artboard(editor, Modifier.fillMaxWidth().height(440.dp))
                    }
                } else {
                    val toolsWidth = (maxWidth * 0.45f).coerceIn(348.dp, 460.dp)
                    Row(Modifier.fillMaxSize()) {
                        Tools(editor, Modifier.width(toolsWidth)
                            .fillMaxHeight().verticalScroll(state.scroll), save)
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
        Heading(lang[TextKey.SHARE_LINK])
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(
            value = editor.link, onValueChange = editor::edit,
            modifier = Modifier.fillMaxWidth(), singleLine = true,
            placeholder = { Text(lang[TextKey.LINK_HINT_DESKTOP], fontSize = 13.sp) },
            shape = RoundedCornerShape(10.dp), textStyle = MaterialTheme.typography.bodyMedium,
            trailingIcon = {
                LinkAction(editor.link.isEmpty(), editor::edit)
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
            if (editor.canRetry) TextButton(onClick = editor::refresh) { Text(lang[TextKey.RETRY]) }
        }
        if (playlist) {
            Spacer(Modifier.height(groupGap))
            Heading(lang[TextKey.LAYOUT])
            val unavailable = editor.item?.listUnavailable == true
            Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                ChoiceButton(lang[CardLayout.LIST.label], editor.layout == CardLayout.LIST, enabled = !unavailable) {
                    editor.changeLayout(CardLayout.LIST)
                }
                ChoiceButton(lang[CardLayout.COVER.label], editor.layout == CardLayout.COVER) {
                    editor.changeLayout(CardLayout.COVER)
                }
            }
            if (unavailable) Caption(lang[TextKey.FALLBACK_DESKTOP])
        }
        Spacer(Modifier.height(groupGap))
        Heading(lang[TextKey.EXPORT_AREA])
        Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            ChoiceButton(lang[TextKey.WITH_BACKGROUND], !editor.cardOnly) { editor.setRange(false) }
            ChoiceButton(lang[TextKey.CARD_ONLY], editor.cardOnly) { editor.setRange(true) }
        }
        Spacer(Modifier.height(groupGap))
        if (editor.cardOnly) {
            Caption(lang[TextKey.CARD_HINT])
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
                Text(if (editor.saving && !editor.copying) lang[TextKey.SAVING] else lang[TextKey.SAVE_PNG])
            }
            Button(onClick = { editor.copyImage() }, enabled = enabled, modifier = button, shape = shape,
                contentPadding = padding) {
                Text(if (editor.copying) lang[TextKey.COPYING] else lang[TextKey.COPY_IMAGE])
            }
        }
        Spacer(Modifier.height(8.dp))
        Caption(lang[TextKey.COPYRIGHT_HINT])
        if (editor.copied) {
            Text(lang[TextKey.COPIED], Modifier.padding(top = 10.dp),
                color = colors.primary, style = MaterialTheme.typography.bodySmall)
        }
        editor.output?.let { path ->
            Text(lang.format(TextKey.SAVED, path.fileName.toString()), Modifier.padding(top = 10.dp),
                color = colors.primary, style = MaterialTheme.typography.bodySmall)
            TextButton(onClick = { editor.open(true) }) { Text(lang[TextKey.OPEN_FOLDER]) }
        }
    }
}

/** 只读取剪贴板中的文本，剪贴板被占用时保持输入不变。 */
private fun clipboardText(): String? = runCatching {
    Toolkit.getDefaultToolkit().systemClipboard.getData(DataFlavor.stringFlavor) as? String
}.getOrNull()

/** 根据输入框内容在粘贴和清空操作间切换。 */
@Composable
private fun LinkAction(paste: Boolean, edit: (String) -> Unit) {
    val label = LocalLanguage.current[if (paste) TextKey.LINK_PASTE else TextKey.LINK_CLEAR]
    val path = remember(paste) {
        val data = if (paste) "M8,5 H4 V21 H20 V5 H16 M8,3 H16 V7 H8 Z M8,12 H16 M8,16 H13"
                   else "M6,6 L18,18 M18,6 L6,18"
        PathParser().parsePathString(data).toPath()
    }
    IconButton(onClick = {
        if (paste) {
            clipboardText()?.trim()?.takeIf { it.isNotEmpty() }?.let(edit)
        } else {
            edit("")
        }
    }, modifier = Modifier.semantics { contentDescription = label }) {
        val color = LocalContentColor.current
        Canvas(Modifier.size(24.dp)) {
            scale(size.width / 24f, pivot = Offset.Zero) {
                drawPath(path, color, style = Stroke(1.9f, cap = StrokeCap.Round, join = StrokeJoin.Round))
            }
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
            if (cover != null) Image(cover.forDisplay(), lang[TextKey.COVER_ART], Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
            else Text("♫", fontSize = 28.sp, color = MaterialTheme.colorScheme.primary)
        }
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            val placeholder = when {
                !editor.working -> lang[TextKey.NOTHING_SELECTED]
                else -> lang.format(TextKey.FETCHING, editor.resource?.let { lang[it.label] }.orEmpty())
            }
            Text(editor.item?.title ?: placeholder,
                fontSize = 19.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(editor.item?.let { lang.subtitle(it.link, it.subtitle) } ?: lang[TextKey.PASTE_HINT], fontSize = 13.sp, maxLines = 2,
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
                Caption(editor.resource?.let { lang.format(TextKey.CARD_TITLE, lang[it.label]) } ?: lang[TextKey.PREVIEW])
                val w = editor.layout.width(editor.cardOnly)
                val h = editor.layout.height(editor.cardOnly)
                Caption("PNG · $w × $h")
            }
            Box(Modifier.weight(1f).fillMaxWidth().padding(vertical = 18.dp), contentAlignment = Alignment.Center) {
                if (image != null) Image(image.forDisplay(), lang[TextKey.PREVIEW], Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
                else if (editor.working) CircularProgressIndicator()
                else Caption(if (editor.link.isBlank()) lang[TextKey.PREVIEW_HINT] else lang[TextKey.WAITING])
            }
            Caption(when {
                editor.cardOnly -> lang[TextKey.TRANSPARENT_CARD]
                editor.layout == CardLayout.LIST -> lang[TextKey.SQUARE_BACKGROUND]
                else -> lang[TextKey.PORTRAIT_BACKGROUND]
            })
        }
    }
}
