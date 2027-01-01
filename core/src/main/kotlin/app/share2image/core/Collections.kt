package app.share2image.core

import org.jsoup.nodes.Element
import java.io.IOException
import java.io.InterruptedIOException
import java.net.URI
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

/** 主封面和可选缩略图的限制不同。测试可以替换整个下载过程，包括失败和缺图场景。 */
internal interface CollectionSource {
    /** 读取公开专辑或歌单的网页，保留正文中的标题、创建者和曲目。 */
    fun readCollection(link: SpotifyLink): String

    /** 下载通过域名检查的主封面。主封面缺失时无法生成任何版式。 */
    fun readCover(url: URI): ByteArray

    /** 读取列表中使用的小图。允许个别图片加载失败。 */
    fun readThumbnail(url: URI): ByteArray
}

/** 只从指定区域中读取艺人，避免把专辑曲目中的合作艺人误认成专辑作者。 */
private fun Element.artists(): String = select("a[href*=/artist/]").map { it.text().trim() }
    .filter { it.isNotBlank() }.distinct().joinToString(", ")

/** 专辑只有竖版，标题下方显示专辑艺人，无需下载曲目或头像。 */
internal class AlbumLoader(private val source: CollectionSource) : SpotifyLoader<SpotifyLink.Album, ShareItem> {
    /** 以标题附近的艺人链接为准，页面缺少这一部分时再用分享标签。 */
    override fun load(link: SpotifyLink.Album): ShareItem {
        val page = SharePage(source.readCollection(link), link)
        val artist = page.document.selectFirst("h1")?.nextElementSibling()?.artists().orEmpty()
            .ifBlank { page.artistFromTags() }
        if (artist.isBlank() || artist.length > 1024) throw IOException(TextKey.ALBUM_ARTIST.id)
        return ShareItem(link, page.title, artist, source.readCover(page.coverUrl))
    }
}

