package app.share2image.core

import java.io.IOException
import java.io.InterruptedIOException
import java.net.URI
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** 模拟公开网页和图片。缩略图在多个线程下载，队列可以可靠记录请求次数。 */
private class CollectionFixture(private val html: String) : CollectionSource {
    val requests = ConcurrentLinkedQueue<String>()

    /** 直接使用测试页面，避免受地区或真实歌单顺序变化影响。 */
    override fun readCollection(link: SpotifyLink) = html

    /** 记录主封面请求，便于检查身份不符时是否在下载前停止。 */
    override fun readCover(url: URI): ByteArray {
        requests.add(url.path)
        return byteArrayOf(1)
    }

    /** 模拟图片已失效和设备拒绝访问两种情况，其余缩略图使用与主图不同的内容。 */
    override fun readThumbnail(url: URI): ByteArray {
        requests.add(url.path)
        if (url.path == "/lost") throw IOException("缩略图已失效")
        if (url.path == "/blocked") throw SecurityException("访问受限")
        return byteArrayOf(2)
    }
}

/** 构造一行公开歌单。图片、曲目链接和合作艺人都使用与实际页面相同的标签结构。 */
private fun row(id: String, title: String, image: String): String = """
    <div data-testid="track-row">
      <img src="$image"><a href="/track/$id"><span>$title</span></a>
      <a href="/artist/a">甲</a><a href="/artist/b">乙</a>
    </div>
"""

/** 检查公开页缺字段时的处理，不能把无关的用户名或推荐曲目填进歌单。 */
private fun checkPartialPlaylist(playlist: SpotifyLink.Playlist, header: String) {
    val unrelated = """<a href="/user/other">无关用户</a>"""
    val row = row(playlist.id, "示例曲目", "https://i.scdn.co/blocked")
    val missing = CollectionFixture(header + unrelated + row)
    val fallback = PlaylistLoader(missing).load(playlist)
    check(fallback.subtitle == "Spotify 歌单" && fallback.avatar == null)
    check(fallback.tracks.single().cover == null && missing.requests.contains("/blocked"))
    val author = """<meta name="music:creator_description" content="作者">"""
    val named = PlaylistLoader(CollectionFixture(header + author + unrelated + row)).load(playlist)
    check(named.subtitle == "作者 创建的歌单")
    val invalid = """<meta name="music:song" content="${playlist.url}">"""
    val ignored = CollectionFixture(header + invalid + row)
    check(PlaylistLoader(ignored).load(playlist).listUnavailable)
    check(ignored.requests.toList() == listOf("/collage"))
}

/** 用闩锁验证两种下载确实重叠。主封面失败时，正在等待的缩略图必须收到取消信号。 */
private fun checkParallelPictures(playlist: SpotifyLink.Playlist, header: String) {
    val started = CountDownLatch(1)
    val cancelled = CountDownLatch(1)
    val html = header + row(playlist.id, "曲目", "https://i.scdn.co/thumb")
    val abandoned = CollectionFixture(html)
    try {
        Thread.currentThread().interrupt()
        rejects<InterruptedIOException> { PlaylistLoader(abandoned).load(playlist) }
        check(abandoned.requests.isEmpty())
    } finally {
        Thread.interrupted()
    }
    val source = object : CollectionSource by CollectionFixture(html) {
        /** 缩略图已开始后才报告主图失败。串行加载会在此超时。 */
        override fun readCover(url: URI): ByteArray {
            check(started.await(5, TimeUnit.SECONDS))
            throw IOException("主封面失效")
        }

        /** 模拟慢速下载。只在实际收到中断时通知测试线程。 */
        override fun readThumbnail(url: URI): ByteArray {
            started.countDown()
            try {
                CountDownLatch(1).await(10, TimeUnit.SECONDS)
                error("主封面失败后仍在下载小图")
            } catch (_: InterruptedException) {
                cancelled.countDown()
                throw IOException("下载已取消")
            }
        }
    }
    rejects<IOException> { PlaylistLoader(source).load(playlist) }
    check(cancelled.await(5, TimeUnit.SECONDS))

    // 同一地址既是主图又是行封面时只读一次，但仍须遵守缩略图的字节上限。
    val sameUrl = header + row(playlist.id, "同图", "https://mosaic.scdn.co/collage")
    val shared = CollectionFixture(sameUrl)
    val item = PlaylistLoader(shared).load(playlist)
    check(item.tracks.single().cover === item.cover && shared.requests.toList() == listOf("/collage"))
    val large = object : CollectionSource by CollectionFixture(sameUrl) {
        /** 超过小图上限的图片仍可以正常作为主图使用。 */
        override fun readCover(url: URI) = ByteArray(Payload.THUMBNAIL.limit + 1)
    }
    check(PlaylistLoader(large).load(playlist).tracks.single().cover == null)
}

