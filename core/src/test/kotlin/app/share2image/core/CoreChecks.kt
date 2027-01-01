package app.share2image.core

import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException
import java.io.InterruptedIOException
import java.net.URI
import java.net.SocketTimeoutException
import javax.imageio.ImageIO

private const val SONG = "1c8gk2PeTE04A1pIDH9YMk"
private const val ADDRESS = "https://open.spotify.com/track/$SONG"

/** 核对发布名称与小写标签，返回 jpackage 和安装器文件版本共用的三段数字。 */
private fun checkReleaseVersion(name: String, tag: String): String {
    val match = Regex("""v(\d+\.\d+\.\d+)-(?:Release|beta\.[1-9]\d*)""").matchEntire(name)
        ?: error("发布名称应为 vX.Y.Z-Release 或 vX.Y.Z-beta.N，实际为 $name。")
    check(tag == name.lowercase()) { "Git 标签 $tag 与发布名称 $name 不一致。" }
    return match.groupValues[1]
}

/** 核对设置里的公开链接。发布时还要让界面、GitHub 标签和安装包的版本保持一致。 */
private fun checkProjectInfo() {
    check(checkReleaseVersion("v1.0.0-beta.2", "v1.0.0-beta.2") == "1.0.0")
    check(checkReleaseVersion("v1.0.1-beta.1", "v1.0.1-beta.1") == "1.0.1")
    check(checkReleaseVersion("v1.0.1-Release", "v1.0.1-release") == "1.0.1")
    rejects<IllegalStateException> { checkReleaseVersion("v1.0.1", "v1.0.1-beta.1") }
    rejects<IllegalStateException> { checkReleaseVersion("v1.0.1-Release", "v1.0.1-Release") }
    rejects<IllegalStateException> { checkReleaseVersion("v1.0.1-beta.1", "v1.0.1-beta.2") }

    val repo = "39Asterisk/Spotify-Share2Image"
    val home = "https://github.com/$repo"
    val tag = ProjectInfo.TAG
    val numeric = checkReleaseVersion(ProjectInfo.RELEASE_NAME, tag)
    check(ProjectInfo.links == listOf(
        ProjectLink(TextKey.REPOSITORY, repo, home),
        ProjectLink(TextKey.AUTHOR, "39Asterisk", "https://github.com/39Asterisk"),
        ProjectLink(TextKey.LICENSE, "AGPL-3.0", "$home/blob/$tag/LICENSE"),
        ProjectLink(TextKey.VERSION, ProjectInfo.RELEASE_NAME, "$home/releases/tag/$tag")
    ))
    if (System.getenv("GITHUB_REF_TYPE") == "tag") {
        check(System.getenv("GITHUB_REF_NAME") == tag) { "设置中的版本与 GitHub 标签不一致。" }
    }
    val root = System.getProperty("share2image.root") ?: return
    val version = ProjectInfo.version
    check(File(root, "android/build.gradle").readText().contains("versionName = '$version'"))
    check(File(root, "windows/build.ps1").readText().contains("'--app-version', '$numeric'"))
    val installer = File(root, "installer/Share2Image.iss").readLines()
    check("AppVersion=$version" in installer)
    check("VersionInfoVersion=$numeric.0" in installer)
    check("VersionInfoProductVersion=$numeric.0" in installer)
}

/** 验证一段操作确实抛出了预期的异常，防止把其他错误误当作测试通过。 */
internal inline fun <reified T : Throwable> rejects(block: () -> Unit) {
    val failure = runCatching(block).exceptionOrNull()
    check(failure is T) { "应抛出 ${T::class.java.simpleName}，实际为 $failure" }
}

