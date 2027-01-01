package app.share2image.windows

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.share2image.core.HttpProxy
import app.share2image.core.TextKey
import app.share2image.core.UiLanguage
import kotlinx.coroutines.*
import java.awt.Desktop
import java.net.URI

/** 每次进入设置重新读取配置。只有代理允许保留未提交的输入。 */
internal class DesktopSettings(private val file: CliSettings = CliSettings()) {
    var saved by mutableStateOf(CliSettings.Values(false, HttpProxy.parse("")))
        private set
    var address by mutableStateOf("")
    var loading by mutableStateOf(true)
        private set
    var saving by mutableStateOf(false)
        private set
    var error by mutableStateOf("")
        private set

    /** 配置损坏时仍可修改并重新保存，语言沿用当前窗口的选择。 */
    suspend fun load(language: UiLanguage) {
        try {
            saved = withContext(Dispatchers.IO) { file.read() }
            address = saved.proxy.address
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (problem: Exception) {
            saved = saved.copy(language = language)
            error = failureText(problem)
        } finally {
            loading = false
        }
    }

    /** 串行提交整份设置，写入成功才更新界面。其他开关不会提交代理草稿。 */
    suspend fun commit(next: CliSettings.Values, saveProxy: Boolean = false): Boolean {
        if (saving || loading) return false
        saving = true
        return try {
            withContext(Dispatchers.IO) {
                file.save(next.cardOnly, next.proxy.address, next.language, next.autoPaste)
            }
            saved = next
            if (saveProxy) address = next.proxy.address
            error = ""
            true
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (problem: Exception) {
            error = failureText(problem)
            false
        } finally {
            saving = false
        }
    }
}

/** 固定返回栏，下方的设置分组随窗口高度滚动。 */
@Composable
internal fun SettingsPage(page: DesktopSettings, onLanguageSaved: (UiLanguage) -> Unit, back: () -> Unit) {
    val lang = LocalLanguage.current
    val colors = MaterialTheme.colorScheme
    val scope = rememberCoroutineScope()
    val focus = remember { FocusRequester() }
    val scroll = rememberScrollState()
    val enabled = !page.loading && !page.saving
    val saved = page.saved
    var linkError by remember { mutableStateOf(false) }
    LaunchedEffect(page) {
        focus.requestFocus()
        page.load(lang)
    }

    Surface(Modifier.fillMaxSize(), color = colors.surfaceContainer) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            HorizontalDivider(color = colors.outlineVariant)
            Row(Modifier.widthIn(max = 768.dp).fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = back, modifier = Modifier.focusRequester(focus)
                    .semantics { contentDescription = lang[TextKey.BACK] }) {
                    Canvas(Modifier.size(24.dp)) {
                        val tip = Offset(4.dp.toPx(), center.y)
                        val stroke = 2.dp.toPx()
                        drawLine(colors.onSurface, tip, Offset(20.dp.toPx(), center.y), stroke, StrokeCap.Round)
                        for (sign in listOf(-1, 1)) {
                            drawLine(colors.onSurface, tip, tip + Offset(7.dp.toPx(), sign * 7.dp.toPx()),
                                stroke, StrokeCap.Round)
                        }
                    }
                }
                Spacer(Modifier.width(8.dp))
                Text(lang[TextKey.SETTINGS], style = MaterialTheme.typography.headlineSmall)
            }
            if (page.error.isNotEmpty()) {
                Text(lang.message(page.error), Modifier.widthIn(max = 768.dp).fillMaxWidth().padding(20.dp, 6.dp),
                    color = colors.error, style = MaterialTheme.typography.bodyMedium)
            }
            Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.TopCenter) {
                Column(Modifier.widthIn(max = 768.dp).fillMaxWidth().verticalScroll(scroll)
                    .padding(start = 20.dp, end = 20.dp, top = 4.dp, bottom = 28.dp),
                    verticalArrangement = Arrangement.spacedBy(20.dp)) {
                    SettingsGroup(TextKey.GENERAL) {
                        LanguageRow(enabled) { option ->
                            scope.launch {
                                if (page.commit(saved.copy(language = option))) onLanguageSaved(option)
                            }
                        }
                        HorizontalDivider(Modifier.padding(horizontal = 18.dp), color = colors.outlineVariant)
                        SettingSwitch(TextKey.LINK_AUTO_PASTE, saved.autoPaste, enabled) { value ->
                            scope.launch { page.commit(saved.copy(autoPaste = value)) }
                        }
                    }
                    SettingsGroup(TextKey.NETWORK) {
                        ProxyRow(page, enabled)
                    }
                    SettingsGroup(TextKey.CLI) {
                        SettingSwitch(TextKey.CLI_CARD_ONLY, saved.cardOnly, enabled, TextKey.CLI_HINT) { value ->
                            scope.launch { page.commit(saved.copy(cardOnly = value)) }
                        }
                    }
                    SettingsGroup(TextKey.ABOUT) {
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
                        if (linkError) Text(lang[TextKey.BROWSER_DESKTOP], Modifier.padding(16.dp), color = colors.error)
                    }
                }
                VerticalScrollbar(rememberScrollbarAdapter(scroll), Modifier.align(Alignment.CenterEnd).fillMaxHeight())
            }
        }
    }
}

