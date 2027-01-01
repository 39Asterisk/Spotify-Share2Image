package app.share2image.core

import java.io.IOException
import java.net.URI

/** 只保存生成一张歌曲卡需要的数据。cover 是还没解码的封面文件，交给平台绘图库处理。 */
data class Track(val id: String, val title: String, val artist: String, val cover: ByteArray)

/** 图形界面、系统分享和命令行共用解析入口，资源类型由路径决定。 */
object Spotify {
    // 输入框和系统分享先按同一上限拒绝过长内容，避免把整段文本传入排版和状态保存。
    const val MAX_INPUT_LENGTH = 8192
    // 第二条网址可能紧跟在查询参数最后一个字母后，不应该依赖分隔符来发现它。
    private val addressStart = Regex("""https?://""", RegexOption.IGNORE_CASE)
    private val addressEnd = Regex("""[\s<>"“”]""")
    private val resourcePath = Regex("""/(?:intl-[a-zA-Z]{2}/)?([a-z]+)/([^/]+)/?""")

    /** 输入框已解析出新资源时，仅对单字符增删改防抖。等长的整条链接替换也应立即加载。 */
    internal fun shouldDebounce(previous: String, next: String): Boolean {
        if (kotlin.math.abs(previous.length - next.length) > 1) return false
        val unchanged = previous.commonPrefixWith(next).length + previous.commonSuffixWith(next).length
        return maxOf(previous.length, next.length) - unchanged <= 1
    }

    /** 兼容只需要单曲 ID 的调用方，拒绝把专辑或歌单 ID 当成歌曲。 */
    fun parse(text: String): String {
        val link = parseLink(text)
        require(link is SpotifyLink.Track) { TextKey.TRACK_REQUIRED.id }
        return link.id
    }

    /** 自动填充只保留规范链接，忽略剪贴板里的其他文字。 */
    fun clipboardUrl(text: String?): String? = try {
        text?.let { parseLink(it).url }
    } catch (_: IllegalArgumentException) {
        null
    }

    /** 从分享文案提取一条网址，允许中文标点。命令行和网页标签应直接使用 parseUrl。 */
    fun parseLink(text: String): SpotifyLink {
        require(text.length <= MAX_INPUT_LENGTH) { TextKey.SHARE_TOO_LONG.id }
        val start = addressStart.find(text)
            ?: throw IllegalArgumentException(TextKey.LINK_START.id)
        val previous = text.getOrNull(start.range.first - 1)
        // 中文分享文案可以紧贴网址，英文单词或其他路径中间的 https 则不作为链接起点。
        require(previous == null || previous.code > 127 || (!previous.isLetterOrDigit() && previous !in "./@_-")) {
            TextKey.LINK_INCOMPLETE.id
        }
        require(start.next() == null) { TextKey.LINK_MULTIPLE.id }
        val end = addressEnd.find(text, start.range.last + 1)?.range?.first ?: text.length
        // 分享文案可能在网址后面加句号或右括号。只去掉末尾标点，绝不修改 ID 内部字符。
        val raw = text.substring(start.range.first, end)
            .trimEnd('.', ',', '。', '，', '！', '!', ')', '）', ']', '】', '»', '’', '\'')
        return parseUrl(raw)
    }

    /** 按完整 HTTPS 网址解析，不能把前后夹杂的文字、第二个网址当成有效地址的一部分。 */
    fun parseUrl(raw: String): SpotifyLink {
        require(raw.length <= MAX_INPUT_LENGTH) { TextKey.URL_TOO_LONG.id }
        require(raw.startsWith("https://", ignoreCase = true)) { TextKey.URL_HTTPS.id }
        require(addressStart.find(raw, "https://".length) == null) { TextKey.LINK_MULTIPLE.id }
        val uri = try {
            URI(raw)
        } catch (problem: java.net.URISyntaxException) {
            throw IllegalArgumentException(TextKey.URL_CHARS.id, problem)
        }
        require(uri.host.equals("open.spotify.com", ignoreCase = true) &&
            uri.rawUserInfo == null && uri.port in listOf(-1, 443)) {
            TextKey.URL_HOST.id
        }
        // 只读取路径。si、sci 等查询参数不参与识别，也不会被发送到服务器。
        val (kind, id) = resourcePath.matchEntire(uri.rawPath.orEmpty())?.destructured
            ?: throw IllegalArgumentException(TextKey.URL_PATH.id)
        return when (kind) {
            "track" -> SpotifyLink.Track(id)
            "album" -> SpotifyLink.Album(id)
            "playlist" -> SpotifyLink.Playlist(id)
            else -> throw IllegalArgumentException(TextKey.URL_TYPE.id)
        }
    }

    /** 编辑器需要随时切换版式，因此默认连同列表小图一起加载。 */
    @Throws(IOException::class)
    fun load(link: SpotifyLink): ShareItem = load(link, includeThumbnails = true)

    /** 命令行明确选择歌单封面时，可以跳过不参与成图的头像和行封面下载。 */
    @Throws(IOException::class)
    internal fun load(link: SpotifyLink, includeThumbnails: Boolean = true, proxy: HttpProxy? = null): ShareItem {
        val client = PublicHttp.Client(proxy?.route)
        return when (link) {
            is SpotifyLink.Track -> TrackLoader(client).load(link).let {
                ShareItem(link, it.title, it.artist, it.cover)
            }
            is SpotifyLink.Album -> AlbumLoader(client).load(link)
            is SpotifyLink.Playlist -> PlaylistLoader(client, includeThumbnails).load(link)
        }
    }

    /** 根据已经校验过的歌曲 ID 加载公开分享信息和图片。这是阻塞操作，不能在界面线程调用。 */
    @Throws(IOException::class)
    fun resolve(id: String): Track {
        return TrackLoader(PublicHttp.Client(null)).load(SpotifyLink.Track(id))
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
internal class TrackLoader(private val source: TrackSource) : SpotifyLoader<SpotifyLink.Track, Track> {
    /** 校验歌曲身份，再查找标题、艺人和封面。任何必需字段缺失都不能用上一首歌补齐。 */
    override fun load(link: SpotifyLink.Track): Track {
        val page = SharePage(source.readPage(link.id), link)
        val artist = page.artistFromTags()
        if (artist.isBlank() || artist.length > 1024) throw IOException(TextKey.TRACK_ARTIST.id)
        return Track(link.id, page.title, artist, source.readCover(page.coverUrl))
    }
}
