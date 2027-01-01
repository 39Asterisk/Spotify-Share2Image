package app.share2image.windows

import app.share2image.core.TextKey
import app.share2image.core.CardLayout
import app.share2image.core.UiLanguage
import app.share2image.core.ShareItem
import app.share2image.core.Spotify
import app.share2image.core.SpotifyLink
import app.share2image.core.layoutFor
import java.io.PrintStream
import java.nio.file.Path
import kotlin.system.exitProcess

/** 交互终端沿用 Windows 当前代码页。重定向或管道统一写 UTF-8，保护中文文件路径。 */
private fun writeLine(stream: PrintStream, line: String) {
    if (System.console() != null) stream.println(line)
    else {
        stream.write((line + System.lineSeparator()).toByteArray(Charsets.UTF_8))
        stream.flush()
    }
}

/** 只允许一个完整网址。歌单可在网址前指定版式，其他资源及未知选项在联网前拒绝。 */
private fun parseArguments(args: Array<String>): Pair<SpotifyLink, CardLayout?> {
    val layout = when {
        args.size == 1 -> null
        args.size == 2 && args[0] == "--cover" -> CardLayout.COVER
        args.size == 2 && args[0] == "--list" -> CardLayout.LIST
        else -> throw IllegalArgumentException(TextKey.CLI_LINK.id)
    }
    val link = Spotify.parseUrl(args.last().trim())
    require(layout == null || link is SpotifyLink.Playlist) { TextKey.CLI_LAYOUT.id }
    return link to layout
}

/** 命令行不启动界面。把查询和输出位置作为参数传入，便于离线测试三个退出码。 */
fun runCli(
    args: Array<String>,
    folder: Path = Path.of(""),
    settings: CliSettings = CliSettings(),
    resolve: ((SpotifyLink) -> ShareItem)? = null,
    output: (String) -> Unit = { writeLine(System.out, it) },
    error: (String) -> Unit = { writeLine(System.err, it) }
): Int {
    val (link, requested) = try {
        parseArguments(args)
    } catch (e: IllegalArgumentException) {
        val lang = runCatching { settings.read().language }.getOrDefault(UiLanguage.CHINESE)
        error(lang[TextKey.CLI_USAGE] + lang.message(failureText(e)))
        return 2
    }
    var lang = UiLanguage.CHINESE
    return try {
        val options = settings.read()
        lang = options.language
        // 测试可注入离线数据。实际使用 --cover 时不必等待列表中最多五张可选图片。
        val item = resolve?.invoke(link) ?: Spotify.load(link, includeThumbnails = requested != CardLayout.COVER,
            proxy = options.proxy)
        require(item.link.url == link.url) { TextKey.WRONG_LINK.id }
        val fallback = item.listUnavailable && requested != CardLayout.COVER
        val layout = layoutFor(link, requested, item.tracks.isNotEmpty())
        val png = Artwork(item).use { art ->
            art.render(if (options.cardOnly) null else 0, layout, lang).use { it.pngBytes() }
        }
        val result = savePng(folder, link, png)
        // 标准输出只保留绝对路径，便于脚本直接读取。自动回退的说明写入标准错误流。
        if (fallback) error(lang[TextKey.CLI_FALLBACK])
        output(result.toString())
        0
    } catch (e: Exception) {
        error(lang.message(failureText(e)))
        1
    } catch (e: LinkageError) {
        error(lang.message(failureText(e)))
        1
    }
}

/** 将状态码交还给 CMD、PowerShell 或调用程序。 */
fun main(args: Array<String>) {
    exitProcess(runCli(args))
}
