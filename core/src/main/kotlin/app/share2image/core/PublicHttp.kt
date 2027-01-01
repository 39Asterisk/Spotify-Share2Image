package app.share2image.core

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.InterruptedIOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.URI
import java.net.Proxy
import java.net.URISyntaxException
import java.net.UnknownHostException
import java.util.zip.GZIPInputStream
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLException

/** 限制解压后的大小。单曲只需网页头部，专辑和歌单要额外读取有大小上限的正文。 */
internal enum class Payload(val isPage: Boolean, val limit: Int) {
    TRACK_HEAD(true, 1024 * 1024),
    COLLECTION(true, 2 * 1024 * 1024),
    COVER(false, 8 * 1024 * 1024),
    THUMBNAIL(false, 1024 * 1024)
}

/** 只访问固定的分享页和图片域名。这里不接收用户提供的任意下载地址，也不使用账号或 Cookie。 */
internal object PublicHttp {
    private const val CONNECT_MS = 8_000
    private const val READ_MS = 12_000
    private const val TOTAL_NS = 25_000_000_000L
    private val headEnd = "</head>".toByteArray(Charsets.US_ASCII)
    // 图片开头有固定的标记字节，先比对它们，实际尺寸和像素再由各端的解码器检查。
    private val jpegHeader = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte())
    private val pngHeader = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 13, 10, 26, 10)

    /** 一次加载中的页面、重定向和所有图片共用同一份代理设置。 */
    class Client(private val proxy: Proxy?) : TrackSource, CollectionSource {
        /** 从 ID 构造规范地址，不转发用户分享链接的跟踪参数。只读公开的 HTML 头部。 */
        override fun readPage(id: String): String {
            val url = URI(SpotifyLink.Track(id).url)
            return String(download(url, Payload.TRACK_HEAD, proxy), Charsets.UTF_8)
        }

        /** 专辑和歌单通过 Accept-Language 请求中文，直接访问规范网址，省去地区前缀跳转。 */
        override fun readCollection(link: SpotifyLink): String =
            String(download(URI(link.url), Payload.COLLECTION, proxy), Charsets.UTF_8)

        /** 读取需要用于成图和取色的主封面。 */
        override fun readCover(url: URI): ByteArray = readImage(url, Payload.COVER, proxy)

        /** 创建者头像和行封面仅用于列表，限制单张体积与等待时间。 */
        override fun readThumbnail(url: URI): ByteArray = readImage(url, Payload.THUMBNAIL, proxy)
    }

    /** 在图片解码之前检查文件头，避免把错误页面当成一张有效图片。 */
    private fun readImage(url: URI, kind: Payload, proxy: Proxy?): ByteArray {
        val data = download(coverUri(url.toString()), kind, proxy)
        if (!data.hasHeader(jpegHeader) && !data.hasHeader(pngHeader)) {
            throw IOException(TextKey.COVER_FORMAT.id)
        }
        return data
    }

    /** 先检查文件长度，再逐字节比较，避免读取太短的响应时发生越界。 */
    private fun ByteArray.hasHeader(header: ByteArray): Boolean =
        size >= header.size && header.indices.all { this[it] == header[it] }

    /** 将服务器返回的封面地址限制在 Spotify 的图片域名下，包括每一次重定向。 */
    fun coverUri(raw: String): URI {
        val url = try {
            URI(raw)
        } catch (error: URISyntaxException) {
            throw IOException(TextKey.IMAGE_URL.id, error)
        }
        val host = url.host?.lowercase().orEmpty()
        val trusted = host == "i.scdn.co" || host == "mosaic.scdn.co" ||
            host.endsWith(".spotifycdn.com") || host == "image.spotify.com"
        if (!trusted || !url.scheme.equals("https", true) || url.rawUserInfo != null ||
            (url.port != -1 && url.port != 443)) {
            throw IOException(TextKey.IMAGE_DOMAIN.id)
        }
        return url
    }

    /** 将网络异常翻译为简明的操作提示。最多跟随两次受控跳转，避免陷入循环。 */
    private fun download(initial: URI, payload: Payload, proxy: Proxy?): ByteArray {
        val start = System.nanoTime()
        val page = payload.isPage
        var current = initial
        try {
            repeat(3) {
                checkActive(start)
                val connection = open(current, payload, proxy)
                var reusable = false
                try {
                    val code = connection.responseCode
                    if (code in listOf(301, 302, 303, 307, 308)) {
                        current = redirect(initial, current, connection.getHeaderField("Location"), payload.isPage)
                    } else {
                        if (code != 200) throw httpError(code, page)
                        val bytes = readBody(connection, payload, start)
                        // 已读完并关闭的响应交给系统复用连接。单曲可能仅读了头部，和错误、跳转一样主动断开。
                        reusable = payload != Payload.TRACK_HEAD
                        return bytes
                    }
                } finally {
                    if (!reusable) connection.disconnect()
                }
            }
            throw IOException((if (page) TextKey.PAGE_REDIRECTS else TextKey.IMAGE_REDIRECTS).id)
        } catch (error: UnknownHostException) {
            if (proxy != null) throw IOException(TextKey.PROXY_DNS.id, error)
            throw IOException((if (page) TextKey.PAGE_DNS else TextKey.IMAGE_DNS).id, error)
        } catch (error: SocketTimeoutException) {
            throw IOException((if (page) TextKey.PAGE_TIMEOUT else TextKey.IMAGE_TIMEOUT).id, error)
        } catch (error: ConnectException) {
            if (proxy != null) throw IOException(TextKey.PROXY_CONNECTION.id, error)
            throw IOException((if (page) TextKey.PAGE_CONNECT else TextKey.IMAGE_CONNECT).id, error)
        } catch (error: SSLException) {
            throw IOException((if (page) TextKey.PAGE_TLS else TextKey.IMAGE_TLS).id, error)
        }
    }

    /** 连接超时与读取超时分别设置，既避免连不上服务器，又避免传输中途一直等待。 */
    private fun open(uri: URI, payload: Payload, proxy: Proxy?): HttpsURLConnection {
        val url = uri.toURL()
        val connection = (if (proxy == null) url.openConnection() else url.openConnection(proxy)) as HttpsURLConnection
        return connection.apply {
            connectTimeout = if (payload == Payload.THUMBNAIL) 4000 else CONNECT_MS
            readTimeout = if (payload == Payload.THUMBNAIL) 5000 else READ_MS
            instanceFollowRedirects = false
            useCaches = false
            setRequestProperty("User-Agent", "Share2Image/${ProjectInfo.version} (share card preview)")
            setRequestProperty("Accept", if (payload.isPage) "text/html" else "image/jpeg,image/png")
            setRequestProperty("Accept-Language", if (payload == Payload.COLLECTION) "zh-CN,zh;q=0.9,en;q=0.5" else "en-US,en;q=0.8")
            setRequestProperty("Accept-Encoding", "gzip")
        }
    }

    /** 分享页跳转必须保持资源种类与 ID 一致，图片跳转也要重新验证域名。 */
    internal fun redirect(initial: URI, current: URI, location: String?, page: Boolean): URI {
        if (location.isNullOrBlank()) throw IOException(TextKey.REDIRECT_MISSING.id)
        try {
            val next = current.resolve(location)
            if (!page) return coverUri(next.toString())
            if (next.host != initial.host || next.scheme != initial.scheme ||
                Spotify.parseUrl(next.toString()).url != Spotify.parseUrl(initial.toString()).url) {
                throw IOException(TextKey.REDIRECT_INVALID.id)
            }
            return next
        } catch (error: IllegalArgumentException) {
            throw IOException(TextKey.REGION_UNAVAILABLE.id, error)
        }
    }

    /** 对常见错误给出不同提示。限流时不自动连续重试。 */
    private fun httpError(status: Int, page: Boolean): IOException = IOException(when (status) {
        401, 403, 451 -> (if (page) TextKey.HTTP_PAGE_PRIVATE else TextKey.HTTP_IMAGE_PRIVATE).withArgument(status)
        404, 410 -> (if (page) TextKey.HTTP_PAGE_MISSING else TextKey.HTTP_IMAGE_MISSING).withArgument(status)
        429 -> TextKey.HTTP_LIMIT.id
        else -> (if (page) TextKey.HTTP_PAGE_ERROR else TextKey.HTTP_IMAGE_ERROR).withArgument(status)
    })

    /** 对解压后的数据应用大小限制，不能只相信响应头里的文件大小。 */
    private fun readBody(connection: HttpsURLConnection, payload: Payload, start: Long): ByteArray {
        val raw = connection.inputStream
        return raw.use {
            val decoded = if (connection.contentEncoding.equals("gzip", true)) GZIPInputStream(raw, 8192) else raw
            decoded.use { readLimited(it, payload, start) }
        }
    }

    /** 仅单曲到达头部结束标签时停止。其他响应超过限制时直接失败，不能保存截断文件。 */
    internal fun readLimited(input: InputStream, payload: Payload, start: Long): ByteArray {
        val limit = payload.limit
        val output = ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        var matched = 0
        while (true) {
            checkActive(start)
            // 达到上限时只多读一个字节来区分刚好读完和超限，结束标签也不能越过上限。
            val remaining = limit - output.size()
            val count = input.read(buffer, 0, minOf(buffer.size, remaining + 1))
            // 最后一次阻塞读取也可能超时或被取消。检查后才能把 EOF 和 </head> 当作成功。
            checkActive(start)
            if (count == -1) break
            if (count == 0) throw IOException(TextKey.RESPONSE_EMPTY.id)
            if (payload == Payload.TRACK_HEAD) {
                // matched 跨分块保留，避免结束标签刚好分成两次读取时被漏掉。
                for (index in 0 until minOf(count, remaining)) {
                    val b = buffer[index]
                    matched = when {
                        b == headEnd[matched] -> matched + 1
                        b == headEnd[0] -> 1
                        else -> 0
                    }
                    if (matched == headEnd.size) {
                        output.write(buffer, 0, index + 1)
                        return output.toByteArray()
                    }
                }
            }
            if (count > remaining) throw IOException(TextKey.RESPONSE_SIZE.id)
            output.write(buffer, 0, count)
        }
        if (output.size() == 0) throw IOException(TextKey.RESPONSE_MISSING.id)
        return output.toByteArray()
    }

    /** 同时限制总耗时并响应线程取消，让切歌和关闭窗口不会继续无意义地读取数据。 */
    private fun checkActive(start: Long) {
        if (Thread.currentThread().isInterrupted) throw InterruptedIOException(TextKey.READ_CANCELLED.id)
        if (System.nanoTime() - start > TOTAL_NS) throw SocketTimeoutException()
    }
}
