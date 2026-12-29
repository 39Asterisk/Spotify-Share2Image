package app.share2image.android

import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.graphics.Typeface
import android.text.Layout
import android.text.StaticLayout
import android.text.TextDirectionHeuristics
import android.text.TextPaint
import android.text.TextUtils
import androidx.core.graphics.ColorUtils
import androidx.core.graphics.withTranslation
import app.share2image.core.ListGeometry as Grid

/** 在内卡坐标中画出方形歌单，底部渐隐只影响第四行，Spotify 标志由调用者在渐隐后另画。 */
internal fun drawTrackList(canvas: Canvas, request: RenderRequest, paint: Paint) {
    val side = Grid.SIDE.toFloat()
    paint.shader = LinearGradient(0f, 0f, 0f, side, Grid.topColor(request.background),
        Grid.BOTTOM, Shader.TileMode.CLAMP)
    canvas.drawRoundRect(0f, 0f, side, side, Grid.RADIUS, Grid.RADIUS, paint)
    paint.shader = null

    val item = request.item
    val style = request.style
    Artwork.drawCover(canvas, item.cover, paint, Grid.INSET, Grid.INSET, Grid.COVER, 16f)
    drawLine(canvas, item.title, Grid.HEADER_X, Grid.TITLE_Y, Grid.TITLE_SIZE, 40f, style.title, bold = true)
    var ownerX = Grid.HEADER_X
    item.avatar?.let { avatar ->
        val radius = Grid.AVATAR / 2
        Artwork.drawCover(canvas, avatar, paint, ownerX, Grid.OWNER_Y - radius, Grid.AVATAR, radius)
        ownerX += Grid.AVATAR + 14f
    }
    drawLine(canvas, request.subtitle, ownerX, Grid.OWNER_Y, Grid.OWNER_SIZE, 28f, style.title)

    item.tracks.forEachIndexed { index, track ->
        val top = Grid.ROW_TOP + index * Grid.ROW_STEP
        if (track.cover != null) {
            Artwork.drawCover(canvas, track.cover, paint, Grid.INSET, top, Grid.THUMB, 10f)
        } else {
            // 缩略图不可用时只显示序号，不拿歌单封面冒充该曲目的图片。
            paint.color = style.surface
            canvas.drawRoundRect(Grid.INSET, top, Grid.INSET + Grid.THUMB, top + Grid.THUMB, 10f, 10f, paint)
            drawLine(canvas, (index + 1).toString(), Grid.INSET, top + Grid.THUMB / 2,
                Grid.ROW_TITLE_SIZE, 34f, style.artist, centered = true)
        }
        drawLine(canvas, track.title, Grid.TEXT_X, top + Grid.ROW_TITLE_Y, Grid.ROW_TITLE_SIZE, 34f, style.title)
        drawLine(canvas, track.artist, Grid.TEXT_X, top + Grid.ROW_ARTIST_Y, Grid.ROW_ARTIST_SIZE, 28f, style.artist)
    }
    if (item.tracks.size == Grid.MAX_TRACKS) {
        paint.shader = LinearGradient(0f, Grid.FADE_START, 0f, Grid.FADE_END,
            ColorUtils.setAlphaComponent(Grid.BOTTOM, 0), ColorUtils.setAlphaComponent(Grid.BOTTOM, 191),
            Shader.TileMode.CLAMP)
        canvas.drawRoundRect(0f, 0f, side, side, Grid.RADIUS, Grid.RADIUS, paint)
        paint.shader = null
    }
}

/** 在固定的单行区域内先缩字再省略。由 Android 排版引擎处理混合文字、表情和从右向左的语言。 */
private fun drawLine(
    canvas: Canvas, text: String, x: Float, centerY: Float, size: Float, minimum: Float,
    color: Int, bold: Boolean = false, centered: Boolean = false
) {
    val width = if (centered) Grid.THUMB.toInt() else (Grid.SIDE - Grid.INSET - x).toInt()
    val line = text.replace('\n', ' ').replace('\r', ' ')
    val paint = TextPaint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
        this.color = color
        textSize = size
        typeface = if (bold) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
    }
    val measured = paint.measureText(line)
    if (measured > width) paint.textSize = (size * width / measured).coerceAtLeast(minimum)
    val layout = StaticLayout.Builder.obtain(line, 0, line.length, paint, width)
        .setTextDirection(TextDirectionHeuristics.FIRSTSTRONG_LTR)
        .setAlignment(if (centered) Layout.Alignment.ALIGN_CENTER else Layout.Alignment.ALIGN_NORMAL)
        .setIncludePad(false)
        .setUseLineSpacingFromFallbacks(true)
        .setMaxLines(1)
        .setEllipsize(TextUtils.TruncateAt.END)
        .build()
    canvas.withTranslation(x, centerY - layout.height / 2f) { layout.draw(this) }
}
