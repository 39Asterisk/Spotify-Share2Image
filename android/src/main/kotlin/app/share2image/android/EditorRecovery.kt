package app.share2image.android

import app.share2image.core.TextKey
import app.share2image.core.CardLayout
import app.share2image.core.FIRST_LAUNCH_LINK
import app.share2image.core.SpotifyLink
import app.share2image.core.UiLanguage

/** 仅为尚未更新过的新安装提供完整示例链接，未知的安装时间不触发自动加载。 */
internal fun firstInstallLink(firstInstallTime: Long, lastUpdateTime: Long): String? =
    if (firstInstallTime > 0 && firstInstallTime == lastUpdateTime) FIRST_LAUNCH_LINK else null

/** 主题偏好只改变应用界面，分享图片仍使用编辑器中确认的底色。 */
internal enum class Appearance(val label: TextKey) {
    SYSTEM(TextKey.SYSTEM_DEFAULT), LIGHT(TextKey.LIGHT), DARK(TextKey.DARK)
}

/** 兼容首次启动、旧枚举值和误存的数字或布尔值。读取时不改写用户偏好。 */
internal fun appearanceFor(stored: Any?): Appearance =
    Appearance.entries.firstOrNull { it.name == stored } ?: Appearance.SYSTEM

/** 导出范围独立于版式，完整尺寸由共享核心计算，预览、导出和保存校验共用这一份数据。 */
internal enum class Frame(val label: TextKey, val cardOnly: Boolean) {
    FULL(TextKey.WITH_BACKGROUND, false), CARD(TextKey.CARD_ONLY, true);

    /** 返回当前范围和版式实际生成的像素尺寸。 */
    fun dimensions(layout: CardLayout): String = "${layout.width(cardOnly)} × ${layout.height(cardOnly)}"
}

/** 排队等待系统分享时只保留识别成图的轻量信息，避免事件长时间持有封面和预览位图。 */
internal data class ShareSnapshot(
    val url: String,
    val generation: Long,
    val fromShare: Long,
    val layout: CardLayout,
    val frame: Frame,
    val background: Int?,
    val playlistLanguage: UiLanguage?
)

/** 同一链接再次从外部分享也会开启新会话。仅卡片忽略暂存底色，整图则需先取得底色。 */
internal fun snapshotForShare(
    link: SpotifyLink?, generation: Long, fromShare: Long, layout: CardLayout, frame: Frame, color: Int?,
    language: UiLanguage = UiLanguage.CHINESE
): ShareSnapshot? {
    if (link == null || (!frame.cardOnly && color == null)) return null
    // 只有歌单的署名跟随界面语言变化，歌曲和专辑无需丢弃已排队的分享。
    return ShareSnapshot(link.url, generation, fromShare, layout, frame, if (frame.cardOnly) null else color,
        language.takeIf { link is SpotifyLink.Playlist })
}

/** 预览要依次取得封面、分析底色、绘图。仅卡片直接跳过取色。 */
internal enum class RetryStage { LOAD, PALETTE, PREVIEW }

/** 从缺少的第一项数据继续。即使手机已经断网，已有的封面仍可用于取色和绘图。 */
internal fun retryStage(hasItem: Boolean, withBackground: Boolean, palette: List<Int>): RetryStage = when {
    !hasItem -> RetryStage.LOAD
    withBackground && palette.isEmpty() -> RetryStage.PALETTE
    else -> RetryStage.PREVIEW
}

/** 用户确认的自选底色。记录含资源类型的规范地址，避免相同 ID 的专辑和歌单串色。 */
internal data class ConfirmedColor(val url: String, val argb: Int) {
    /** 等待取色或仅卡片时色板可以为空，拿到新色板后再检查颜色是否仍可用。 */
    fun forResource(link: SpotifyLink?, palette: List<Int> = emptyList()): ConfirmedColor? =
        takeIf { link?.url == url && (palette.isEmpty() || argb in palette) }

    /** 把实际色值换算为当前色板的位置。颜色已不存在时，使用第一项自动推荐色。 */
    fun indexIn(palette: List<Int>): Int = palette.indexOf(argb).coerceAtLeast(0)
}
