@file:OptIn(
    androidx.compose.material3.ExperimentalMaterial3Api::class,
    androidx.compose.foundation.layout.ExperimentalLayoutApi::class
)

package app.share2image.android

import android.widget.Toast
import app.share2image.core.UiLanguage
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import app.share2image.core.HttpProxy
import app.share2image.core.ProjectInfo
import java.util.Locale

/** 颜色只在局部主题中生效，外部按钮标签和选中圈仍使用系统动态主题色。 */
@Composable
internal fun ColorDot(tint: Int, modifier: Modifier) {
    MaterialTheme(colorScheme = coverColors(tint)) {
        Surface(modifier, shape = MaterialTheme.shapes.extraLarge, color = MaterialTheme.colorScheme.primaryContainer) {}
    }
}

/** 色号是给用户查看的文字。掩去透明度，只显示最常用的六位 RGB 数字。 */
private fun displayHex(argb: Int): String = String.format(Locale.ROOT, "#%06X", argb and 16_777_215)

/** 点击色块只预览，点击「确定」才应用。下滑、按返回键、点击遮罩均按取消处理。 */
@Composable
internal fun ColorSheet(
    palette: List<Int>, trial: Int, onTrial: (Int) -> Unit,
    onCancel: () -> Unit, onApply: () -> Unit
) {
    val lang = LocalLanguage.current
    ModalBottomSheet(onDismissRequest = onCancel) {
        Column(
            Modifier.verticalScroll(rememberScrollState()).padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(lang["底图颜色"], style = MaterialTheme.typography.titleLarge)
            FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                val label = if (trial == 0) lang["自动推荐"] else lang["当前选择"]
                val tint = palette.getOrNull(trial) ?: palette.first()
                Text("$label · ${displayHex(tint)}", modifier = Modifier.padding(vertical = 12.dp),
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                TextButton(onClick = { onTrial(0) }) {
                    Text(lang["自动取色"], style = MaterialTheme.typography.labelLarge)
                }
            }
            FlowRow(
                modifier = Modifier.fillMaxWidth().selectableGroup(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                palette.forEachIndexed { index, tint ->
                    val shape = MaterialTheme.shapes.extraLarge
                    val ring = if (trial == index) Modifier.border(2.dp, MaterialTheme.colorScheme.primary, shape)
                        else Modifier
                    // 视觉色块小于点击区域。保留至少 48dp 的触控空间，并为读屏服务提供色号。
                    val label = (if (index == 0) lang["自动推荐色，"] else lang["候选色，"]) + displayHex(tint)
                    Box(
                        Modifier.size(48.dp).then(ring)
                            .selectable(trial == index, role = Role.RadioButton, onClick = { onTrial(index) })
                            .semantics { contentDescription = label },
                        contentAlignment = Alignment.Center
                    ) { ColorDot(tint, Modifier.size(36.dp)) }
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                TextButton(onClick = onCancel) {
                    Text(lang["取消"], style = MaterialTheme.typography.labelLarge)
                }
                Button(onClick = onApply) {
                    Text(lang["确定"], style = MaterialTheme.typography.labelLarge)
                }
            }
        }
    }
}

/** 导出前明确列出成图尺寸和用途。只有用户选择了具体操作才会写文件或打开分享。 */
@Composable
internal fun ExportSheet(request: RenderRequest, onCancel: () -> Unit, onPick: (Destination) -> Unit) {
    val lang = LocalLanguage.current
    ModalBottomSheet(onDismissRequest = onCancel) {
        Column(
            Modifier.verticalScroll(rememberScrollState()).padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(lang["导出 PNG"], style = MaterialTheme.typography.titleLarge)
            Text("${lang[request.frame.label]} · ${request.frame.dimensions(request.layout)}",
                style = MaterialTheme.typography.bodyMedium)
            Text(lang["请仅导出你有权使用的内容"], style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            Destination.entries.forEach { destination ->
                val saving = destination == Destination.GALLERY
                FilledTonalButton(onClick = { onPick(destination) }, modifier = Modifier.fillMaxWidth()) {
                    Icon(painterResource(if (saving) R.drawable.ic_save else R.drawable.ic_share), null)
                    Spacer(Modifier.width(12.dp))
                    Text(if (saving) lang["保存到相册"] else lang["分享图片"], style = MaterialTheme.typography.labelLarge)
                }
            }
            TextButton(onClick = onCancel, modifier = Modifier.align(Alignment.End)) {
                Text(lang["取消"], style = MaterialTheme.typography.labelLarge)
            }
        }
    }
}

/** 设置页修改界面外观和网络配置，不覆盖编辑页中选好的底色或导出范围。 */
@Composable
internal fun SettingsPage(
    modifier: Modifier, current: Appearance, select: (Appearance) -> Unit,
    proxyAddress: String, saveProxy: (String) -> Unit, selectLanguage: (UiLanguage) -> Unit
) {
    val lang = LocalLanguage.current
    Column(
        modifier.verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text(lang["语言"], style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
        ElevatedCard(Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.extraLarge) {
            Column(Modifier.fillMaxWidth().selectableGroup()) {
                UiLanguage.entries.forEach { option ->
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = 56.dp)
                            .selectable(lang == option, role = Role.RadioButton, onClick = { selectLanguage(option) })
                            .padding(16.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(option.nativeName, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
                        RadioButton(selected = lang == option, onClick = null)
                    }
                }
            }
        }
        Text(lang["外观"], style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
        ElevatedCard(Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.extraLarge) {
            Column(Modifier.fillMaxWidth().selectableGroup()) {
                Appearance.entries.forEach { choice ->
                    Row(
                        modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp)
                            .selectable(current == choice, role = Role.RadioButton, onClick = { select(choice) })
                            .padding(16.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(lang[choice.label], modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
                        RadioButton(selected = current == choice, onClick = null)
                    }
                }
            }
        }
        Text(lang["网络"], style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
        ProxySettings(proxyAddress, saveProxy)
        Text(lang["导出"], style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
        ElevatedCard(Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.extraLarge) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(lang["图片格式"], style = MaterialTheme.typography.bodyLarge)
                Text("PNG", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                HorizontalDivider()
                Text(lang["保存位置"], style = MaterialTheme.typography.bodyLarge)
                Text(ImageOutput.directory, style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        Text(lang["关于 Share2Image"], style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
        ProjectCard()
    }
}

/** 显示已保存的地址，取消编辑时丢弃草稿。 */
@Composable
private fun ProxySettings(address: String, save: (String) -> Unit) {
    val lang = LocalLanguage.current
    var editing by rememberSaveable { mutableStateOf(false) }
    ElevatedCard(onClick = { editing = true }, modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.extraLarge) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(lang["HTTP 代理"], style = MaterialTheme.typography.bodyLarge)
            Text(address.ifBlank { lang["跟随系统"] }, style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
    if (editing) {
        var draft by rememberSaveable(address) { mutableStateOf(address) }
        val invalid = remember(draft) { runCatching { HttpProxy.parse(draft) }.exceptionOrNull()?.message }
        AlertDialog(
            onDismissRequest = { editing = false },
            title = { Text(lang["HTTP 代理"]) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    OutlinedTextField(
                        value = draft, onValueChange = { draft = it }, singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                        label = { Text(lang["地址和端口"]) },
                        isError = invalid != null, modifier = Modifier.fillMaxWidth(),
                        supportingText = { Text(invalid?.let(lang::message) ?: lang["留空跟随系统。保存后从下一次加载开始生效。"]) }
                    )
                }
            },
            confirmButton = {
                TextButton(enabled = invalid == null, onClick = { save(draft); editing = false }) { Text(lang["保存"]) }
            },
            dismissButton = { TextButton(onClick = { editing = false }) { Text(lang["取消"]) } }
        )
    }
}

/** 项目信息分两行展示，长名称可换行。仅在用户点击对应行时交给系统打开链接。 */
@Composable
private fun ProjectCard() {
    val lang = LocalLanguage.current
    val context = LocalContext.current
    val uriHandler = LocalUriHandler.current
    ElevatedCard(Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.extraLarge) {
        ProjectInfo.links.forEachIndexed { index, link ->
            if (index > 0) HorizontalDivider(Modifier.padding(horizontal = 16.dp))
            Row(
                modifier = Modifier.fillMaxWidth()
                    .clickable(role = Role.Button, onClickLabel = if (lang == UiLanguage.ENGLISH) "Open ${lang[link.label]} link" else "打开${link.label}链接") {
                        try {
                            uriHandler.openUri(link.url)
                        } catch (_: RuntimeException) {
                            Toast.makeText(context, lang["无法打开链接，请检查是否已启用浏览器。"], Toast.LENGTH_SHORT).show()
                        }
                    }
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(lang[link.label], style = MaterialTheme.typography.bodyLarge)
                    Text(link.value, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary)
                }
                Icon(painterResource(R.drawable.ic_link), null, tint = MaterialTheme.colorScheme.primary)
            }
        }
    }
}