/** 正常分享、地区前缀和无效地址都必须走同一个解析入口。 */
private fun checkAddresses() {
    // 完整粘贴和等长替换直接加载。在网址中间或末尾逐字编辑仍需防抖。
    check(!Spotify.shouldDebounce("", ADDRESS))
    check(!Spotify.shouldDebounce(ADDRESS, ADDRESS.replace(SONG, SONG.reversed())))
    check(Spotify.shouldDebounce(ADDRESS.dropLast(1), ADDRESS))
    check(Spotify.shouldDebounce(ADDRESS.replace("track", "traack"), ADDRESS))
    check(Spotify.shouldDebounce(ADDRESS.replace("PeTE", "PeXE"), ADDRESS))
    val valid = listOf(
        ADDRESS, "$ADDRESS/", "$ADDRESS?si=abc&src=link&sci=spotify%3Acard-config%3A123",
        "来听听这首歌 $ADDRESS。", "分享$ADDRESS", ADDRESS.replace("/track", "/intl-zh/track"),
        "$ADDRESS?si=abc,def", "分享（$ADDRESS?si=a，）", "$ADDRESS?si=a&src=https%3A%2F%2Fexample.org"
    )
    valid.forEach { check(Spotify.parse(it) == SONG) }
    val invalid = listOf(
        "", "spotify:track:$SONG", "$ADDRESS $ADDRESS", ADDRESS.dropLast(1),
        ADDRESS.replace("/track", "/artist"), ADDRESS.replace("https:", "http:"),
        ADDRESS.replace(".com", ".com.example.org"), ADDRESS.replace(".com", ".com:999"),
        ADDRESS.replace("open.", "name@open."), "$ADDRESS/extra", "not$ADDRESS", "http://example.org/$ADDRESS"
    )
    invalid.forEach { rejects<IllegalArgumentException> { Spotify.parse(it) } }

    // 第一个网址的查询或片段可能把后面的网址整个吞掉。分隔符两边都没有空格时也必须拒绝。
    val second = "https://open.spotify.com/track/4cOdK2wGLETKBW3PvgPWqT?si=two"
    for (separator in listOf("", ",", "，", "、", ";", "；", "\n")) {
        rejects<IllegalArgumentException> { Spotify.parse("$ADDRESS?si=one$separator$second") }
        rejects<IllegalArgumentException> { Spotify.parse("$ADDRESS#one$separator$ADDRESS") }
        rejects<IllegalArgumentException> { Spotify.parseLink("$ADDRESS?si=one$separator$second") }
    }
    rejects<IllegalArgumentException> { Spotify.parseLink("http://other.example/?next=$ADDRESS") }
    for (url in listOf("分享 $ADDRESS", "$ADDRESS。", "$ADDRESS>其他", "$ADDRESS?si=one$second", "$ADDRESS#http://x")) {
        rejects<IllegalArgumentException> { Spotify.parseUrl(url) }
    }
    check(Spotify.parseUrl("$ADDRESS?next=https%3A%2F%2Fexample.org").url == ADDRESS)
}

/** 同一 ID 可以指向三种资源。旧版单曲专用函数仍需拒绝非歌曲，通用解析则保留资源种类。 */
private fun checkResourceLinks() {
    val track = Spotify.parseLink("$ADDRESS?si=one")
    check(track is SpotifyLink.Track && track.id == SONG && track.url == ADDRESS)
    val album = Spotify.parseLink("听专辑 https://open.spotify.com/intl-zh/album/$SONG/?si=abc。")
    val playlist = Spotify.parseLink("https://open.spotify.com/playlist/$SONG#share")
    check(album is SpotifyLink.Album && album.id == SONG && album.url == "https://open.spotify.com/album/$SONG")
    check(playlist is SpotifyLink.Playlist && playlist.id == SONG && playlist.url == "https://open.spotify.com/playlist/$SONG")
    for (link in listOf(album, playlist)) {
        rejects<IllegalArgumentException> { Spotify.parse(link.url) }
        rejects<IllegalArgumentException> { Spotify.parseLink(link.url.dropLast(1)) }
        rejects<IllegalArgumentException> { Spotify.parseLink(link.url.replace(".com/", ".com.example.org/")) }
        rejects<IllegalArgumentException> { Spotify.parseLink(link.url + "/extra") }
        rejects<IllegalArgumentException> { Spotify.parseLink("$ADDRESS?si=x，" + link.url) }
    }
    rejects<IllegalArgumentException> { Spotify.parseLink(ADDRESS.replace("/track", "/artist")) }
    rejects<IllegalArgumentException> { SpotifyLink.Playlist("../track/$SONG") }
    rejects<IllegalArgumentException> { Spotify.resolve(SONG.dropLast(1)) }
}

/** 不联网的模拟来源。通过返回不同标签，检查改版、缺失字段和合作艺人。 */
private class FakeSource(private val page: String) : TrackSource {
    /** 将测试传入的网页交给正式解析器。 */
    override fun readPage(id: String) = page

    /** 这里只关心请求的地址是否正确，故使用小字节数组代替图片。 */
    override fun readCover(url: URI): ByteArray {
        check(url.host == "i.scdn.co")
        return byteArrayOf(1)
    }
}

