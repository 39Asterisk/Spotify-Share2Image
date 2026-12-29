package app.share2image.core

import java.net.InetSocketAddress
import java.net.Proxy
import java.net.URI
import java.net.URISyntaxException

/** 空地址沿用系统配置。校验期间不解析域名，也不接受凭据或路径。 */
internal class HttpProxy private constructor(val address: String, val route: Proxy?) {
    companion object {
        /** 接受主机加端口或 HTTP 地址，统一保存为带协议的格式。 */
        fun parse(input: String): HttpProxy {
            val raw = input.trim()
            if (raw.isEmpty()) return HttpProxy("", null)
            val message = "请输入 HTTP 代理地址和端口"
            require(raw.length <= 512) { message }
            val uri = try {
                URI(if (raw.startsWith("http://", true)) raw else "http://$raw")
            } catch (_: URISyntaxException) {
                throw IllegalArgumentException(message)
            }
            val host = uri.host
            require(!host.isNullOrBlank() && uri.rawUserInfo == null && uri.rawPath in listOf("", "/") &&
                uri.rawQuery == null && uri.rawFragment == null && '%' !in host) { message }
            require(uri.port in 1..65535) { "代理端口必须是 1 到 65535 之间的整数" }
            val endpoint = InetSocketAddress.createUnresolved(host.removeSurrounding("[", "]"), uri.port)
            return HttpProxy("http://$host:${uri.port}", Proxy(Proxy.Type.HTTP, endpoint))
        }
    }
}
