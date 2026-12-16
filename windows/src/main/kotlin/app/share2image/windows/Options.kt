package app.share2image.windows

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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** 使用当前歌曲的真实候选色。圆环和对勾同时标出选中项，色值也以文字显示。 */
@Composable
internal fun PalettePicker(editor: Editor) {
    val chosen = editor.palette.getOrNull(editor.selected)
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Heading("封面取色")
        if (chosen != null) {
            val label = if (editor.selected == 0) "自动 · " else ""
            Text(label + hex(chosen), color = MaterialTheme.colorScheme.primary, fontSize = 13.sp)
        }
    }
    if (chosen == null) {
        Spacer(Modifier.height(8.dp))
        Caption("获取封面后自动推荐底色")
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
                    .semantics { contentDescription = if (index == 0) "自动推荐 ${hex(value)}" else hex(value) }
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
        Caption("首个色块为自动推荐色")
        Spacer(Modifier.weight(1f))
        if (editor.selected != 0) TextButton(onClick = { editor.choose(0) }) { Text("恢复自动") }
    }
}

/** 显示底色时省略不透明的 alpha 通道，保留六位 RGB。 */
private fun hex(argb: Int) = "#%06X".format(argb and 0xFFFFFF)

/** 设置中的勾选是草稿，只有确认保存后才生效。取消和关闭弹窗都不会修改文件。 */
@Composable
internal fun SettingsDialog(close: () -> Unit) {
    val scope = rememberCoroutineScope()
    val file = remember { CliSettings() }
    var choice by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf("") }
    LaunchedEffect(file) {
        try {
            choice = withContext(Dispatchers.IO) { file.cardOnly() }
        } catch (problem: Exception) {
            error = failureText(problem)
        } finally {
            busy = false
        }
    }
    AlertDialog(
        onDismissRequest = { if (!busy) close() },
        title = { Text("命令行") },
        text = {
            Column {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = choice, onCheckedChange = { choice = it }, enabled = !busy)
                    Text("仅导出卡片", Modifier.clickable(enabled = !busy) { choice = !choice })
                }
                Caption("只影响之后执行的 ssti 命令，当前编辑器的导出范围保持不变。")
                if (error.isNotBlank()) Text(error, color = MaterialTheme.colorScheme.error)
            }
        },
        confirmButton = {
            Button(enabled = !busy, onClick = {
                busy = true
                scope.launch {
                    try {
                        withContext(Dispatchers.IO) { file.save(choice) }
                        close()
                    } catch (problem: Exception) {
                        error = failureText(problem)
                    } finally {
                        busy = false
                    }
                }
            }) { Text("保存") }
        },
        dismissButton = { TextButton(enabled = !busy, onClick = close) { Text("取消") } }
    )
}
