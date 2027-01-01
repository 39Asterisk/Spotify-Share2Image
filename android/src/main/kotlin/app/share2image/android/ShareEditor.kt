@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package app.share2image.android

import app.share2image.core.TextKey
import android.graphics.Bitmap
import android.os.Build
import androidx.activity.compose.BackHandler
import app.share2image.core.UiLanguage
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException

internal val LocalLanguage = staticCompositionLocalOf { UiLanguage.CHINESE }

/** 页面只允许打开一个底部弹窗。关闭时 panel 为 null。 */
private enum class Panel { COLORS, EXPORT }

/** 位图和它的绘制参数要一起传递，否则快速更换链接或版式时可能误用上一张图片。 */
internal data class Preview(
    val request: RenderRequest? = null,
    val bitmap: Bitmap? = null,
    val drawing: Boolean = false,
    val error: String? = null
)

/** 根据用户设置决定应用界面使用哪一套 Material 3 配色。Android 12 起默认启用系统动态色。 */
@Composable
private fun editorColors(dark: Boolean): ColorScheme {
    val context = LocalContext.current
    return when {
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.S ->
            if (dark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        dark -> darkColorScheme()
        else -> lightColorScheme()
    }
}

/** 入口只负责主题。作品使用独立的深色局部主题，切换手机明暗模式时，成图保持不变。 */
@Composable
internal fun ShareEditor(editor: EditorModel, onOpenItem: (DecodedItem) -> Unit, onDarkChanged: (Boolean) -> Unit) {
    val state = editor.state
    val dark = when (state.appearance) {
        Appearance.SYSTEM -> isSystemInDarkTheme()
        Appearance.LIGHT -> false
        Appearance.DARK -> true
    }
    val uiColors = editorColors(dark)
    // 主题变化时才通知系统更新图标，输入链接或预览取色不需要反复操作窗口。
    LaunchedEffect(dark) { onDarkChanged(dark) }
    MaterialTheme(colorScheme = darkColorScheme()) {
        val art = artworkStyle()
        MaterialTheme(colorScheme = uiColors) {
            CompositionLocalProvider(LocalLanguage provides editor.language) {
                EditorScreen(editor, state, dark, art, onOpenItem)
            }
        }
    }
}

/** 使用主题字阶换算到 3 倍输出画布，文字在界面上仍遵循设备的无障碍字号配置。 */
@Composable
private fun artworkStyle(): CardStyle {
    val colors = MaterialTheme.colorScheme
    val type = MaterialTheme.typography
    return remember(colors, type) {
        // 依次尝试这些成对的标题和艺人字阶。只读取主题字号，不在代码中另写文字大小。
        val steps = listOf(
            type.headlineSmall to type.titleLarge,
            type.titleLarge to type.titleMedium,
            type.titleMedium to type.bodyMedium,
            type.bodyMedium to type.bodySmall,
            type.bodySmall to type.bodySmall
        ).map { (title, artist) -> title.fontSize.value * 3f to artist.fontSize.value * 3f }
        CardStyle(
            surface = colors.surface.toArgb(),
            title = colors.onSurface.toArgb(),
            artist = colors.onSurfaceVariant.toArgb(),
            typeSteps = steps
        )
    }
}

/** 将已选取的封面像素映射到局部主题，避免覆盖编辑器的全局莫奈色。 */
@Composable
internal fun coverColors(tint: Int): ColorScheme =
    MaterialTheme.colorScheme.copy(primaryContainer = Color(tint))

/** 这里只切换预览数据，让外部输入框保持在原来的位置，防止加载完成时丢失键盘焦点。 */
@Composable
private fun editorPreview(
    editor: EditorModel,
    state: EditorState,
    style: CardStyle,
    index: Int
): Preview {
    val item = state.item ?: return Preview()
    // 有底图时从色块使用的同一套局部主题读取底色，仅卡片时无需等待取色。
    val background = if (state.frame == Frame.FULL) {
        val tint = state.palette.getOrNull(index) ?: return Preview()
        coverColors(tint).primaryContainer.toArgb()
    } else null
    return previewFor(editor, RenderRequest(item, state.layout, state.frame, background, style, editor.language))
}

/** 每组绘制参数拥有自己的异步结果。参数一变旧任务自动取消，旧预览不会短暂变成可导出状态。 */
@Composable
private fun previewFor(editor: EditorModel, request: RenderRequest): Preview = key(request) {
    val preview by produceState(initialValue = Preview(request = request, drawing = true), request) {
        value = try {
            Preview(request = request, bitmap = editor.render(request))
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: IllegalArgumentException) {
            Preview(error = failure.message ?: TextKey.SHARE_INVALID.id)
        } catch (_: Exception) {
            Preview(error = TextKey.PREVIEW_ERROR.id)
        } catch (_: OutOfMemoryError) {
            Preview(error = TextKey.PREVIEW_MEMORY.id)
        }
    }
    preview
}

/** 制作与设置共用顶栏和底部导航。弹窗里的试色只改临时变量，确定后才写入模型。 */
@Composable
private fun EditorScreen(
    editor: EditorModel,
    state: EditorState,
    dark: Boolean,
    art: CardStyle,
    onOpenItem: (DecodedItem) -> Unit
) {
    val lang = LocalLanguage.current
    var settings by rememberSaveable(state.fromShare) { mutableStateOf(false) }
    var panel by remember(state.generation, state.fromShare, state.frame, state.layout) { mutableStateOf<Panel?>(null) }
    var trial by remember(state.generation) { mutableIntStateOf(0) }
    val index = if (panel == Panel.COLORS) trial else state.appliedIndex
    val scroll = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    val focus = LocalFocusManager.current
    val editScroll = androidx.compose.foundation.rememberScrollState()
    BackHandler(enabled = settings) { settings = false }
    LaunchedEffect(state.fromShare) {
        // 从 Spotify 返回应用后显示页面顶部的新链接和预览。
        if (state.fromShare > 0) {
            editScroll.scrollTo(0)
            scroll.state.heightOffset = 0f
        }
    }
    Scaffold(
        modifier = Modifier.nestedScroll(scroll.nestedScrollConnection),
        topBar = {
            CenterAlignedTopAppBar(
                title = {
                    Text(if (settings) lang[TextKey.SETTINGS] else "Share2Image",
                        style = MaterialTheme.typography.titleLarge, maxLines = 1)
                },
                navigationIcon = {
                    Icon(painterResource(R.drawable.ic_brand), null, Modifier.padding(start = 12.dp),
                        tint = MaterialTheme.colorScheme.primary)
                },
                scrollBehavior = scroll,
                actions = {
                    IconButton(onClick = { editor.changeAppearance(if (dark) Appearance.LIGHT else Appearance.DARK) }) {
                        Icon(painterResource(if (dark) R.drawable.ic_light else R.drawable.ic_dark),
                            if (dark) lang[TextKey.SWITCH_LIGHT] else lang[TextKey.SWITCH_DARK])
                    }
                }
            )
        },
        bottomBar = {
            NavigationBar {
                NavigationBarItem(
                    selected = !settings,
                    onClick = { settings = false },
                    icon = { Icon(painterResource(R.drawable.ic_create), null) },
                    label = { Text(lang[TextKey.CREATE], style = MaterialTheme.typography.labelMedium) }
                )
                NavigationBarItem(
                    selected = settings,
                    onClick = { focus.clearFocus(); settings = true },
                    icon = { Icon(painterResource(R.drawable.ic_settings), null) },
                    label = { Text(lang[TextKey.SETTINGS], style = MaterialTheme.typography.labelMedium) }
                )
            }
        }
    ) { innerPadding ->
        // 系统栏所占空间只扣一次，键盘弹起时再让剩余区域可以滚动。
        val area = Modifier.fillMaxSize().padding(innerPadding)
            .consumeWindowInsets(innerPadding).imePadding()
        // 失败后即使绘图参数没变，点击重试也要丢弃旧错误并重新启动预览协程。
        val preview = key(state.renderAttempt) { editorPreview(editor, state, art, index) }
        val ready = preview.bitmap != null && !state.exporting
        if (settings) {
            SettingsPage(area, state.appearance, editor::changeAppearance, editor.proxyAddress, editor::changeProxy,
                editor::changeLanguage, editor.autoPaste, editor::changeAutoPaste)
        } else {
            MakePage(
                area, editScroll, state, preview, ready, editor, onOpenItem,
                onColors = {
                    focus.clearFocus()
                    trial = state.appliedIndex
                    panel = Panel.COLORS
                },
                onExport = {
                    focus.clearFocus()
                    panel = Panel.EXPORT
                }
            )
        }
        if (panel == Panel.EXPORT && ready && preview.request != null) {
            ExportSheet(
                request = preview.request,
                onCancel = { panel = null },
                onPick = { destination ->
                    panel = null
                    editor.export(preview.request, preview.bitmap, destination)
                }
            )
        }
    }

    // 把选色框放在绘图区外，连续预览候选色时不会重建或关闭弹窗本身。
    if (panel == Panel.COLORS && state.palette.isNotEmpty()) {
        ColorSheet(
            palette = state.palette, trial = trial,
            onTrial = { trial = it },
            onCancel = { panel = null },
            onApply = {
                editor.applyColor(state.generation, trial)
                panel = null
            }
        )
    }
}