/** 检查专辑标题、歌单顺序、可选图片、缺失曲目、导出尺寸及网页身份。 */
internal fun checkCollections() {
    val id = "0123456789ABCDEFGHIJKL"
    val album = SpotifyLink.Album(id)
    val playlist = SpotifyLink.Playlist(id)
    val header = """
        <meta property="og:url" content="${album.url}">
        <meta property="og:type" content="music.album">
        <meta property="og:title" content="Listen to Test - Album by 乙 | Spotify">
        <meta property="og:image" content="https://i.scdn.co/image">
    """
    val albumPage = header + """
        <h1>测试 &amp; Album</h1><div><a href="/artist/1">甲</a><a href="/artist/2">乙</a></div>
    """
    val source = CollectionFixture(albumPage)
    val item = AlbumLoader(source).load(album)
    check(item.title == "测试 & Album" && item.subtitle == "甲, 乙")
    check(item.defaultLayout == CardLayout.COVER && !item.canList && !item.listUnavailable)
    check(source.requests.toList() == listOf("/image"))
    val onlyHead = header + """<meta property="music:musician_description" content="乙">"""
    val fallbackAlbum = AlbumLoader(CollectionFixture(onlyHead)).load(album)
    check(fallbackAlbum.title == "Test" && fallbackAlbum.subtitle == "乙")
    // 近黑色拼图改用封面中间色生成推荐底色，仍可手动选回原来的深色。其他资源不受影响。
    val colors = listOf(0xFF141414.toInt(), 0xFF6F7F97.toInt(), 0xFFE3DBC3.toInt())
    val choices = Palette.forResource(playlist, colors)
    check(choices.first() != colors.first() && choices[1] == colors.first() && choices.size <= 6)
    check(Palette.forResource(playlist, colors.take(1)) == colors.take(1))
    check(Palette.forResource(album, colors) == colors && Palette.forResource(SpotifyLink.Track(id), colors) == colors)
    val playlistHeader = """
        <meta property="og:url" content="${playlist.url}">
        <meta property="og:type" content="music.playlist">
        <meta property="og:title" content="歌单">
        <meta property="og:image" content="https://mosaic.scdn.co/collage">
    """
    val profile = """
        <div data-testid="entity-owner"><img src="https://i.scdn.co/avatar"><a href="/user/123">作者</a></div>
    """
    val ids = (1..5).map { it.toString().padStart(22, '0') }
    val ordered = ids.joinToString("") { """<meta name="music:song" content="https://open.spotify.com/track/$it">""" }
    val playlistPage = playlistHeader + ordered + profile +
        row(ids[1], "第二首", "https://i.scdn.co/lost") +
        row(ids[0], "第一首", "https://image-cdn-fa.spotifycdn.com/a") +
        row(ids[2], "第三首", "https://mosaic.scdn.co.example.org/b") +
        row(ids[3], "第四首", "https://image-cdn-fa.spotifycdn.com/a") +
        row(ids[4], "第五首", "https://i.scdn.co/unused")
    val songs = CollectionFixture(playlistPage)
    checkPartialPlaylist(playlist, playlistHeader)
    checkParallelPictures(playlist, playlistHeader)
    val coverSource = CollectionFixture(playlistPage)
    val coverOnly = PlaylistLoader(coverSource, includeThumbnails = false).load(playlist)
    check(coverOnly.avatar == null && coverOnly.tracks.all { it.cover == null })
    check(coverSource.requests.toList() == listOf("/collage"))
    val list = PlaylistLoader(songs).load(playlist)
    check(coverOnly.tracks.map { it.title } == list.tracks.map { it.title })
    check(list.title == "歌单" && list.subtitle == "作者 创建的歌单" && list.avatar != null)
    check(list.defaultLayout == CardLayout.LIST && list.canList && !list.listUnavailable)
    check(list.tracks.map { it.title } == listOf("第一首", "第二首", "第三首", "第四首"))
    check(list.tracks.all { it.artist == "甲, 乙" })
    check(list.tracks.map { it.cover != null } == listOf(true, false, false, true))
    check(songs.requests.sorted() == listOf("/a", "/avatar", "/collage", "/lost"))
    val short = PlaylistLoader(CollectionFixture(playlistHeader + row(id, "一首", ""))).load(playlist)
    check(short.tracks.single().title == "一首" && short.avatar == null)
    val empty = PlaylistLoader(CollectionFixture(playlistHeader + profile)).load(playlist)
    check(empty.listUnavailable && empty.defaultLayout == CardLayout.COVER && !empty.canList)
    val recommended = """<div data-testid="playlist-tracklist"></div>""" + row(id, "推荐曲目", "")
    check(PlaylistLoader(CollectionFixture(playlistHeader + recommended)).load(playlist).listUnavailable)
    // 同一首歌多次加入歌单时，行数按歌单计算，缩略图只下载一次。
    val twice = """<meta property="music:song" content="https://open.spotify.com/track/$id">""".repeat(2)
    val repeated = CollectionFixture(playlistHeader + twice + row(id, "重复", "https://i.scdn.co/twice"))
    check(PlaylistLoader(repeated).load(playlist).tracks.map { it.title } == listOf("重复", "重复"))
    check(repeated.requests.count { it == "/twice" } == 1)

    // 相同 ID 的专辑和歌单不能互相替换，无效封面或冒充域名在发起下载之前就应失败。
    for (bad in listOf(playlistPage.replace(playlist.url, album.url), playlistPage.replace("music.playlist", "music.album"),
        playlistHeader + """<link rel="canonical" href="${album.url}">""",
        playlistHeader + """<meta property="og:type" content="music.album">""",
        playlistHeader + """<meta property="og:url" content="${playlist.url.reversed()}">""",
        playlistHeader.replace("mosaic.scdn.co", "mosaic.scdn.co.example.org"), "<h1>需要登录</h1>")) {
        val fixture = CollectionFixture(bad)
        rejects<IOException> { PlaylistLoader(fixture).load(playlist) }
        check(fixture.requests.isEmpty())
    }
    checkCollectionLimits(album, playlist)
}

