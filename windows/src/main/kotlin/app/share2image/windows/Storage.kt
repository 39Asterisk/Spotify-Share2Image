package app.share2image.windows

import java.io.IOException
import java.nio.file.AccessDeniedException
import java.nio.file.FileAlreadyExistsException
import java.nio.file.Files
import java.nio.file.NoSuchFileException
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.util.Properties

/** 先写同一目录下的临时文件。发布失败也只清理本次创建的临时文件。 */
private fun publish(directory: Path, bytes: ByteArray, commit: (Path) -> Path): Path {
    val part = Files.createTempFile(directory, ".share2image-", ".part")
    try {
        Files.write(part, bytes)
        return commit(part)
    } finally {
        Files.deleteIfExists(part)
    }
}

/** 只把通过校验的曲目 ID 写进文件名。重名时继续编号，即使同时开了多个进程也不会覆盖。 */
fun savePng(folder: Path, id: String, png: ByteArray): Path {
    require(id.matches(Regex("[a-zA-Z0-9]{22}"))) { "歌曲编号不合法，无法创建文件。" }
    val directory = folder.toAbsolutePath().normalize()
    return publish(directory, png) { part ->
        for (number in 1..10000) {
            val suffix = if (number == 1) "" else "-$number"
            val target = directory.resolve("$id.song$suffix.png")
            try {
                // 不传 REPLACE_EXISTING 或 ATOMIC_MOVE，确保已有成品永远不会被替换。
                return@publish Files.move(part, target)
            } catch (_: FileAlreadyExistsException) {
                continue
            }
        }
        throw IOException("同名图片过多，请换一个输出目录。")
    }
}

/** 编辑器临时选色不写入磁盘。这个文件只管理由用户明确保存的命令行设置。 */
class CliSettings(private val path: Path = defaultFile()) {
    companion object {
        /** Windows 使用当前用户的本地应用数据目录。测试时可通过构造参数注入临时路径。 */
        private fun defaultFile(): Path {
            val home = System.getenv("LOCALAPPDATA")?.takeIf { it.isNotBlank() }
                ?: System.getProperty("user.home")
            return Path.of(home, "Share2Image", "settings.properties")
        }
    }

    /** 首次启动没有配置文件时使用带底图模式。损坏的文件不静默回退到其他尺寸。 */
    fun cardOnly(): Boolean {
        val values = Properties()
        try {
            Files.newBufferedReader(path).use { values.load(it) }
        } catch (_: NoSuchFileException) {
            return false
        }
        return values.getProperty("cli.cardOnly", "false").trim().toBooleanStrictOrNull()
            ?: throw IOException("cli.cardOnly 的值无效，请在设置中重新保存。")
    }

    /** 确认写完后才替换旧设置，避免程序意外关闭时留下半个文件。 */
    fun save(cardOnly: Boolean) {
        Files.createDirectories(path.parent)
        publish(path.parent, "cli.cardOnly=$cardOnly\n".toByteArray()) { part ->
            Files.move(part, path, StandardCopyOption.REPLACE_EXISTING)
        }
    }
}

/** 将常见文件错误转换成能直接采取行动的说明，核心已有的中文原因继续沿用。 */
fun failureText(error: Throwable): String = when (error) {
    is AccessDeniedException -> "没有读写权限，请检查文件夹权限或更换目录。"
    is NoSuchFileException -> "找不到指定的文件或目录，请重新选择。"
    is LinkageError -> "运行库加载失败，请重新安装完整的 Windows x64 版本。"
    else -> error.message?.takeIf { it.isNotBlank() } ?: "操作未完成，请稍后重试。"
}
