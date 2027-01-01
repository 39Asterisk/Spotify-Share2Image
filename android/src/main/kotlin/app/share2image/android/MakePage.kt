@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package app.share2image.android

import app.share2image.core.TextKey
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.ui.platform.LocalContext
import androidx.compose.foundation.Image
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import app.share2image.core.CardLayout
import app.share2image.core.SpotifyLink

/** 仅获取剪贴板的文字或网址，不打开其他应用提供的文件。 */
internal fun Context.clipboardText(): String? = runCatching {
    val clip = getSystemService(ClipboardManager::class.java)?.primaryClip
    val item = clip?.takeIf { it.itemCount > 0 }?.getItemAt(0)
    (item?.text ?: item?.uri)?.toString()
}.getOrNull()

/** 制作页依次显示输入、预览、歌单版式、范围和导出。输入框与系统分享共用一套链接解析逻辑。 */
@Composable
internal fun MakePage(
    modifier: Modifier,
    scrolling: ScrollState,
    state: EditorState,
    preview: Preview,
    ready: Boolean,
    editor: EditorModel,
    onOpenItem: (DecodedItem) -> Unit,
    onColors: () -> Unit,
    onExport: () -> Unit
) {
    val lang = LocalLanguage.current
    val focus = LocalFocusManager.current
    val context = LocalContext.current
    Column(
        modifier.verticalScroll(scrolling).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        OutlinedTextField(
            value = state.link,
            onValueChange = editor::changeLink,
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            textStyle = MaterialTheme.typography.bodyLarge,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { focus.clearFocus() }),
            label = { Text(lang[TextKey.SPOTIFY_LINK], style = MaterialTheme.typography.bodyMedium) },
            leadingIcon = { Icon(painterResource(R.drawable.ic_link), null) },
            trailingIcon = {
                if (state.link.isNotEmpty()) {
                    IconButton(onClick = { editor.changeLink("") }) {
                        Icon(painterResource(R.drawable.ic_clear), lang[TextKey.LINK_CLEAR])
                    }
                } else {
                    IconButton(onClick = {
                        context.clipboardText()?.trim()?.takeIf { it.isNotEmpty() }?.let(editor::changeLink)
                    }) {
                        Icon(painterResource(R.drawable.ic_paste), lang[TextKey.LINK_PASTE])
                    }
                }
            },
            isError = state.inputError != null
        )
        PreviewCard(state, preview, onOpenItem, onRetry = { editor.retry(state.generation) })

        // 歌曲和专辑无需额外选择。两个歌单版式复用同一份封面与曲目信息。
        if (state.resource is SpotifyLink.Playlist) {
            val missingRows = state.item?.tracks?.isEmpty() == true
            Text(lang[TextKey.LAYOUT], style = MaterialTheme.typography.titleSmall)
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                val layouts = listOf(CardLayout.LIST, CardLayout.COVER)
                layouts.forEachIndexed { i, layout ->
                    SegmentedButton(
                        selected = state.layout == layout,
                        enabled = !missingRows || layout == CardLayout.COVER,
                        onClick = {
                            focus.clearFocus()
                            editor.changeLayout(layout)
                        },
                        shape = SegmentedButtonDefaults.itemShape(i, layouts.size),
                        label = { Text(lang[layout.label], style = MaterialTheme.typography.labelLarge) }
                    )
                }
            }
            if (missingRows) {
                Text(lang[TextKey.FALLBACK_MOBILE], style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Text(lang[TextKey.EXPORT_AREA], style = MaterialTheme.typography.titleSmall)
        }

        // 「仅卡片」不需要底图。切换范围只重新绘制，不重新发起网络请求。
        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
            Frame.entries.forEachIndexed { i, frame ->
                SegmentedButton(
                    selected = state.frame == frame,
                    onClick = {
                        focus.clearFocus()
                        editor.changeFrame(frame)
                    },
                    shape = SegmentedButtonDefaults.itemShape(i, Frame.entries.size),
                    label = { Text(lang[frame.label], style = MaterialTheme.typography.labelLarge) }
                )
            }
        }
        EditorActions(state, ready, onColors, onExport)
    }
}

