package app.share2image.core

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.InterruptedIOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.URI
import java.net.URISyntaxException
import java.net.UnknownHostException
import java.util.zip.GZIPInputStream
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLException

/** 只访问固定的分享页和图片域名。这里不接收用户提供的任意下载地址，也不使用账号或 Cookie。 */
internal object PublicHttp : TrackSource {
    private const val PAGE_LIMIT = 1024 * 1024
    private const val COVER_LIMIT = 8 * 1024 * 1024
    private const val CONNECT_MS = 8_000
    private const val READ_MS = 12_000
    private const val TOTAL_NS = 25_000_000_000L
    private val headEnd = "</head>".toByteArray(Charsets.US_ASCII)
    // 图片开头有固定的标记字节，先比对它们，实际尺寸和像素再由各端的解码器检查。
    private val jpegHeader = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte())
    private val pngHeader = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 13, 10, 26, 10)

    /** 从 ID 构造规范地址，不转发用户分享链接的跟踪参数。只读公开的 HTML 头部。 */
    override fun readPage(id: String): String {
        val url = URI("https://open.spotify.com/track/$id")
        return String(download(url, page = true), Charsets.UTF_8)
    }

    /** 在图片解码之前检查文件头，避免把错误页面当成一张有效图片。 */
    override fun readCover(url: URI): ByteArray {
        val data = download(coverUri(url.toString()), page = false)
        if (!data.hasHeader(jpegHeader) && !data.hasHeader(pngHeader)) {
            throw IOException("封面不是受支持的 JPEG 或 PNG 图片。")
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
            throw IOException("专辑封面地址格式无效。", error)
        }
        val host = url.host?.lowercase().orEmpty()
        val trusted = host == "i.scdn.co" || host.endsWith(".spotifycdn.com") ||
            host == "image.spotify.com" || host == "image-cdn.spotifycdn.com"
        if (!trusted || !url.scheme.equals("https", true) || url.rawUserInfo != null ||
            (url.port != -1 && url.port != 443)) {
            throw IOException("分享页给出的封面地址不在受信任的图片域名内。")
        }
        return url
    }

    /** 将网络异常翻译为简明的操作提示。最多跟随两次受控跳转，避免陷入循环。 */
    private fun download(initial: URI, page: Boolean): ByteArray {
        val start = System.nanoTime()
        val kind = if (page) "歌曲信息" else "专辑封面"
        var current = initial
        try {
            repeat(3) {
                checkActive(start)
                val connection = open(current, page)
                try {
                    val code = connection.responseCode
                    if (code in listOf(301, 302, 303, 307, 308)) {
                        current = redirect(initial, current, connection.getHeaderField("Location"), page)
                    } else {
                        if (code != 200) throw httpError(code, kind)
                        return readBody(connection, page, start)
                    }
                } finally {
                    connection.disconnect()
                }
            }
            throw IOException("获取$kind 时跳转次数过多。")
        } catch (error: UnknownHostException) {
            throw IOException("无法解析$kind 的服务器地址，请检查网络或 DNS。", error)
        } catch (error: SocketTimeoutException) {
            throw IOException("获取$kind 超时，请检查网络后重试。", error)
        } catch (error: ConnectException) {
            throw IOException("无法连接到$kind 服务器，请检查网络后重试。", error)
        } catch (error: SSLException) {
            throw IOException("无法验证$kind 服务器的安全连接，请检查系统时间和网络。", error)
        }
    }

    /** 连接超时与读取超时分别设置，既避免连不上服务器，又避免传输中途一直等待。 */
    private fun open(uri: URI, page: Boolean): HttpsURLConnection {
        val connection = uri.toURL().openConnection() as HttpsURLConnection
        return connection.apply {
            connectTimeout = CONNECT_MS
            readTimeout = READ_MS
            instanceFollowRedirects = false
            useCaches = false
            setRequestProperty("User-Agent", "Share2Image/0.1 (song card preview)")
            setRequestProperty("Accept", if (page) "text/html" else "image/jpeg,image/png")
            setRequestProperty("Accept-Language", "en-US,en;q=0.8")
            setRequestProperty("Accept-Encoding", "gzip")
        }
    }

    /** 分享页只允许同一首歌的规范化跳转。图片跳转也要重新验证地址。 */
    private fun redirect(initial: URI, current: URI, location: String?, page: Boolean): URI {
        if (location.isNullOrBlank()) throw IOException("服务器没有提供跳转地址。")
        try {
            val next = current.resolve(location)
            if (!page) return coverUri(next.toString())
            if (next.host != initial.host || next.scheme != initial.scheme ||
                Spotify.parse(next.toString()) != initial.path.substringAfterLast('/')) {
                throw IOException("歌曲分享页发生意外跳转，请确认链接有效。")
            }
            return next
        } catch (error: IllegalArgumentException) {
            throw IOException("歌曲无法直接访问，请检查分享地址或所在地的可用性。", error)
        }
    }

    /** 对常见错误给出不同提示。限流时不自动连续重试。 */
    private fun httpError(status: Int, kind: String): IOException = IOException(when (status) {
        401, 403, 451 -> "$kind 暂时无法公开访问（HTTP $status）。"
        404, 410 -> "找不到$kind，请检查歌曲链接（HTTP $status）。"
        429 -> "请求过于频繁，请稍后重试（HTTP 429）。"
        else -> "获取$kind 失败（HTTP $status），请稍后重试。"
    })

    /** 对解压后的数据应用大小限制，不能只相信响应头里的文件大小。 */
    private fun readBody(connection: HttpsURLConnection, page: Boolean, start: Long): ByteArray {
        val raw = connection.inputStream
        return raw.use {
            val decoded = if (connection.contentEncoding.equals("gzip", true)) GZIPInputStream(raw) else raw
            decoded.use { readLimited(it, page, start) }
        }
    }

    /** 分块读取，HTML 到达头部结束标签即停止。图片超过限制时直接失败，不能保存截断文件。 */
    internal fun readLimited(input: InputStream, page: Boolean, start: Long): ByteArray {
        val limit = if (page) PAGE_LIMIT else COVER_LIMIT
        val output = ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        var matched = 0
        while (true) {
            checkActive(start)
            // 达到上限时只多读一个字节来区分刚好读完和超限，结束标签也不能越过上限。
            val remaining = limit - output.size()
            val count = input.read(buffer, 0, minOf(buffer.size, remaining + 1))
            if (count == -1) break
            if (page) {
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
            if (count > remaining) throw IOException("服务器返回的数据过大，已停止读取。")
            output.write(buffer, 0, count)
        }
        if (output.size() == 0) throw IOException("服务器没有返回内容。")
        return output.toByteArray()
    }

    /** 同时限制总耗时并响应线程取消，让切歌和关闭窗口不会继续无意义地读取数据。 */
    private fun checkActive(start: Long) {
        if (Thread.currentThread().isInterrupted) throw InterruptedIOException("已取消读取。")
        if (System.nanoTime() - start > TOTAL_NS) throw SocketTimeoutException()
    }
}