/** 各组共用卡片边框、圆角、标题层级与间距。 */
@Composable
private fun SettingsGroup(title: TextKey, content: @Composable ColumnScope.() -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(LocalLanguage.current[title], style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.primary)
        Surface(Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.large,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)) {
            Column(content = content)
        }
    }
}

/** 窄窗口中将语言选项移到标题下方，避免压缩语言名称。 */
@Composable
private fun LanguageRow(enabled: Boolean, select: (UiLanguage) -> Unit) {
    val lang = LocalLanguage.current
    val choices: @Composable () -> Unit = {
        Row(Modifier.widthIn(max = 272.dp).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            UiLanguage.entries.forEach { option ->
                ChoiceButton(option.nativeName, lang == option, enabled) {
                    if (option != lang) select(option)
                }
            }
        }
    }
    BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 12.dp)) {
        if (maxWidth < 372.dp) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(lang[TextKey.LANGUAGE])
                choices()
            }
        } else {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(lang[TextKey.LANGUAGE], Modifier.weight(1f))
                choices()
            }
        }
    }
}

/** 整行响应开关操作，读屏只报告一次状态。 */
@Composable
private fun SettingSwitch(label: TextKey, checked: Boolean, enabled: Boolean, hint: TextKey? = null,
                          change: (Boolean) -> Unit) {
    val lang = LocalLanguage.current
    Row(Modifier.fillMaxWidth().toggleable(checked, enabled, Role.Switch, onValueChange = change)
        .padding(horizontal = 18.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(end = 16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(lang[label])
            if (hint != null) Caption(lang[hint])
        }
        Switch(checked = checked, onCheckedChange = null, enabled = enabled)
    }
}

/** 代理必须显式保存。清空输入并保存即恢复系统代理。 */
@Composable
private fun ProxyRow(page: DesktopSettings, enabled: Boolean) {
    val lang = LocalLanguage.current
    val result = remember(page.address) { runCatching { HttpProxy.parse(page.address) } }
    val scope = rememberCoroutineScope()
    Column(Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            OutlinedTextField(value = page.address, onValueChange = { page.address = it }, enabled = enabled,
                modifier = Modifier.weight(1f), singleLine = true, label = { Text(lang[TextKey.PROXY]) },
                isError = result.isFailure)
            Button(enabled = enabled && result.isSuccess && page.address != page.saved.proxy.address,
                onClick = {
                    scope.launch { page.commit(page.saved.copy(proxy = result.getOrThrow()), saveProxy = true) }
                }) { Text(lang[TextKey.SAVE]) }
        }
        val invalid = result.exceptionOrNull()?.message
        if (invalid == null) Caption(lang[TextKey.PROXY_HINT_DESKTOP])
        else Text(lang.message(invalid), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
    }
}