/** 等比预览成图。未就绪时只显示加载、错误或输入提示，防止上一条链接的图片误导用户。 */
@Composable
private fun PreviewCard(state: EditorState, preview: Preview, onOpenItem: (DecodedItem) -> Unit, onRetry: () -> Unit) {
    val lang = LocalLanguage.current
    val busy = state.fetching || state.extracting || preview.drawing
    val problem = state.inputError ?: state.fetchError ?: state.paletteError ?: preview.error
    ElevatedCard(Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.extraLarge) {
        Column(
            Modifier.fillMaxWidth().padding(16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            val image = preview.bitmap
            val item = state.item
            if (image != null && item != null) {
                Image(
                    bitmap = image.asImageBitmap(),
                    contentDescription = "${lang[item.link.label]} · ${item.title} · ${lang.subtitle(item.link, item.subtitle)}",
                    modifier = Modifier.fillMaxWidth().height(292.dp),
                    contentScale = ContentScale.Fit
                )
                Text("${lang[item.link.label]} · PNG · ${state.frame.dimensions(state.layout)}", style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                TextButton(onClick = { onOpenItem(item) }) {
                    Icon(painterResource(R.drawable.ic_link), null, Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(lang[TextKey.OPEN_SPOTIFY], style = MaterialTheme.typography.labelLarge)
                }
            } else {
                Column(
                    modifier = Modifier.fillMaxWidth().heightIn(min = 240.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically)
                ) {
                    when {
                        busy -> {
                            LinearProgressIndicator(Modifier.fillMaxWidth())
                            val action = when {
                                state.fetching -> lang.format(TextKey.FETCHING_COVER, state.resource?.let { lang[it.label] }.orEmpty())
                                state.extracting -> lang[TextKey.PICKING_COLORS]
                                else -> lang[TextKey.DRAWING]
                            }
                            Text(action, style = MaterialTheme.typography.bodyMedium)
                        }
                        problem != null -> {
                            Text(lang.message(problem), style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.error)
                            if (state.resource != null) {
                                FilledTonalButton(onClick = onRetry) {
                                    Text(lang[TextKey.RETRY], style = MaterialTheme.typography.labelLarge)
                                }
                            }
                        }
                        else -> {
                            Icon(painterResource(R.drawable.ic_create), null, Modifier.size(48.dp),
                                tint = MaterialTheme.colorScheme.primary)
                            Text(lang[TextKey.LINK_HINT], style = MaterialTheme.typography.titleMedium)
                            Text(lang[TextKey.SHARE_HINT], style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        }
    }
}

/** 取色和导出操作可在窄屏或大字号下自动换行，不让按钮互相遮挡。 */
@Composable
private fun EditorActions(state: EditorState, ready: Boolean, onColors: () -> Unit, onExport: () -> Unit) {
    val lang = LocalLanguage.current
    FlowRow(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        if (state.frame == Frame.FULL) {
            val picked = state.palette.getOrNull(state.appliedIndex)
            FilledTonalButton(enabled = picked != null, onClick = onColors) {
                if (picked != null) {
                    ColorDot(picked, Modifier.size(20.dp))
                    Spacer(Modifier.width(8.dp))
                }
                Text(if (state.appliedIndex == 0) lang[TextKey.AUTO_COLOR] else lang[TextKey.CUSTOM_COLOR],
                    style = MaterialTheme.typography.labelLarge)
                Icon(painterResource(R.drawable.ic_expand), null, Modifier.size(18.dp))
            }
        } else {
            Text(lang[TextKey.ROUNDED_CARD], modifier = Modifier.padding(vertical = 14.dp),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        val exportLabel = if (state.exporting) lang[TextKey.EXPORTING] else lang[TextKey.EXPORT_PNG]
        if (ready) {
            // Material 3 1.4.0 会清除扩展悬浮按钮的文字语义，由图标提供一次读屏名称。
            ExtendedFloatingActionButton(
                onClick = onExport,
                icon = { Icon(painterResource(R.drawable.ic_save), contentDescription = exportLabel) },
                text = { Text(exportLabel, style = MaterialTheme.typography.labelLarge) }
            )
        } else {
            // 扩展悬浮按钮没有 enabled 参数，准备和导出期间使用禁用的标准按钮。
            FilledTonalButton(onClick = {}, enabled = false) {
                Text(exportLabel, style = MaterialTheme.typography.labelLarge)
            }
        }
    }
}
