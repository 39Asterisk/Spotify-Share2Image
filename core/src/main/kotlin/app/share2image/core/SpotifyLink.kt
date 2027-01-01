package app.share2image.core

import java.io.IOException

/** 两端首次打开时展示同一条完整分享链接，联网时仍由解析器去掉分享参数。 */
internal const val FIRST_LAUNCH_LINK = "https://open.spotify.com/track/38mUTswfszVFQ952r89AP8?si=bc4bc19640ea4b77"

private val resourceId = Regex("[A-Za-z0-9]{22}")

/** 资源种类和 ID 一起标识分享对象。即使 ID 相同，歌曲、专辑和歌单也不能互相替代。 */
sealed class SpotifyLink(val id: String, path: String, val label: TextKey) {
    init {
        require(resourceId.matches(id)) { TextKey.URL_ID.id }
    }

    // 只保留固定域名、资源种类和原始大小写的 ID，不携带地区前缀、查询参数或片段。
    val url = "https://open.spotify.com/$path/$id"
    val fileTag = if (path == "track") "song" else path

    class Track(id: String) : SpotifyLink(id, "track", TextKey.TRACK)
    class Album(id: String) : SpotifyLink(id, "album", TextKey.ALBUM)
    class Playlist(id: String) : SpotifyLink(id, "playlist", TextKey.PLAYLIST)
}

/** 每个加载器只接收对应类型的链接。单曲保留原有结果，专辑和歌单直接返回分享卡内容。 */
fun interface SpotifyLoader<in L : SpotifyLink, out T> {
    /** 根据已校验的链接读取资源。实现可以阻塞，调用方应在后台执行并处理下载失败。 */
    @Throws(IOException::class)
    fun load(link: L): T
}
