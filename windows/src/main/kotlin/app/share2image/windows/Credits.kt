package app.share2image.windows

import app.share2image.core.TextKey
import org.jetbrains.skia.Canvas
import org.jetbrains.skia.Color
import org.jetbrains.skia.FontMgr
import org.jetbrains.skia.FontStyle
import org.jetbrains.skia.paragraph.FontCollection
import org.jetbrains.skia.paragraph.Paragraph
import org.jetbrains.skia.paragraph.ParagraphBuilder
import org.jetbrains.skia.paragraph.ParagraphStyle
import org.jetbrains.skia.paragraph.TextStyle
import java.io.IOException
import app.share2image.core.Geometry
import app.share2image.core.ListGeometry

/** 让 Skia 按完整字形排版和换行，支持中英文混排、组合字符及系统字体回退。 */
private fun paragraph(
    fonts: FontCollection, text: String, size: Int, bold: Boolean,
    color: Int = if (bold) Color.WHITE else Color.makeRGB(191, 193, 200),
    width: Float = Geometry.COVER_SIZE.toFloat(), singleLine: Boolean = false
): Paragraph {
    TextStyle().use { style ->
        style.fontFamilies = arrayOf("Segoe UI", "Microsoft YaHei UI", "Segoe UI Emoji")
        style.fontStyle = if (bold) FontStyle.BOLD else FontStyle.NORMAL
        style.fontSize = size.toFloat()
        style.color = color
        ParagraphStyle().use { options ->
            options.textStyle = style
            if (singleLine) {
                options.maxLinesCount = 1
                options.ellipsis = "…"
            }
            ParagraphBuilder(options, fonts).use { builder ->
                return builder.addText(text).build().layout(width)
            }
        }
    }
}

/** 在封面与标识之间居中放置标题和署名。文字超长时逐档缩小，仍放不下就明确报错。 */
internal fun drawCredits(canvas: Canvas, title: String, artist: String) {
    require(title.isNotBlank() && artist.isNotBlank()) { TextKey.CREDITS_MISSING.id }
    require(title.length <= 1024 && artist.length <= 1024) { TextKey.CREDITS_LENGTH.id }
    FontCollection().use { fonts ->
        fonts.setDefaultFontManager(FontMgr.default)
        for (size in listOf(72, 66, 60, 54, 48, 42, 36, 30)) {
            paragraph(fonts, title, size, true).use { name ->
                paragraph(fonts, artist, size * 11 / 12, false).use { singer ->
                    val total = name.height + 4f + singer.height
                    val space = Geometry.TEXT_BOTTOM - Geometry.TEXT_TOP
                    if (total <= space && maxOf(name.longestLine, singer.longestLine) <= Geometry.COVER_SIZE + 1) {
                        if (name.unresolvedGlyphsCount > 0 || singer.unresolvedGlyphsCount > 0) {
                            throw IOException(TextKey.FONT_MISSING.id)
                        }
                        val top = Geometry.TEXT_TOP + (space - total) / 2
                        name.paint(canvas, Geometry.INSET, top)
                        singer.paint(canvas, Geometry.INSET, top + name.height + 4f)
                        return
                    }
                }
            }
        }
    }
    throw IOException(TextKey.CREDITS_LAYOUT.id)
}

/** 列表每一行的高度固定。先缩小较长的文字，仍然过长时由 Skia 按字形省略，避免挤占下一行。 */
internal fun Canvas.listLine(
    fonts: FontCollection, text: String, left: Float, centerY: Float, size: Int,
    color: Int = Color.WHITE, bold: Boolean = false, centered: Boolean = false
) {
    val width = if (centered) ListGeometry.THUMB else ListGeometry.SIDE - left - ListGeometry.INSET
    val line = text.replace('\r', ' ').replace('\n', ' ')
    val minimum = maxOf(size - 12, 28)
    for (step in intArrayOf(size, (size + minimum) / 2, minimum)) {
        paragraph(fonts, line, step, bold, color, width, singleLine = true).use { label ->
            if (label.maxIntrinsicWidth <= width || step == minimum) {
                val x = if (centered) left + (width - label.longestLine) / 2 else left
                label.paint(this, x, centerY - label.height / 2)
                return
            }
        }
    }
}
