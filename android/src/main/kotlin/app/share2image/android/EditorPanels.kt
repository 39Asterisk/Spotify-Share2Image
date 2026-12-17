@file:OptIn(
    androidx.compose.material3.ExperimentalMaterial3Api::class,
    androidx.compose.foundation.layout.ExperimentalLayoutApi::class
)

package app.share2image.android

import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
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
    ModalBottomSheet(onDismissRequest = onCancel) {
        Column(
            Modifier.verticalScroll(rememberScrollState()).padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text("底图颜色", style = MaterialTheme.typography.titleLarge)
            FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                val label = if (trial == 0) "自动推荐" else "当前选择"
                val tint = palette.getOrNull(trial) ?: palette.first()
                Text("$label · ${displayHex(tint)}", modifier = Modifier.padding(vertical = 12.dp),
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                TextButton(onClick = { onTrial(0) }) {
                    Text("自动取色", style = MaterialTheme.typography.labelLarge)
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
                    val label = (if (index == 0) "自动推荐色，" else "候选色，") + displayHex(tint)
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
                    Text("取消", style = MaterialTheme.typography.labelLarge)
                }
                Button(onClick = onApply) {
                    Text("确定", style = MaterialTheme.typography.labelLarge)
                }
            }
        }
    }
}

/** 导出前明确列出成图尺寸和用途。只有用户选择了具体操作才会写文件或打开分享。 */
@Composable
internal fun ExportSheet(request: RenderRequest, onCancel: () -> Unit, onPick: (Destination) -> Unit) {
    ModalBottomSheet(onDismissRequest = onCancel) {
        Column(
            Modifier.verticalScroll(rememberScrollState()).padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text("导出 PNG", style = MaterialTheme.typography.titleLarge)
            Text("${request.frame.label} · ${request.frame.dimensions(request.layout)}",
                style = MaterialTheme.typography.bodyMedium)
            Text("请仅导出你有权使用的内容", style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            Destination.entries.forEach { destination ->
                val saving = destination == Destination.GALLERY
                FilledTonalButton(onClick = { onPick(destination) }, modifier = Modifier.fillMaxWidth()) {
                    Icon(painterResource(if (saving) R.drawable.ic_save else R.drawable.ic_share), null)
                    Spacer(Modifier.width(12.dp))
                    Text(if (saving) "保存到相册" else "分享图片", style = MaterialTheme.typography.labelLarge)
                }
            }
            TextButton(onClick = onCancel, modifier = Modifier.align(Alignment.End)) {
                Text("取消", style = MaterialTheme.typography.labelLarge)
            }
        }
    }
}

/** 设置页只修改界面外观，不覆盖编辑页中选好的底色或导出范围。 */
@Composable
internal fun ThemeSettings(modifier: Modifier, current: Appearance, select: (Appearance) -> Unit) {
    Column(
        modifier.verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text("外观", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
        ElevatedCard(Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.extraLarge) {
            Column(Modifier.fillMaxWidth().selectableGroup()) {
                Appearance.entries.forEach { choice ->
                    Row(
                        modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp)
                            .selectable(current == choice, role = Role.RadioButton, onClick = { select(choice) })
                            .padding(16.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(choice.label, modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
                        RadioButton(selected = current == choice, onClick = null)
                    }
                }
            }
        }
        Text("导出", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
        ElevatedCard(Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.extraLarge) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("图片格式", style = MaterialTheme.typography.bodyLarge)
                Text("PNG", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                HorizontalDivider()
                Text("保存位置", style = MaterialTheme.typography.bodyLarge)
                Text(ImageOutput.directory, style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}
