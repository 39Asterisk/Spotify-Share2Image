package app.share2image.core

/** 设置页的一项公开资料。地址均由项目提供，不接受输入框或分享文案中的网址。 */
internal data class ProjectLink(val label: TextKey, val value: String, val url: String)

/** 两端离线显示发布名称。版本和协议链接必须使用仓库中大小写完全一致的 Git 标签。 */
internal object ProjectInfo {
    const val RELEASE_NAME = "v1.0.3-Release"
    const val TAG = "v1.0.3-release"
    val version = RELEASE_NAME.removePrefix("v")
    private const val AUTHOR = "39Asterisk"
    private const val REPOSITORY = "$AUTHOR/Spotify-Share2Image"
    private const val HOME = "https://github.com/$REPOSITORY"

    val links = listOf(
        ProjectLink(TextKey.REPOSITORY, REPOSITORY, HOME),
        ProjectLink(TextKey.AUTHOR, AUTHOR, "https://github.com/$AUTHOR"),
        ProjectLink(TextKey.LICENSE, "AGPL-3.0", "$HOME/blob/$TAG/LICENSE"),
        ProjectLink(TextKey.VERSION, RELEASE_NAME, "$HOME/releases/tag/$TAG")
    )
}
