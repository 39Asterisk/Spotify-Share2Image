package app.share2image.core

import org.jsoup.Jsoup
import java.io.IOException
import java.net.URI

/** 三类分享页共用的 HTML 头部。身份声明相互矛盾时停止加载，避免把其他资源画到用户的卡片上。 */
internal class SharePage(html: String, link: SpotifyLink) {
    val document = Jsoup.parse(html)
    private val tags = document.head().select("meta[content]").groupBy {
        it.attr("property").ifBlank { it.attr("name") }.lowercase()
    }
    val title: String
    val coverUrl: URI

    init {
        verifyIdentity(link)
        // 歌曲只下载网页头部。专辑和歌单优先取正文标题，避开分享标签中的宣传文案。
        val heading = if (link is SpotifyLink.Track) "" else document.selectFirst("h1")?.text().orEmpty()
        title = heading.ifBlank {
            val raw = first("og:title", "twitter:title")
            if (link is SpotifyLink.Album && raw.startsWith("Listen to ") && raw.endsWith(" | Spotify") &&
                raw.contains(" - Album by ")) {
                raw.removePrefix("Listen to ").substringBeforeLast(" - Album by ").trim()
            } else raw
        }
        if (title.isBlank() || title.length > 1024) throw IOException(TextKey.TITLE_MISSING.id)
        val image = first("og:image:secure_url", "og:image", "twitter:image")
        if (image.isBlank()) throw IOException(TextKey.NO_COVER.id)
        coverUrl = PublicHttp.coverUri(image)
    }

    /** 对照每一个规范地址和类型，不能只取第一项。旧版单曲页面可以没有身份标签。 */
    private fun verifyIdentity(link: SpotifyLink) {
        val canonical = document.head().select("link[rel=canonical][href]").map { it.attr("href").trim() }
        val addresses = (values("og:url") + canonical).filter { it.isNotEmpty() }.distinct()
        val types = values("og:type")
        val expected = when (link) {
            is SpotifyLink.Track -> "music.song"
            is SpotifyLink.Album -> "music.album"
            is SpotifyLink.Playlist -> "music.playlist"
        }
        if (link !is SpotifyLink.Track && addresses.isEmpty() && types.isEmpty()) {
            throw IOException(TextKey.PUBLIC_CONTENT.id)
        }
        val mismatch = try {
            addresses.any { Spotify.parseUrl(it).url != link.url }
        } catch (error: IllegalArgumentException) {
            throw IOException(TextKey.RESOURCE_URL.id, error)
        }
        if (mismatch || types.any { it != expected }) throw IOException(TextKey.PAGE_MISMATCH.id)
    }

    /** 保留网页给出的顺序和重复项。合作艺人可以去重，歌单中重复出现的歌曲应各占一行。 */
    fun values(key: String): List<String> = tags[key].orEmpty().map { it.attr("content").trim() }
        .filter { it.isNotBlank() }

    /** 按优先级选择分享标签，找不到时返回空串，留给调用处选择后备方案。 */
    fun first(vararg keys: String): String = keys.firstNotNullOfOrNull { values(it).firstOrNull() }.orEmpty()

    /** 仅歌曲和专辑使用此回退。歌单的描述可能由用户自由填写，不能据此推断创建者。 */
    fun artistFromTags(): String = values("music:musician_description").distinct().joinToString(", ").ifBlank {
        first("og:description", "twitter:description").substringBefore(" · ", "").trim()
    }
}
