package app.share2image.windows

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

/** 让 Skia 按完整字形排版和换行，支持中英文混排、组合字符及系统字体回退。 */
private fun paragraph(fonts: FontCollection, text: String, size: Int, title: Boolean): Paragraph {
    TextStyle().use { style ->
        style.fontFamilies = arrayOf("Segoe UI", "Microsoft YaHei UI", "Segoe UI Emoji")
        style.fontStyle = if (title) FontStyle.BOLD else FontStyle.NORMAL
        style.fontSize = size.toFloat()
        style.color = if (title) Color.WHITE else Color.makeRGB(191, 193, 200)
        ParagraphStyle().use { options ->
            options.textStyle = style
            ParagraphBuilder(options, fonts).use { builder ->
                return builder.addText(text).build().layout(Geometry.COVER_SIZE.toFloat())
            }
        }
    }
}

/** 在封面与标识之间居中放置歌名和艺人。文字超长时逐档缩小，仍放不下就明确报错。 */
internal fun drawCredits(canvas: Canvas, title: String, artist: String) {
    require(title.isNotBlank() && artist.isNotBlank()) { "缺少歌名或艺人，无法生成卡片。" }
    require(title.length <= 1024 && artist.length <= 1024) { "歌曲信息过长，无法放入卡片。" }
    FontCollection().use { fonts ->
        fonts.setDefaultFontManager(FontMgr.default)
        for (size in listOf(72, 66, 60, 54, 48, 42, 36, 30)) {
            paragraph(fonts, title, size, true).use { name ->
                paragraph(fonts, artist, size * 11 / 12, false).use { singer ->
                    val total = name.height + 4f + singer.height
                    val space = Geometry.TEXT_BOTTOM - Geometry.TEXT_TOP
                    if (total <= space && maxOf(name.longestLine, singer.longestLine) <= Geometry.COVER_SIZE + 1) {
                        if (name.unresolvedGlyphsCount > 0 || singer.unresolvedGlyphsCount > 0) {
                            throw IOException("当前系统缺少显示歌名或艺人所需的字体。")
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
    throw IOException("歌名或艺人过长，无法完整放入卡片。")
}
