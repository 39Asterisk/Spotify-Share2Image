package app.share2image.core

import org.jsoup.Jsoup
import java.io.IOException
import java.net.URI

/** 只保存生成一张歌曲卡需要的数据。cover 是还没解码的封面文件，交给平台绘图库处理。 */
data class Track(val id: String, val title: String, val artist: String, val cover: ByteArray)

/** 三个入口都从这里解析歌曲，确保窗口和命令行对同一条链接的理解一致。 */
object Spotify {
    // 前面不能紧挨域名或路径字符，避免把其他网址的一部分误判为歌曲链接。
    private val address = Regex("""(?<![A-Za-z0-9./@_-])https://[^\s<>"“”]+""", RegexOption.IGNORE_CASE)
    private val trackPath = Regex("""/(?:intl-[a-zA-Z]{2}/)?track/([A-Za-z0-9]{22})/?""")
    private val trackId = Regex("[A-Za-z0-9]{22}")

    /** 接受一个网址或一段分享文字，返回区分大小写的歌曲 ID。无效输入抛出可直接显示的提示。 */
    fun parse(text: String): String {
        require(text.length <= 8192) { "分享内容过长，请只粘贴歌曲链接。" }
        val links = address.findAll(text).take(2).toList()
        require(links.isNotEmpty()) { "请输入以 https://open.spotify.com/track/ 开头的歌曲链接。" }
        require(links.size == 1) { "一次只能处理一条歌曲链接。" }
        val link = links.single()
        // 分享文案可能在网址后面加句号或右括号。只去掉末尾标点，绝不修改 ID 内部字符。
        val raw = link.value.trimEnd('.', ',', '。', '，', '！', '!', ')', '）', ']', '】', '»', '’', '\'')
        val uri = try {
            URI(raw)
        } catch (problem: java.net.URISyntaxException) {
            throw IllegalArgumentException("链接中有无法识别的字符，请重新复制。", problem)
        }
        require(uri.host.equals("open.spotify.com", ignoreCase = true) &&
            uri.rawUserInfo == null && uri.port in listOf(-1, 443)) {
            "请使用 open.spotify.com 的歌曲链接。"
        }
        // 只读取路径。si、sci 等查询参数不参与识别，也不会被发送到服务器。
        return trackPath.matchEntire(uri.rawPath.orEmpty())?.groupValues?.get(1)
            ?: throw IllegalArgumentException("需要完整的 22 位歌曲 ID，暂不支持专辑、歌单或短链接。")
    }

    /** 根据已经校验过的歌曲 ID 加载公开分享信息和图片。这是阻塞操作，不能在界面线程调用。 */
    @Throws(IOException::class)
    fun resolve(id: String): Track {
        require(trackId.matches(id)) { "歌曲 ID 不合法，请重新复制链接。" }
        return TrackLoader(PublicHttp).load(id)
    }
}

/** 把联网操作与网页格式分开。测试时可以换成模拟响应，不必依赖网络稳定性。 */
internal interface TrackSource {
    /** 下载指定歌曲分享页的头部，返回 UTF-8 文字。 */
    fun readPage(id: String): String

    /** 读取通过白名单检查的封面，返回原始压缩字节。 */
    fun readCover(url: URI): ByteArray
}

/** 集中处理公开的网页分享标签。改版后只需在此处适配，两个客户端不必各自修改。 */
internal class TrackLoader(private val source: TrackSource) {
    /** 校验歌曲身份，再查找标题、艺人和封面。任何必需字段缺失都不能用上一首歌补齐。 */
    fun load(id: String): Track {
        val document = Jsoup.parse(source.readPage(id))
        val metadata = document.select("meta[content]").groupBy {
            it.attr("property").ifBlank { it.attr("name") }.lowercase()
        }

        /** 同一标签可能出现多次，例如合作曲会有多位艺人。保留网页给出的先后顺序。 */
        fun values(key: String): List<String> = metadata[key].orEmpty()
            .map { it.attr("content").trim() }.filter { it.isNotEmpty() }.distinct()

        /** 按字段优先级读取第一个非空值，避免向界面传入 null。 */
        fun first(vararg keys: String): String =
            keys.firstNotNullOfOrNull { values(it).firstOrNull() }.orEmpty()

        // 如果分享页明确给出了另一首歌的地址，宁可报错，也不把错误封面写入文件。
        val canonical = first("og:url")
        if (canonical.isNotEmpty()) {
            val actualId = try {
                Spotify.parse(canonical)
            } catch (_: IllegalArgumentException) {
                null
            }
            if (actualId != id) throw IOException("分享页与输入的歌曲不一致，已停止导出。")
        }
        val title = first("og:title", "twitter:title")
        val artist = values("music:musician_description").joinToString(", ").ifBlank {
            // 有些地区只返回「艺人 · 专辑 · 类型 · 年份」。没有分隔符时不猜测艺人。
            first("og:description", "twitter:description").substringBefore(" · ", "").trim()
        }
        if (title.isBlank() || artist.isBlank()) {
            throw IOException("分享页缺少歌名或艺人。请确认歌曲可公开访问，或稍后重试。")
        }
        if (title.length > 1024 || artist.length > 1024) {
            throw IOException("曲目信息过长，无法安全排版。")
        }
        val coverUrl = first("og:image:secure_url", "og:image", "twitter:image")
        if (coverUrl.isBlank()) throw IOException("分享页没有提供专辑封面。")
        val cover = source.readCover(PublicHttp.coverUri(coverUrl))
        return Track(id, title, artist, cover)
    }
}