/** HTML 属性顺序、特殊字符、空字段及禁止的图片地址均应正确处理。 */
private fun checkMetadata() {
    val html = """
        <meta content='A &amp; B' property='og:title'>
        <meta property='og:url' content='$ADDRESS'>
        <meta property='og:image' content='https://i.scdn.co/image/picture'>
        <meta name='music:musician_description' content='甲'>
        <meta name='music:musician_description' content='乙'>
        <meta property='og:description' content='乐队 · 专辑 · Song'>
    """.trimIndent()
    val link = SpotifyLink.Track(SONG)
    val loader: SpotifyLoader<SpotifyLink.Track, Track> = TrackLoader(FakeSource(html))
    val track = loader.load(link)
    check(track.title == "A & B" && track.artist == "甲, 乙")
    val fallback = html.replace("music:musician_description", "unrelated")
    check(TrackLoader(FakeSource(fallback)).load(link).artist == "乐队")
    // 地址的地区前缀和分享参数允许不同，但每条声明都必须指向同一个对象。
    val canonical = """<link rel="canonical" href="${ADDRESS.replace("/track", "/intl-zh/track")}?si=x">"""
    val same = html + canonical + """<meta property="og:type" content="music.song">"""
    check(TrackLoader(FakeSource(same)).load(link).id == SONG)
    val wrong = canonical.replace("/track/", "/album/")
    val invalidPages = listOf(
        html + wrong, html.replace("og:url", "missing") + wrong,
        html + """<meta property="og:url" content="$ADDRESS/extra">""",
        same + """<meta property="og:type" content="music.playlist">""",
        html.replace(ADDRESS, "分享 $ADDRESS"),
        "", html.replace(SONG, SONG.reversed()), html.replace("i.scdn.co", "example.com"),
        html.replace("og:title", "missing"), html.replace("og:image", "missing"),
        html.replace("https://i.scdn.co", "http://i.scdn.co"),
        html.replace("i.scdn.co", "i.scdn.co.example.org"),
        html.replace("甲", "甲".repeat(1025)),
        html.replace("/track/", "/album/"), html.replace("/track/", "/playlist/")
    )
    for (wrong in invalidPages) {
        rejects<IOException> { TrackLoader(FakeSource(wrong)).load(link) }
    }
}

/** 在最后一次读取返回时模拟用户取消，确保结束标签和文件末尾都不会绕过中断检查。 */
private fun checkInterruptedRead(payload: Payload) {
    val stream = object : ByteArrayInputStream("内容</head>".toByteArray()) {
        /** 单曲读到头部即可完成，其他资源只有读到 EOF 才会结束。 */
        override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
            val count = super.read(buffer, offset, length)
            if (payload == Payload.TRACK_HEAD || count == -1) Thread.currentThread().interrupt()
            return count
        }
    }
    try {
        rejects<InterruptedIOException> { PublicHttp.readLimited(stream, payload, System.nanoTime()) }
    } finally {
        Thread.interrupted()
    }
}

/** 模拟跨块截断、响应过大、超时和取消，不需要真的等待服务器超时。 */
private fun checkReads() {
    checkInterruptedRead(Payload.COVER)
    checkInterruptedRead(Payload.TRACK_HEAD)
    val split = " ".repeat(8190) + "</head>" + "无需读取的正文"
    val head = PublicHttp.readLimited(split.byteInputStream(), Payload.TRACK_HEAD, System.nanoTime())
    check(String(head, Charsets.UTF_8).endsWith("</head>"))
    // HTML 结束标签刚好压线时可接受，多一个字节就必须拒绝。
    val atLimit = " ".repeat(1024 * 1024 - 7) + "</head>"
    check(PublicHttp.readLimited(atLimit.byteInputStream(), Payload.TRACK_HEAD, System.nanoTime()).size == atLimit.length)
    rejects<IOException> { PublicHttp.readLimited((" " + atLimit).byteInputStream(), Payload.TRACK_HEAD, System.nanoTime()) }
    rejects<IOException> { PublicHttp.readLimited(ByteArrayInputStream(ByteArray(1024 * 1024 + 1)), Payload.TRACK_HEAD, System.nanoTime()) }
    rejects<IOException> { PublicHttp.readLimited("".byteInputStream(), Payload.COVER, System.nanoTime()) }
    rejects<SocketTimeoutException> {
        PublicHttp.readLimited("abc".byteInputStream(), Payload.COVER, System.nanoTime() - 60_000_000_000L)
    }
    try {
        Thread.currentThread().interrupt()
        rejects<InterruptedIOException> {
            PublicHttp.readLimited("abc".byteInputStream(), Payload.COVER, System.nanoTime())
        }
    } finally {
        // 清除测试设置的中断标记，后续测试和实际网络请求才能正常运行。
        Thread.interrupted()
    }
}

/** 检查单色、透明、空采样回退、取色稳定性及推荐色数量上限。 */
private fun checkPalette() {
    val solid = IntArray(20) { -1 }
    check(Palette.extract(solid) == listOf(-1))
    rejects<IllegalArgumentException> { Palette.extract(IntArray(10)) }
    check(Palette.extract(intArrayOf(0, -1, -3)) == listOf(-2))
    val varied = IntArray(512 * 512) { (-1 shl 24) or ((it * 7919) and 0xFFFFFF) }
    val result = Palette.extract(varied)
    check(result.size == 6 && result == Palette.extract(varied))
    check(result.all { (it ushr 24) == 255 })
}

