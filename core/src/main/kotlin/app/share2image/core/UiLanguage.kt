package app.share2image.core

import java.util.Properties

internal enum class UiLanguage(val tag: String, val nativeName: String) {
    CHINESE("zh-CN", "简体中文"), ENGLISH("en", "English");

    companion object {
        /** 旧配置没有语言记录或值未知时使用简体中文。 */
        fun from(tag: String?) = entries.firstOrNull { it.tag == tag } ?: CHINESE
        private val keys = TextKey.entries.associateBy { it.id }
    }

    private val strings by lazy {
        val path = "/i18n/$tag.properties"
        val file = checkNotNull(UiLanguage::class.java.getResourceAsStream(path)) { "Missing $path" }
        file.bufferedReader(Charsets.UTF_8).use { reader -> Properties().apply { load(reader) } }
    }

    /** 从当前语言的资源中读取指定文案。 */
    operator fun get(key: TextKey): String = checkNotNull(strings.getProperty(key.name)) {
        "Missing $tag/$key"
    }

    /** 只替换模板占位符，保留参数中的特殊字符。 */
    fun format(key: TextKey, value: String): String = this[key].replace("{0}", value)

    /** 兼容共享模型中的默认署名，只替换应用生成的部分，保留创建者原名。 */
    fun subtitle(link: SpotifyLink, value: String): String {
        if (this == CHINESE || link !is SpotifyLink.Playlist) return value
        if (value == CHINESE[TextKey.PLAYLIST_DEFAULT]) return this[TextKey.PLAYLIST_DEFAULT]
        val (prefix, suffix) = CHINESE[TextKey.PLAYLIST_OWNER].split("{0}")
        if (!value.startsWith(prefix) || !value.endsWith(suffix)) return value
        return format(TextKey.PLAYLIST_OWNER, value.removeSurrounding(prefix, suffix))
    }

    /** 应用消息按键延迟翻译，外部异常保留原始诊断信息。 */
    fun message(text: String): String {
        val key = keys[text.substringBefore(':')] ?: return text
        return format(key, text.substringAfter(':', ""))
    }
}
