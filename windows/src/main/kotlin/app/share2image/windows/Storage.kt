package app.share2image.windows

import app.share2image.core.TextKey
import app.share2image.core.UiLanguage
import app.share2image.core.FIRST_LAUNCH_LINK
import app.share2image.core.HttpProxy
import app.share2image.core.SpotifyLink
import java.io.IOException
import java.nio.charset.CharacterCodingException
import java.nio.file.AccessDeniedException
import java.nio.file.AtomicMoveNotSupportedException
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

/** 只使用 SpotifyLink 已校验的 ID 和固定类型后缀。重名时继续编号，避免覆盖已有图片。 */
fun savePng(folder: Path, link: SpotifyLink, png: ByteArray): Path {
    val name = "${link.id}.${link.fileTag}"
    val directory = folder.toAbsolutePath().normalize()
    return publish(directory, png) { part ->
        for (number in 1..10000) {
            val suffix = if (number == 1) "" else "-$number"
            val target = directory.resolve("$name$suffix.png")
            try {
                // 不传 REPLACE_EXISTING 或 ATOMIC_MOVE，确保已有成品永远不会被替换。
                return@publish Files.move(part, target)
            } catch (_: FileAlreadyExistsException) {
                continue
            }
        }
        throw IOException(TextKey.FILE_CONFLICT.id)
    }
}

/** 安装版和免安装版按当前 Windows 用户共用本地数据目录。 */
private fun appDataDirectory(): Path {
    val home = System.getenv("LOCALAPPDATA")?.takeIf { it.isNotBlank() }
        ?: System.getProperty("user.home")
    return Path.of(home, "Share2Image")
}

/** 原子创建独立的空标记。并发启动只有一个窗口得到示例，无法写入时跳过以免反复填充。 */
internal fun takeFirstDesktopLink(directory: Path = appDataDirectory()): String? = try {
    Files.createDirectories(directory)
    Files.createFile(directory.resolve("gui.launched"))
    FIRST_LAUNCH_LINK
} catch (_: IOException) {
    null
} catch (_: SecurityException) {
    null
}

/** 编辑器临时选色不写入磁盘。界面和命令行共用网络设置。 */
class CliSettings(path: Path = appDataDirectory().resolve("settings.properties")) {
    private val path = path.toAbsolutePath().normalize()

    companion object {
        // 为手动注释留出空间，同时防止误读很大的文件。
        private const val MAX_SETTINGS_BYTES = 64 * 1024
    }

    /** 同名目录可能存放用户资料。即使它目前是空的，保存设置时也不能替换它。 */
    private fun checkLocation() {
        if (Files.isDirectory(path)) throw IOException(TextKey.SETTINGS_DIRECTORY.withArgument(path))
    }

    /** 旧版配置未指定 HTTP 代理时沿用系统设置。 */
    internal data class Values(
        val cardOnly: Boolean, val proxy: HttpProxy, val language: UiLanguage = UiLanguage.CHINESE,
        val autoPaste: Boolean = false
    )

    /** 读取命令行的导出范围。 */
    fun cardOnly(): Boolean = read().cardOnly

    /** 从同一份文件快照读取网络配置和命令行偏好。 */
    internal fun read(): Values {
        checkLocation()
        val values = Properties()
        try {
            // 直接限制读取量，文件在读取期间继续增长也不会超出预算。多读一字节用来判断超限。
            val bytes = Files.newInputStream(path).use { it.readNBytes(MAX_SETTINGS_BYTES + 1) }
            if (bytes.size > MAX_SETTINGS_BYTES) throw IOException(TextKey.SETTINGS_SIZE.id)
            val text = bytes.decodeToString(throwOnInvalidSequence = true).removePrefix("\uFEFF")
            values.load(text.reader())
        } catch (_: NoSuchFileException) {
            return Values(false, HttpProxy.parse(""))
        } catch (e: CharacterCodingException) {
            throw IOException(TextKey.SETTINGS_ENCODING.id, e)
        } catch (e: IllegalArgumentException) {
            throw IOException(TextKey.SETTINGS_ESCAPE.id, e)
        }
        val cardOnly = values.getProperty("cli.cardOnly")?.trim()?.toBooleanStrictOrNull()
            ?: throw IOException(TextKey.SETTINGS_RANGE.id)
        val proxy = try {
            HttpProxy.parse(values.getProperty("http.proxy", ""))
        } catch (e: IllegalArgumentException) {
            throw IOException(TextKey.PROXY_INVALID.id, e)
        }
        return Values(cardOnly, proxy, UiLanguage.from(values.getProperty("ui.language")),
            values.getProperty("ui.autoPaste") == "true")
    }

    /** 先写同目录临时文件，再一次性替换设置。并发运行的 ssti 可以读到完整的新设置或旧设置。 */
    internal fun save(
        cardOnly: Boolean, address: String = "", language: UiLanguage = UiLanguage.CHINESE,
        autoPaste: Boolean = false
    ) {
        val proxy = HttpProxy.parse(address)
        checkLocation()
        Files.createDirectories(path.parent)
        val network = if (proxy.route == null) "" else "http.proxy=${proxy.address}\n"
        val ui = "ui.language=${language.tag}\nui.autoPaste=$autoPaste\n"
        publish(path.parent, "cli.cardOnly=$cardOnly\n$ui$network".toByteArray()) { part ->
            try {
                Files.move(part, path, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            } catch (e: AtomicMoveNotSupportedException) {
                // 普通替换在 Windows 上可能先删掉旧文件。无法一次性替换时保留原设置。
                throw IOException(TextKey.SETTINGS_ATOMIC.id, e)
            }
        }
    }
}

/** 将常见文件错误转换成能直接采取行动的说明，核心已有的中文原因继续沿用。 */
fun failureText(error: Throwable): String = when (error) {
    is AccessDeniedException -> TextKey.PERMISSION_DENIED.id
    is NoSuchFileException -> TextKey.FILE_MISSING.id
    is LinkageError -> TextKey.RUNTIME_MISSING.id
    else -> error.message?.takeIf { it.isNotBlank() } ?: TextKey.OPERATION_FAILED.id
}