/** 用用户原始截图的封面区域复核色板，只在本地传入截图时启用。 */
private fun checkReference(path: String) {
    val image = ImageIO.read(File(path))
    val colors = Palette.extract(image.getRGB(44, 126, 288, 288, null, 0, 288))
    println("参考封面候选色：" + colors.joinToString { "#%06X".format(it and 0xFFFFFF) })
    check(colors.map { it and 0xFFFFFF } == listOf(0x4A4C4F, 0x1A1A1C, 0x67686B, 0x7C7C84, 0x828488, 0xA2A3A6))
}

/** 联网用例覆盖三种公开页面。歌单会更新，只检查曲目可见性、数量上限和封面，不固定曲名。 */
private fun checkOnline() {
    val examples = mapOf(SONG to "Adele", "4cOdK2wGLETKBW3PvgPWqT" to "Rick Astley")
    for ((id, artist) in examples) {
        val track = Spotify.resolve(id)
        val cover = ImageIO.read(track.cover.inputStream())
        check(track.artist.contains(artist) && cover.width > 0 && cover.width == cover.height)
        println("真实链接通过：${track.title} / ${track.artist}，封面 ${cover.width}×${cover.height}")
    }
    val album = Spotify.load(SpotifyLink.Album("7D2XQNI2pQylrjDB1jsB8J"))
    val playlist = Spotify.load(SpotifyLink.Playlist("37i9dQZF1DXcBWIGoYBM5M"))
    check(album.defaultLayout == CardLayout.COVER && album.subtitle.isNotBlank())
    check(playlist.defaultLayout == CardLayout.LIST && playlist.tracks.size in 1..4)
    for (item in listOf(album, playlist)) {
        check(ImageIO.read(item.cover.inputStream()) != null)
        println("真实${UiLanguage.CHINESE[item.link.label]}通过：${item.title} / ${item.subtitle}")
    }
}

/** 仅在回环地址模拟 HTTP 代理，收到 CONNECT 后立即拒绝，不访问外网。 */
private fun checkProxy() {
    check(HttpProxy.parse("  ").route == null)
    check(HttpProxy.parse(" HTTP://localhost:65535/ ").address == "http://localhost:65535")
    check(HttpProxy.parse("[::1]:1").address == "http://[::1]:1")
    for (bad in listOf("https://host:80", "socks5://host:80", "user:pass@host:80", "host",
        ":80", "host:0", "host:65536", "host:80/path", "host:80?q", "host:80#x", "host:abc")) {
        rejects<IllegalArgumentException> { HttpProxy.parse(bad) }
    }
    val local = java.net.InetAddress.getByName("127.0.0.1")
    java.net.ServerSocket(0, 1, local).use { server ->
        server.soTimeout = 5000
        val proxy = HttpProxy.parse("127.0.0.1:${server.localPort}")
        val request = java.util.concurrent.CompletableFuture.supplyAsync {
            server.accept().use { socket ->
                socket.soTimeout = 5000
                val reader = socket.getInputStream().bufferedReader()
                val first = reader.readLine()
                while (!reader.readLine().isNullOrEmpty()) Unit
                socket.getOutputStream().write("HTTP/1.1 403 Forbidden\r\nContent-Length: 0\r\n\r\n".toByteArray())
                first
            }
        }
        rejects<IOException> { Spotify.load(SpotifyLink.Track(SONG), proxy = proxy) }
        check(request.get().startsWith("CONNECT open.spotify.com:443 "))
    }
}

/** 检查运行时资源加载、动态参数和两种语言的提示。 */
private fun checkTranslations() {
    for (language in UiLanguage.entries) {
        for (key in TextKey.entries) check(language[key].isNotBlank()) { "$language/$key" }
    }
    val error = TextKey.HTTP_PAGE_MISSING.withArgument(404)
    check(UiLanguage.CHINESE.message(error).contains("找不到分享信息"))
    check(UiLanguage.ENGLISH.message(error).contains("HTTP 404"))
    check(UiLanguage.ENGLISH.message(TextKey.SETTINGS_DIRECTORY.withArgument("D:/音乐")) ==
        "The settings path is a directory. Check D:/音乐.")
    check(UiLanguage.ENGLISH[TextKey.LINK_PASTE] == "Paste link")
    check(UiLanguage.CHINESE[TextKey.LINK_PASTE] == "粘贴链接")
}

/** 直接运行时只测离线规则。传 --online 会继续访问真实链接。 */
fun main(args: Array<String>) {
    checkTranslations()
    checkProxy()
    checkProjectInfo()
    checkAddresses()
    checkResourceLinks()
    checkCollections()
    checkMetadata()
    checkReads()
    checkPalette()
    println("项目资料、版本、单曲、专辑、歌单、版式回退、图片域名、读取边界和取色测试通过。")
    args.firstOrNull { it != "--online" }?.let(::checkReference)
    if ("--online" in args) checkOnline()
}