/** 独立核对每种导出尺寸、下载大小限制以及跳转前后的资源类型。 */
private fun checkCollectionLimits(album: SpotifyLink.Album, playlist: SpotifyLink.Playlist) {
    val id = playlist.id
    val square = CardLayout.LIST
    check(square.width(false) == 1080 && square.height(false) == 1080)
    check(square.width(true) == 1000 && square.height(true) == 1000)
    check(CardLayout.COVER.width(false) == 1080 && CardLayout.COVER.height(false) == 1920)
    check(CardLayout.COVER.width(true) == 954 && CardLayout.COVER.height(true) == 1296)
    val html = "头部</head>正文"
    check(PublicHttp.readLimited(html.byteInputStream(), Payload.COLLECTION, System.nanoTime()).decodeToString() == html)
    for (kind in listOf(Payload.THUMBNAIL, Payload.COLLECTION)) {
        rejects<IOException> { PublicHttp.readLimited(ByteArray(kind.limit + 1).inputStream(), kind, System.nanoTime()) }
    }
    val initial = URI(playlist.url)
    check(PublicHttp.redirect(initial, initial, "/intl-zh/playlist/$id", true).path.startsWith("/intl-zh/"))
    rejects<IOException> { PublicHttp.redirect(initial, initial, album.url, true) }
    rejects<IOException> { PublicHttp.redirect(initial, initial, "https://example.com/playlist/$id", true) }
}
