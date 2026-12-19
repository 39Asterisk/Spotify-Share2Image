package app.share2image.android

import app.share2image.core.CardLayout
import app.share2image.core.Spotify
import app.share2image.core.SpotifyLink
import app.share2image.core.layoutFor

/** 直接在 JVM 上执行恢复逻辑，不依赖 Android SDK、Spotify 网络或测试机。 */
fun main() {
    checkRecoveryRules()
    println("Android 首装示例、三类资源、版式、尺寸、重试、主题与选色恢复、分享快照测试通过。")
}

/** 首次安装展示原始分享参数，加载使用规范网址。覆盖更新和未知时间都不提供示例。 */
private fun checkFirstInstallLink() {
    val example = checkNotNull(firstInstallLink(100, 100))
    check(example == "https://open.spotify.com/track/38mUTswfszVFQ952r89AP8?si=bc4bc19640ea4b77")
    check(Spotify.parseLink(example).url == "https://open.spotify.com/track/38mUTswfszVFQ952r89AP8")
    check(firstInstallLink(100, 101) == null)
    check(firstInstallLink(0, 0) == null)
}

/** 只传入偏好值，不读取或写入测试设备上的真实设置。 */
private fun checkAppearanceRecovery() {
    for (mode in Appearance.entries) check(appearanceFor(mode.name) == mode)
    for (raw in listOf(null, "", "OLD_THEME", 1, false)) {
        check(appearanceFor(raw) == Appearance.SYSTEM)
    }
}

/** 在系统分享排队期间，换链接、重新分享同一资源、切换版式或修改整图底色都应使旧事件失效。 */
private fun checkShareSnapshots(playlist: SpotifyLink.Playlist) {
    val list = CardLayout.LIST
    val full = Frame.FULL
    val queued = checkNotNull(snapshotForShare(playlist, 1, 2, list, full, -101))
    // 旋转或网址跟踪参数变化不影响成图，资源身份使用规范地址。
    val same = Spotify.parseLink(playlist.url + "?si=another")
    check(queued == snapshotForShare(same, 1, 2, list, full, -101))
    check(queued != snapshotForShare(SpotifyLink.Album(playlist.id), 1, 2, list, full, -101))
    check(queued != snapshotForShare(playlist, 2, 2, list, full, -101))
    check(queued != snapshotForShare(playlist, 1, 3, list, full, -101))
    check(queued != snapshotForShare(playlist, 1, 2, CardLayout.COVER, full, -101))
    check(queued != snapshotForShare(playlist, 1, 2, list, full, -102))
    check(snapshotForShare(null, 1, 2, list, full, -101) == null)
    check(snapshotForShare(playlist, 1, 2, list, full, null) == null)
    val inner = checkNotNull(snapshotForShare(playlist, 1, 2, list, Frame.CARD, -101))
    check(inner != queued && inner.background == null)
    check(inner == snapshotForShare(playlist, 1, 2, list, Frame.CARD, null))
}

/** 同时供 JVM 和设备测试调用。验证恢复、分享及分阶段重试，避免取色失败时重新下载封面。 */
internal fun checkRecoveryRules() {
    checkFirstInstallLink()
    checkAppearanceRecovery()
    val colors = listOf(-101, -102, -103)
    for (full in listOf(true, false)) {
        check(retryStage(false, full, emptyList()) == RetryStage.LOAD)
        check(retryStage(true, full, colors) == RetryStage.PREVIEW)
    }
    check(retryStage(true, true, emptyList()) == RetryStage.PALETTE)
    check(retryStage(true, false, emptyList()) == RetryStage.PREVIEW)

    // 尚未取得色板时不能丢失自选色。重新取色后按色值匹配，避免旧下标指向另一色。
    val id = "0123456789ABCDEFGHIJKL"
    val song = SpotifyLink.Track(id)
    val album = SpotifyLink.Album(id)
    val playlist = SpotifyLink.Playlist(id)
    checkShareSnapshots(playlist)
    val chosen = ConfirmedColor(song.url, colors[1])
    check(chosen.forResource(song, emptyList()) == chosen)
    val reordered = listOf(colors[2], colors[0], colors[1])
    check(chosen.forResource(Spotify.parseLink(song.url + "?si=user"), reordered)?.indexIn(reordered) == 2)
    val changed = listOf(colors[0], colors[2])
    check(chosen.forResource(song, changed) == null && chosen.indexIn(changed) == 0)
    check(chosen.forResource(SpotifyLink.Track(id.reversed())) == null && chosen.forResource(null) == null)
    check(chosen.forResource(album, colors) == null && chosen.forResource(playlist, colors) == null)

    // 即使存在此前保存的列表选项，歌曲和专辑仅显示封面，缺少曲目的歌单也自动退回封面。
    for (link in listOf(song, album)) {
        check(layoutFor(link, null, true) == CardLayout.COVER)
        check(layoutFor(link, CardLayout.LIST, true) == CardLayout.COVER)
    }
    check(layoutFor(playlist, null, true) == CardLayout.LIST)
    check(layoutFor(playlist, CardLayout.COVER, true) == CardLayout.COVER)
    check(layoutFor(playlist, CardLayout.LIST, false) == CardLayout.COVER)
    check(Frame.FULL.dimensions(CardLayout.LIST) == "1080 × 1080")
    check(Frame.CARD.dimensions(CardLayout.LIST) == "1000 × 1000")
    check(Frame.FULL.dimensions(CardLayout.COVER) == "1080 × 1920")
    check(Frame.CARD.dimensions(CardLayout.COVER) == "954 × 1296")
}
