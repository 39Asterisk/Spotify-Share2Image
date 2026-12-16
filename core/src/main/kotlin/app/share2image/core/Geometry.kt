package app.share2image.core

/** 两端共用的排版尺寸，全部以 PNG 成品像素为单位。更改样式时只需要调整这一处。 */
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
}
