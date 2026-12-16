# Android 早期界面草稿

仅供回顾原型，未参与编译。可运行版本见 [ShareEditor.kt](../../android/src/main/kotlin/app/share2image/android/ShareEditor.kt)。

```kotlin
@file:OptIn(
    androidx.compose.material3.ExperimentalMaterial3Api::class,
    androidx.compose.foundation.layout.ExperimentalLayoutApi::class
)

package app.share2image.android.ui

import android.os.Build
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.Image
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp

enum class Appearance(val label: String) { SYSTEM("跟随系统"), LIGHT("浅色"), DARK("深色") }
enum class Frame(val label: String, val pixels: String) {
    FULL("带底图", "1080 × 1920"), CARD("仅卡片", "954 × 1296")
}
enum class Destination { GALLERY, SHARE }
private enum class Panel { COLORS, EXPORT }

/** 由宿主从本地矢量资源提供。 */
data class EditorIcons(
    val create: ImageVector, val settings: ImageVector, val clear: ImageVector,
    val light: ImageVector, val dark: ImageVector, val export: ImageVector,
    val link: ImageVector, val brand: ImageVector
)

/** artworkKey 唯一标识本次曲目和素材版本。换歌或链接无效时立即清空旧素材。 */
data class EditorState(
    val link: String = "",
    val artworkKey: String? = null,
    val description: String = "歌曲分享图",
    val appearance: Appearance = Appearance.SYSTEM,
    val frame: Frame = Frame.FULL,
    val palette: List<Color> = emptyList(), // 已排序的封面取色结果，最多六色，首项为自动推荐
    val appliedIndex: Int = 0,
    val busy: Boolean = false,
    val message: String? = null,
    val exportAllowed: Boolean = false
)

data class RenderRequest(val artworkKey: String, val frame: Frame, private val tint: Color?) {
    /** 宿主用同一个局部主题绘制预览与原图。仅卡片时 background 为空，跳过底图绘制。 */
    @Composable
    fun Artwork(content: @Composable (background: Color?) -> Unit) {
        if (tint == null) {
            content(null)
        } else {
            CoverTheme(tint) { content(MaterialTheme.colorScheme.primaryContainer) }
        }
    }
}

interface EditorActions {
    /** 输入框变化时交给宿主校验地址，并请求对应的歌曲。 */
    fun changeLink(text: String)
    /** 记录当前界面要使用的主题。 */
    fun changeAppearance(value: Appearance)
    /** 选择带底图或只保留内卡，并重新展示预览。 */
    fun changeFrame(value: Frame)
    /** 保存本次确认的候选色序号。 */
    fun applyColor(index: Int)
    /** 将完整的绘制参数和用户选择的目标交给保存或分享逻辑。 */
    fun export(request: RenderRequest, destination: Destination)
}

/** 在 Activity.onCreate 的 super 调用后使用。content 读取宿主状态并调用 ShareEditor。 */
fun ComponentActivity.installShareEditor(content: @Composable () -> Unit) {
    enableEdgeToEdge()
    setContent(content = content)
}

/**
 * previewFor 由宿主按完整请求异步提供等比预览。加载时返回 null，禁止复用上一请求的图片。
 * 渲染器在 request.Artwork 内绘制，预览与导出共用同一结果。
 * 宿主保留当前曲目的已确认选色，处理链接、取色、权限复核、原尺寸 PNG 保存与分享。
 */
@Composable
fun ShareEditor(
    state: EditorState,
    icons: EditorIcons,
    actions: EditorActions,
    previewFor: @Composable (RenderRequest) -> ImageBitmap?
) {
    val context = LocalContext.current
    val dark = when (state.appearance) {
        Appearance.SYSTEM -> isSystemInDarkTheme()
        Appearance.LIGHT -> false
        Appearance.DARK -> true
    }
    val scheme = when {
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.S ->
            if (dark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        dark -> darkColorScheme()
        else -> lightColorScheme()
    }
    MaterialTheme(colorScheme = scheme) {
        EditorScreen(state, icons, actions, dark, previewFor)
    }
}

/** 把输入、预览和弹窗放入同一页面，切换设置页时保留制作状态。 */
@Composable
private fun EditorScreen(
    state: EditorState, icons: EditorIcons, actions: EditorActions, dark: Boolean,
    previewFor: @Composable (RenderRequest) -> ImageBitmap?
) {
    var settings by rememberSaveable { mutableStateOf(false) }
    var panel by remember(state.artworkKey, state.frame, state.palette) { mutableStateOf<Panel?>(null) }
    var trial by remember(state.artworkKey, state.palette) { mutableStateOf(0) }
    val index = if (panel == Panel.COLORS) trial else state.appliedIndex
    val tint = if (state.frame == Frame.FULL) state.palette.getOrNull(index) else null
    val request = state.artworkKey?.let {
        if (state.frame == Frame.CARD || tint != null) RenderRequest(it, state.frame, tint) else null
    }
    val image = if (request != null) key(request) { previewFor(request) } else null
    val ready = image != null && state.exportAllowed && !state.busy
    val scroll = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    val focus = LocalFocusManager.current

    Scaffold(
        modifier = Modifier.nestedScroll(scroll.nestedScrollConnection),
        topBar = {
            CenterAlignedTopAppBar(
                title = { Text(if (settings) "设置" else "Share2Image", style = MaterialTheme.typography.titleLarge) },
                navigationIcon = {
                    Icon(icons.brand, null, Modifier.padding(start = 12.dp), tint = MaterialTheme.colorScheme.primary)
                },
                scrollBehavior = scroll,
                actions = {
                    val next = if (dark) Appearance.LIGHT else Appearance.DARK
                    IconButton(onClick = { actions.changeAppearance(next) }) {
                        Icon(if (dark) icons.light else icons.dark, "切换到${next.label}主题")
                    }
                }
            )
        },
        bottomBar = {
            NavigationBar {
                NavigationBarItem(
                    selected = !settings, onClick = { settings = false },
                    icon = { Icon(icons.create, null) },
                    label = { Text("制作", style = MaterialTheme.typography.labelMedium) }
                )
                NavigationBarItem(
                    selected = settings, onClick = { focus.clearFocus(); settings = true },
                    icon = { Icon(icons.settings, null) },
                    label = { Text("设置", style = MaterialTheme.typography.labelMedium) }
                )
            }
        }
    ) { innerPadding ->
        val content = Modifier.fillMaxSize().padding(innerPadding)
            .consumeWindowInsets(innerPadding).imePadding()
        if (settings) {
            ThemeSettings(content, state.appearance, actions::changeAppearance)
        } else {
            Column(
                content.verticalScroll(rememberScrollState()).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                OutlinedTextField(
                    value = state.link, onValueChange = actions::changeLink,
                    modifier = Modifier.fillMaxWidth(), singleLine = true,
                    textStyle = MaterialTheme.typography.bodyLarge,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                    label = { Text("歌曲链接", style = MaterialTheme.typography.bodyMedium) },
                    leadingIcon = { Icon(icons.link, null) },
                    trailingIcon = {
                        if (state.link.isNotEmpty()) {
                            IconButton(onClick = { actions.changeLink("") }) {
                                Icon(icons.clear, "清空歌曲链接")
                            }
                        }
                    }
                )
                ElevatedCard(Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.extraLarge) {
                    Column(
                        Modifier.fillMaxWidth().padding(16.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        if (image != null) {
                            Image(image, state.description, Modifier.fillMaxWidth().height(288.dp),
                                contentScale = ContentScale.Fit)
                        } else if (!state.busy && state.message == null) {
                            Text("粘贴歌曲链接以预览", style = MaterialTheme.typography.bodyMedium)
                        }
                        if (state.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                        state.message?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
                        if (image != null) {
                            Text("PNG · ${state.frame.pixels}", style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
                SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                    Frame.entries.forEachIndexed { i, frame ->
                        SegmentedButton(
                            selected = state.frame == frame,
                            onClick = { focus.clearFocus(); actions.changeFrame(frame) },
                            shape = SegmentedButtonDefaults.itemShape(i, Frame.entries.size),
                            label = { Text(frame.label, style = MaterialTheme.typography.labelLarge) }
                        )
                    }
                }
                // 保持两项操作可见，窄屏或大字号下自动换行。
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (state.frame == Frame.FULL) {
                        FilledTonalButton(
                            enabled = tint != null && !state.busy,
                            onClick = {
                                focus.clearFocus()
                                trial = state.appliedIndex
                                panel = Panel.COLORS
                            }
                        ) {
                            if (tint != null) {
                                Swatch(tint)
                                Spacer(Modifier.width(8.dp))
                            }
                            Text(if (index == 0) "自动取色" else "自选底色",
                                style = MaterialTheme.typography.labelLarge)
                        }
                    } else {
                        Text("无底图 · 保留圆角", style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    if (ready) {
                        ExtendedFloatingActionButton(
                            onClick = { focus.clearFocus(); panel = Panel.EXPORT },
                            icon = { Icon(icons.export, null) },
                            text = { Text("导出 PNG", style = MaterialTheme.typography.labelLarge) }
                        )
                    } else {
                        FilledTonalButton(onClick = {}, enabled = false) {
                            Text("导出 PNG", style = MaterialTheme.typography.labelLarge)
                        }
                    }
                }
            }
        }
    }

    // 草稿只影响预览。返回、下滑、点击遮罩或取消时关闭面板即可还原已确认色。
    if (panel == Panel.COLORS) {
        ColorSheet(
            palette = state.palette, trial = trial, onTrial = { trial = it },
            onCancel = { panel = null },
            onApply = {
                actions.applyColor(trial)
                panel = null
            }
        )
    } else if (panel == Panel.EXPORT && request != null && ready) {
        ModalBottomSheet(onDismissRequest = { panel = null }) {
            Column(Modifier.verticalScroll(rememberScrollState()).padding(24.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("导出 PNG", style = MaterialTheme.typography.titleLarge)
                Text("${state.frame.label} · ${state.frame.pixels}",
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Destination.entries.forEach { destination ->
                    FilledTonalButton(
                        modifier = Modifier.fillMaxWidth(),
                        onClick = { panel = null; actions.export(request, destination) }
                    ) {
                        Text(if (destination == Destination.GALLERY) "保存到相册" else "分享图片",
                            style = MaterialTheme.typography.labelLarge)
                    }
                }
                TextButton(onClick = { panel = null }) {
                    Text("取消", style = MaterialTheme.typography.labelLarge)
                }
            }
        }
    }
}

/** 第一种颜色表示自动推荐，其余颜色显示便于阅读的编号。 */
private fun colorLabel(index: Int) = if (index == 0) "自动" else "颜色 ${index + 1}"

/** 展示试选色，用户确认后再保存到编辑状态。 */
@Composable
private fun ColorSheet(
    palette: List<Color>, trial: Int, onTrial: (Int) -> Unit,
    onCancel: () -> Unit, onApply: () -> Unit
) {
    ModalBottomSheet(onDismissRequest = onCancel) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(24.dp)) {
            Text("底图颜色", style = MaterialTheme.typography.titleLarge)
            Column(Modifier.selectableGroup()) {
                palette.take(6).withIndex().chunked(3).forEach { row ->
                    Row(Modifier.fillMaxWidth()) {
                        row.forEach { (i, color) ->
                            Column(
                                Modifier.weight(1f).selectable(
                                    selected = trial == i, role = Role.RadioButton,
                                    onClick = { onTrial(i) }
                                ).padding(vertical = 8.dp),
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                Swatch(color)
                                Text(colorLabel(i), style = MaterialTheme.typography.labelMedium)
                                RadioButton(selected = trial == i, onClick = null)
                            }
                        }
                    }
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                TextButton(onClick = onCancel) {
                    Text("取消", style = MaterialTheme.typography.labelLarge)
                }
                Button(onClick = onApply) {
                    Text("确定", style = MaterialTheme.typography.labelLarge)
                }
            }
        }
    }
}

/** 只在当前内容区域使用封面颜色，其他页面仍跟随设备主题。 */
@Composable
private fun CoverTheme(tint: Color, content: @Composable () -> Unit) {
    val colors = MaterialTheme.colorScheme.copy(primaryContainer = tint)
    MaterialTheme(colorScheme = colors, content = content)
}

/** 将一个候选色绘制成可比较的小色块。 */
@Composable
private fun Swatch(color: Color) {
    // 色块只显示封面像素，标签和选中指示保留外层动态主题。
    CoverTheme(color) {
        Surface(modifier = Modifier.size(28.dp), shape = MaterialTheme.shapes.large,
            color = MaterialTheme.colorScheme.primaryContainer) {}
    }
}

/** 显示主题选项和储存位置，用户的选择交给宿主处理。 */
@Composable
private fun ThemeSettings(modifier: Modifier, current: Appearance, select: (Appearance) -> Unit) {
    Column(modifier.verticalScroll(rememberScrollState()).padding(16.dp).selectableGroup()) {
        Text("外观", style = MaterialTheme.typography.titleMedium)
        Appearance.entries.forEach { choice ->
            Row(
                modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp)
                    .selectable(current == choice, role = Role.RadioButton, onClick = { select(choice) }),
                verticalAlignment = Alignment.CenterVertically
            ) {
                RadioButton(selected = current == choice, onClick = null)
                Spacer(Modifier.width(12.dp))
                Text(choice.label, style = MaterialTheme.typography.bodyLarge)
            }
        }
        Spacer(Modifier.height(24.dp))
        Text("导出", style = MaterialTheme.typography.titleMedium)
        ElevatedCard(Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.large) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("图片格式", style = MaterialTheme.typography.bodyLarge)
                Text("PNG", style = MaterialTheme.typography.bodyMedium)
                Text("保存位置", style = MaterialTheme.typography.bodyLarge)
                Text(if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) "Pictures/Share2Image" else "保存时选择",
                    style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
}
```
