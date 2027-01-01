package app.share2image.windows

import app.share2image.core.TextKey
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
import app.share2image.core.ProjectInfo
import app.share2image.core.ProjectLink

/** 使用当前分享封面的候选色。圆环和对勾同时标出选中项，色值也以文字显示。 */
@Composable
internal fun PalettePicker(editor: Editor) {
    val lang = LocalLanguage.current
    val chosen = editor.palette.getOrNull(editor.selected)
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Heading(lang[TextKey.COVER_COLORS])
        if (chosen != null) {
            val label = if (editor.selected == 0) lang[TextKey.AUTO_PREFIX] else ""
            Text(label + hex(chosen), color = MaterialTheme.colorScheme.primary, fontSize = 13.sp)
        }
    }
    if (chosen == null) {
        Spacer(Modifier.height(8.dp))
        Caption(lang[TextKey.COLORS_HINT])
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
                    .semantics { contentDescription = if (index == 0) "${lang[TextKey.RECOMMENDED]} ${hex(value)}" else hex(value) }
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
        Caption(lang[TextKey.RECOMMENDED_HINT])
        Spacer(Modifier.weight(1f))
        if (editor.selected != 0) TextButton(onClick = { editor.choose(0) }) { Text(lang[TextKey.RESET]) }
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
        ProjectInfo.links.forEachIndexed { index, link ->
            if (index > 0) HorizontalDivider(color = colors.outlineVariant)
            Row(
                Modifier.fillMaxWidth().heightIn(min = 48.dp)
                    .clickable(role = Role.Button, onClickLabel = lang.format(TextKey.OPEN_LINK, lang[link.label])) { open(link) }
                    .padding(horizontal = 18.dp, vertical = 10.dp),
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
