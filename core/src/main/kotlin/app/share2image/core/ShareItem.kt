package app.share2image.core

/** 歌单中一行的内容。缩略图是可选项，网络失败不应改变曲目顺序。 */
data class PlaylistTrack(val title: String, val artist: String, val cover: ByteArray? = null)

/** 各端只需要展示用的数据和规范链接。已加载的封面与曲目可在切换版式时重复使用。 */
data class ShareItem(
    val link: SpotifyLink,
    val title: String,
    val subtitle: String,
    val cover: ByteArray,
    val tracks: List<PlaylistTrack> = emptyList(),
    val avatar: ByteArray? = null
) {
    val id: String get() = link.id
    val canList: Boolean get() = defaultLayout == CardLayout.LIST
    val listUnavailable: Boolean get() = link is SpotifyLink.Playlist && !canList
    val defaultLayout: CardLayout get() = layoutFor(link, hasRows = tracks.isNotEmpty())
}

/** 三个入口使用同一版式规则。歌单加载中先允许选择列表，加载完成后没有曲目则只能使用封面。 */
internal fun layoutFor(resource: SpotifyLink?, preference: CardLayout? = null, hasRows: Boolean = true): CardLayout =
    if (resource is SpotifyLink.Playlist && hasRows) preference ?: CardLayout.LIST else CardLayout.COVER

/** 版式决定内容，导出范围决定是否带外框。同一处计算预览与导出实际使用的像素尺寸。 */
enum class CardLayout(val label: TextKey) {
    COVER(TextKey.COVER_CARD), LIST(TextKey.TRACK_LIST);

    /** 两种整图都宽 1080 像素，仅卡片时使用各自的内卡尺寸。 */
    fun width(cardOnly: Boolean): Int = when {
        !cardOnly -> Geometry.WIDTH
        this == LIST -> ListGeometry.SIDE
        else -> Geometry.CARD_WIDTH
    }

    /** 列表始终是正方形，竖版沿用原来的分享卡高度。 */
    fun height(cardOnly: Boolean): Int = when {
        this == LIST -> width(cardOnly)
        cardOnly -> Geometry.CARD_HEIGHT
        else -> Geometry.HEIGHT
    }
}