/** 歌单只使用公开可见的前四行，缺少曲目时仍然可以用歌单本身的封面和创建者导出。 */
internal class PlaylistLoader(
    private val source: CollectionSource,
    private val includeThumbnails: Boolean = true
) : SpotifyLoader<SpotifyLink.Playlist, ShareItem> {
    private data class Row(val title: String, val artist: String, val image: URI?)

    /** 一次取齐两种版式共用的信息，后续切换版式只涉及本地合成。 */
    override fun load(link: SpotifyLink.Playlist): ShareItem {
        val page = SharePage(source.readCollection(link), link)
        val owner = page.document.selectFirst("[data-testid=entity-owner]")
        // 导航栏和推荐区也有用户链接，不能把它们当作本歌单的创建者。
        val name = owner?.selectFirst("a[href*=/user/]")?.text().orEmpty()
            .ifBlank { page.first("author", "music:creator_description") }
        // 用户自定义的歌单描述可以是任意文字，不能直接拿来当创建者昵称。
        val hasOwner = name.isNotBlank() && name.length <= 1000
        val subtitle = if (hasOwner) UiLanguage.CHINESE.format(TextKey.PLAYLIST_OWNER, name)
            else UiLanguage.CHINESE[TextKey.PLAYLIST_DEFAULT]
        val rows = rows(page)
        val avatar = if (hasOwner && rows.isNotEmpty()) owner?.thumbnail() else null
        val urls = if (includeThumbnails) (rows.mapNotNull { it.image } + listOfNotNull(avatar)).toSet() else emptySet()
        val (cover, pictures) = loadPictures(page.coverUrl, urls)
        val tracks = rows.map { PlaylistTrack(it.title, it.artist, pictures[it.image]) }
        return ShareItem(link, page.title, subtitle, cover, tracks, pictures[avatar])
    }

    /** 忽略播客和推荐区。若网页头部列出有序曲目，只匹配这些曲目，正文中缺行也不拿推荐曲补齐。 */
    private fun rows(page: SharePage): List<Row> {
        val declared = page.values("music:song")
        val ids = declared.asSequence().mapNotNull { trackId(it) }.take(ListGeometry.MAX_TRACKS).toList()
        // 已声明曲目但全部无法识别时，不能把页面上的其他歌曲当成歌单内容。
        if (declared.isNotEmpty() && ids.isEmpty()) return emptyList()
        val tracklist = page.document.selectFirst("[data-testid=playlist-tracklist]") ?: page.document
        val visible = tracklist.select("[data-testid=track-row], [data-testid=tracklist-row]")
            .mapNotNull { row ->
                val titleLink = row.selectFirst("a[href*=/track/]") ?: return@mapNotNull null
                val id = trackId(titleLink.attr("href")) ?: return@mapNotNull null
                val title = titleLink.text().ifBlank { row.attr("aria-label").trim() }
                val artist = row.artists()
                if (title.isBlank() || artist.isBlank() || title.length > 1024 || artist.length > 1024) return@mapNotNull null
                id to Row(title, artist, row.thumbnail())
            }
        if (ids.isEmpty()) return visible.take(ListGeometry.MAX_TRACKS).map { it.second }
        val byId = visible.toMap()
        return ids.mapNotNull { byId[it] }
    }

    /** 正文通常使用相对路径，分享标签则使用完整地址。这里只提取歌曲 ID，不跟随页面上的链接。 */
    private fun trackId(href: String): String? {
        val url = if (href.startsWith('/')) "https://open.spotify.com$href" else href
        return try {
            (Spotify.parseUrl(url) as? SpotifyLink.Track)?.id
        } catch (_: IllegalArgumentException) {
            null
        }
    }

    /** 只允许来自受信域名的 HTTPS 缩略图。缺失或不可信时由绘图层使用占位符。 */
    private fun Element.thumbnail(): URI? {
        val url = selectFirst("img[src]")?.attr("src") ?: return null
        return try {
            PublicHttp.coverUri(url)
        } catch (_: IOException) {
            null
        }
    }

    /** 让小图与主封面同时下载。主图仍在调用线程读取，不会因小图排队而延迟，也能直接传回错误。 */
    private fun loadPictures(coverUrl: URI, urls: Set<URI>): Pair<ByteArray, Map<URI, ByteArray?>> {
        if (Thread.currentThread().isInterrupted) throw InterruptedIOException(TextKey.PLAYLIST_CANCELLED.id)
        if (urls.isEmpty()) return source.readCover(coverUrl) to emptyMap()
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(12)
        val jobs = (urls - coverUrl).associateWith { url ->
            workers.submit<ByteArray?> {
                if (deadline - System.nanoTime() <= 0) return@submit null
                try {
                    source.readThumbnail(url).takeIf { deadline - System.nanoTime() > 0 }
                } catch (_: IOException) {
                    null
                } catch (_: SecurityException) {
                    // 设备可能只限制了某张图片的访问权限，仍可保留这一行的歌名和艺人。
                    null
                }
            }
        }
        try {
            val cover = source.readCover(coverUrl)
            val pictures = urls.associateWith { url ->
                if (url == coverUrl) return@associateWith cover.takeIf { it.size <= Payload.THUMBNAIL.limit }
                // 所有小图共享同一个截止时间。即使第一张超时，后面已完成的小图仍然可用。
                try {
                    jobs.getValue(url).get(deadline - System.nanoTime(), TimeUnit.NANOSECONDS)
                } catch (_: TimeoutException) {
                    null
                }
            }
            return cover to pictures
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
            throw InterruptedIOException(TextKey.PLAYLIST_CANCELLED.id)
        } finally {
            // 主图失败、用户换歌或小图超时后，不再为旧歌单占用下载线程。
            jobs.values.forEach { it.cancel(true) }
        }
    }

    private companion object {
        // 所有歌单共用并发上限，快速换歌时不会为每一首歌创建新线程。守护线程不阻止 ssti 退出。
        val workers = Executors.newFixedThreadPool(3) { task ->
            Thread(task, "Share2Image-thumbnail").apply { isDaemon = true }
        }
    }
}
