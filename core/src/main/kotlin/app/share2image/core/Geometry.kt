package app.share2image.core

/** 两端共用的排版尺寸，以 PNG 成品像素为单位。字体测量和换行由各平台的绘图代码负责。 */
object Geometry {
    // 外层底图居中放置完整内卡。仅卡片时直接使用内卡尺寸，不裁去圆角。
    const val WIDTH = 1080
    const val HEIGHT = 1920
    const val CARD_WIDTH = 954
    const val CARD_HEIGHT = 1296
    const val LEFT = (WIDTH - CARD_WIDTH) / 2
    const val TOP = (HEIGHT - CARD_HEIGHT) / 2
    const val OUTER_RADIUS = 87f
    const val CARD_RADIUS = 48f

    // 下面所有位置都从内卡的左上角数起，封面、文字和标志共用左边线。
    const val COVER_SIZE = 864
    const val INSET = (CARD_WIDTH - COVER_SIZE) / 2f
    const val COVER_TOP = 42f
    const val COVER_RADIUS = 20f
    const val TEXT_TOP = 930
    const val TEXT_BOTTOM = 1158
    const val BRAND_TOP = 1176f
    const val BRAND_WIDTH = 240f
    const val BRAND_HEIGHT = 66f

    /** 按固定比例混入黑色，保留底色色相。仅卡片不需要取色，用中性深色作为基准。 */
    fun tint(background: Int?, percent: Int): Int {
        val color = background ?: 0xFF354252.toInt()
        val r = (color ushr 16 and 255) * percent / 100
        val g = (color ushr 8 and 255) * percent / 100
        val b = (color and 255) * percent / 100
        return (255 shl 24) or (r shl 16) or (g shl 8) or b
    }
}

/** 方形歌单布局，位置以 1000 像素内卡左上角为原点。底部为最后一行和标志分别留出空间。 */
object ListGeometry {
    const val MAX_TRACKS = 4
    const val SIDE = 1000
    const val MARGIN = (Geometry.WIDTH - SIDE) / 2
    const val OUTER_RADIUS = 52f
    const val RADIUS = 32f
    const val INSET = 30f
    const val COVER = 278f
    const val HEADER_X = 358f
    const val AVATAR = 46f
    const val TITLE_Y = 132f
    const val OWNER_Y = 206f
    const val TITLE_SIZE = 52f
    const val OWNER_SIZE = 38f
    const val ROW_TOP = 350f
    const val ROW_STEP = 150f
    const val THUMB = 120f
    const val TEXT_X = 188f
    const val ROW_TITLE_Y = 30f
    const val ROW_ARTIST_Y = 90f
    const val ROW_TITLE_SIZE = 46f
    const val ROW_ARTIST_SIZE = 36f
    const val FADE_START = 854f
    const val FADE_END = 944f
    const val BRAND_WIDTH = 164f
    const val BRAND_HEIGHT = 45f
    const val BOTTOM = 0xFF101010.toInt()
    const val DEFAULT_TINT = 0xFF203148.toInt()

    /** 浅色底图也要能看清白色文字，按最亮通道控制渐变顶部亮度。 */
    fun topColor(background: Int?): Int {
        val color = background ?: return DEFAULT_TINT
        val peak = maxOf(color ushr 16 and 255, color ushr 8 and 255, color and 255)
        return Geometry.tint(color, minOf(100, 10800 / peak.coerceAtLeast(1)))
    }
}
