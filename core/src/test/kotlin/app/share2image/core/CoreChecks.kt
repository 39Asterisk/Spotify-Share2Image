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

/** 验证一段操作确实抛出了预期的异常，防止把其他错误误当作测试通过。 */
private inline fun <reified T : Throwable> rejects(block: () -> Unit) {
    val failure = runCatching(block).exceptionOrNull()
    check(failure is T) { "应抛出 ${T::class.java.simpleName}，实际为 $failure" }
}

/** 正常分享、地区前缀和无效地址都必须走同一个解析入口。 */
private fun checkAddresses() {
    val valid = listOf(
        ADDRESS, "$ADDRESS/", "$ADDRESS?si=abc&src=link&sci=spotify%3Acard-config%3A123",
        "来听听这首歌 $ADDRESS。", ADDRESS.replace("/track", "/intl-zh/track")
    )
    valid.forEach { check(Spotify.parse(it) == SONG) }
    val invalid = listOf(
        "", "spotify:track:$SONG", "$ADDRESS $ADDRESS", ADDRESS.dropLast(1),
        ADDRESS.replace("/track", "/artist"), ADDRESS.replace("https:", "http:"),
        ADDRESS.replace(".com", ".com.example.org"), ADDRESS.replace(".com", ".com:999"),
        ADDRESS.replace("open.", "name@open."), "$ADDRESS/extra", "not$ADDRESS", "http://example.org/$ADDRESS"
    )
    invalid.forEach { rejects<IllegalArgumentException> { Spotify.parse(it) } }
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
    val track = TrackLoader(FakeSource(html)).load(SONG)
    check(track.title == "A & B" && track.artist == "甲, 乙")
    val fallback = html.replace("music:musician_description", "unrelated")
    check(TrackLoader(FakeSource(fallback)).load(SONG).artist == "乐队")
    val invalidPages = listOf(
        "", html.replace(SONG, SONG.reversed()), html.replace("i.scdn.co", "example.com"),
        html.replace("og:title", "missing"), html.replace("og:image", "missing"),
        html.replace("https://i.scdn.co", "http://i.scdn.co"),
        html.replace("i.scdn.co", "i.scdn.co.example.org"),
        html.replace("甲", "甲".repeat(1025))
    )
    for (wrong in invalidPages) {
        rejects<IOException> { TrackLoader(FakeSource(wrong)).load(SONG) }
    }
}

/** 模拟跨块截断、响应过大、超时和取消，不需要真的等待服务器超时。 */
private fun checkReads() {
    val split = " ".repeat(8190) + "</head>" + "无需读取的正文"
    val head = PublicHttp.readLimited(split.byteInputStream(), true, System.nanoTime())
    check(String(head, Charsets.UTF_8).endsWith("</head>"))
    // HTML 结束标签刚好压线时可接受，多一个字节就必须拒绝。
    val atLimit = " ".repeat(1024 * 1024 - 7) + "</head>"
    check(PublicHttp.readLimited(atLimit.byteInputStream(), true, System.nanoTime()).size == atLimit.length)
    rejects<IOException> { PublicHttp.readLimited((" " + atLimit).byteInputStream(), true, System.nanoTime()) }
    rejects<IOException> { PublicHttp.readLimited(ByteArrayInputStream(ByteArray(1024 * 1024 + 1)), true, System.nanoTime()) }
    rejects<IOException> { PublicHttp.readLimited("".byteInputStream(), false, System.nanoTime()) }
    rejects<SocketTimeoutException> {
        PublicHttp.readLimited("abc".byteInputStream(), false, System.nanoTime() - 60_000_000_000L)
    }
    try {
        Thread.currentThread().interrupt()
        rejects<InterruptedIOException> {
            PublicHttp.readLimited("abc".byteInputStream(), false, System.nanoTime())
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

/** 联网测试独立于离线测试，验证两个不同的真实歌曲和封面均可解析，避免误用固定数据。 */
private fun checkOnline() {
    val examples = mapOf(SONG to "Adele", "4cOdK2wGLETKBW3PvgPWqT" to "Rick Astley")
    for ((id, artist) in examples) {
        val track = Spotify.resolve(id)
        val cover = ImageIO.read(track.cover.inputStream())
        check(track.artist.contains(artist) && cover.width > 0 && cover.width == cover.height)
        println("真实链接通过：${track.title} / ${track.artist}，封面 ${cover.width}×${cover.height}")
    }
}

/** 直接运行时只测离线规则。传 --online 会继续访问真实链接。 */
fun main(args: Array<String>) {
    checkAddresses()
    checkMetadata()
    checkReads()
    checkPalette()
    println("离线解析、输入边界、分享信息和取色测试通过。")
    args.firstOrNull { it != "--online" }?.let(::checkReference)
    if ("--online" in args) checkOnline()
}
