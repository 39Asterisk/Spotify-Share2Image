package app.share2image.windows

import app.share2image.core.UiLanguage
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.share2image.core.HttpProxy
import app.share2image.core.ProjectInfo
import app.share2image.core.ProjectLink
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.awt.Desktop
import java.net.URI

/** 使用当前分享封面的候选色。圆环和对勾同时标出选中项，色值也以文字显示。 */
@Composable
internal fun PalettePicker(editor: Editor) {
    val lang = LocalLanguage.current
    val chosen = editor.palette.getOrNull(editor.selected)
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Heading(lang["封面取色"])
        if (chosen != null) {
            val label = if (editor.selected == 0) lang["自动 · "] else ""
            Text(label + hex(chosen), color = MaterialTheme.colorScheme.primary, fontSize = 13.sp)
        }
    }
    if (chosen == null) {
        Spacer(Modifier.height(8.dp))
        Caption(lang["获取封面后自动推荐底色"])
        return
    }
    Row(Modifier.fillMaxWidth().padding(vertical = 8.dp).selectableGroup(),
        horizontalArrangement = Arrangement.SpaceBetween) {
        editor.palette.forEachIndexed { index, value ->
            val active = editor.selected == index
            val fill = Color(value)
            val ring = if (active) MaterialTheme.colorScheme.primary else Color.Transparent
            Box(
                Modifier.size(44.dp).clip(CircleShape)
                    .selectable(active, role = Role.RadioButton, onClick = { editor.choose(index) })
                    .semantics { contentDescription = if (index == 0) "${lang["自动推荐"]} ${hex(value)}" else hex(value) }
                    .border(2.dp, ring, CircleShape).padding(5.dp)
                    .background(fill, CircleShape)
                    .border(1.dp, MaterialTheme.colorScheme.outlineVariant, CircleShape),
                contentAlignment = Alignment.Center
            ) {
                if (active) Text("✓", color = if (fill.luminance() > 0.18f) Color.Black else Color.White)
            }
        }
    }
    Row(Modifier.fillMaxWidth().heightIn(min = 38.dp), verticalAlignment = Alignment.CenterVertically) {
        Caption(lang["首个色块为自动推荐色"])
        Spacer(Modifier.weight(1f))
        if (editor.selected != 0) TextButton(onClick = { editor.choose(0) }) { Text(lang["恢复自动"]) }
    }
}

/** 显示底色时省略不透明的 alpha 通道，保留六位 RGB。 */
private fun hex(argb: Int) = "#%06X".format(argb and 0xFFFFFF)

/** 链接整行可点，长仓库名在窄窗口中自动换行。点击前不访问网络。 */
@Composable
internal fun ProjectDetails(open: (ProjectLink) -> Unit) {
    val lang = LocalLanguage.current
    val colors = MaterialTheme.colorScheme
    Column(Modifier.fillMaxWidth()) {
        Text(lang["关于 Share2Image"], style = MaterialTheme.typography.titleSmall, color = colors.onSurface)
        Spacer(Modifier.height(6.dp))
        ProjectInfo.links.forEach { link ->
            Row(
                Modifier.fillMaxWidth().heightIn(min = 40.dp).clip(MaterialTheme.shapes.small)
                    .clickable(role = Role.Button, onClickLabel = if (lang == UiLanguage.ENGLISH) "Open ${lang[link.label]} link" else "打开${link.label}链接") { open(link) }
                    .padding(vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(lang[link.label], style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
                Text(link.value, Modifier.weight(1f), textAlign = TextAlign.End,
                    style = MaterialTheme.typography.bodyMedium, color = colors.primary)
                Text("↗", color = colors.primary)
            }
        }
    }
}

/** 设置中的勾选是草稿，只有确认保存后才生效。取消和关闭弹窗都不会修改文件。 */
@Composable
internal fun SettingsDialog(onLanguageSaved: (UiLanguage) -> Unit, close: () -> Unit) {
    val initial = LocalLanguage.current
    var draft by remember { mutableStateOf(initial) }
    CompositionLocalProvider(LocalLanguage provides draft) {
        SettingsContent({ draft = it }, onLanguageSaved, close)
    }
}

/** 在弹窗内预览语言草稿，保存成功后再通知主窗口。 */
@Composable
private fun SettingsContent(
    selectLanguage: (UiLanguage) -> Unit,
    onLanguageSaved: (UiLanguage) -> Unit,
    close: () -> Unit
) {
    val lang = LocalLanguage.current
    val scope = rememberCoroutineScope()
    val file = remember { CliSettings() }
    var address by remember { mutableStateOf("") }
    val invalid = remember(address) { runCatching { HttpProxy.parse(address) }.exceptionOrNull()?.message }
    var choice by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf("") }
    var linkError by remember { mutableStateOf(false) }
    LaunchedEffect(file) {
        try {
            val options = withContext(Dispatchers.IO) { file.read() }
            choice = options.cardOnly
            address = options.proxy.address
        } catch (problem: Exception) {
            error = failureText(problem)
        } finally {
            busy = false
        }
    }
    AlertDialog(
        modifier = Modifier.width(448.dp),
        onDismissRequest = { if (!busy) close() },
        title = { Text(lang["设置"]) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Heading(lang["语言"])
                Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    UiLanguage.entries.forEach { option ->
                        ChoiceButton(option.nativeName, lang == option, enabled = !busy) { selectLanguage(option) }
                    }
                }
                HorizontalDivider(Modifier.padding(vertical = 16.dp))
                Heading(lang["网络"])
                OutlinedTextField(
                    value = address, onValueChange = { address = it }, enabled = !busy,
                    modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp), singleLine = true,
                    label = { Text(lang["HTTP 代理"]) },
                    isError = invalid != null
                )
                if (invalid != null) Text(lang.message(invalid), color = MaterialTheme.colorScheme.error)
                Caption(lang["留空跟随系统。保存后对编辑器和 ssti 的下一次加载生效。"])
                HorizontalDivider(Modifier.padding(vertical = 16.dp))
                Heading(lang["命令行"])
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = choice, onCheckedChange = { choice = it }, enabled = !busy)
                    Text(lang["仅导出卡片"], Modifier.clickable(enabled = !busy) { choice = !choice })
                }
                Caption(lang["只影响之后执行的 ssti 命令，当前编辑器的导出范围保持不变。"])
                if (error.isNotBlank()) Text(lang.message(error), color = MaterialTheme.colorScheme.error)
                HorizontalDivider(Modifier.padding(vertical = 16.dp))
                ProjectDetails { link ->
                    linkError = false
                    scope.launch {
                        try {
                            withContext(Dispatchers.IO) { Desktop.getDesktop().browse(URI(link.url)) }
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (_: Exception) {
                            linkError = true
                        }
                    }
                }
                if (linkError) Text(lang["无法打开链接，请检查系统默认浏览器。"], color = MaterialTheme.colorScheme.error)
            }
        },
        confirmButton = {
            Button(enabled = !busy && invalid == null, onClick = {
                busy = true
                scope.launch {
                    try {
                        withContext(Dispatchers.IO) { file.save(choice, address, lang) }
                        onLanguageSaved(lang)
                        close()
                    } catch (problem: Exception) {
                        error = failureText(problem)
                    } finally {
                        busy = false
                    }
                }
            }) { Text(lang["保存"]) }
        },
        dismissButton = { TextButton(enabled = !busy, onClick = close) { Text(lang["取消"]) } }
    )
}
