package app.share2image.windows

import app.share2image.core.Spotify
import app.share2image.core.Track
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

/** 命令行不启动界面。把查询和输出位置作为参数传入，便于离线测试三个退出码。 */
fun runCli(
    args: Array<String>,
    folder: Path = Path.of(""),
    settings: CliSettings = CliSettings(),
    resolve: (String) -> Track = Spotify::resolve,
    output: (String) -> Unit = { writeLine(System.out, it) },
    error: (String) -> Unit = { writeLine(System.err, it) }
): Int {
    // 命令行只收单个完整 URL，避免把附加文字当成合法参数。
    val id = try {
        val url = args.singleOrNull()?.trim().orEmpty()
        require(url.startsWith("https://", ignoreCase = true) && url.none { it.isWhitespace() }) {
            "请提供一条完整的 Spotify 歌曲链接。"
        }
        Spotify.parse(url)
    } catch (e: IllegalArgumentException) {
        error("用法：ssti URL。" + failureText(e))
        return 2
    }
    return try {
        val onlyCard = settings.cardOnly()
        val track = resolve(id)
        require(track.id == id) { "返回的歌曲与输入链接不一致。" }
        val art = Artwork(track)
        val result = savePng(folder, id, art.png(if (onlyCard) null else 0))
        output(result.toString())
        0
    } catch (e: Exception) {
        error(failureText(e))
        1
    } catch (e: LinkageError) {
        error(failureText(e))
        1
    }
}

/** 将状态码交还给 CMD、PowerShell 或调用程序。 */
fun main(args: Array<String>) {
    exitProcess(runCli(args))
}
