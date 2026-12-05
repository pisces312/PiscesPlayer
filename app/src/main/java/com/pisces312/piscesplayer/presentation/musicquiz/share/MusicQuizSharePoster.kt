package com.pisces312.piscesplayer.presentation.musicquiz.share

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.Shader
import android.graphics.Typeface
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.text.TextUtils
import androidx.core.content.ContextCompat
import com.pisces312.piscesplayer.R
import java.util.Locale
import kotlin.math.ceil
import kotlin.math.min

private const val POSTER_WIDTH = 1080
private const val POSTER_HEIGHT = 1350
internal const val QUIZ_POSTER_ASPECT_RATIO = POSTER_WIDTH.toFloat() / POSTER_HEIGHT

private const val SIDE = 72f
private const val CONTENT = POSTER_WIDTH - 2 * SIDE
private const val PANEL = 0xFF102139.toInt()
private const val SURFACE = 0xFF142C47.toInt()
private const val LINE = 0xFF31506C.toInt()
private const val PAPER = 0xFFF2F7FF.toInt()
private const val MUTED = 0xFFBDD1E8.toInt()
private const val CYAN = 0xFF9EF3EE.toInt()
private const val LAVENDER = 0xFFD7C6FF.toInt()
private val displayFace = Typeface.create("sans-serif-condensed", Typeface.BOLD)
private val textFace = Typeface.create("sans-serif", Typeface.NORMAL)
private val mediumFace = Typeface.create("sans-serif-medium", Typeface.NORMAL)

/** Fixed bar heights so the clip waveform is identical on every poster. */
private val WAVE_HEIGHTS = intArrayOf(
    28, 52, 86, 44, 70, 96, 38, 62, 80, 30, 58, 90, 46, 66, 34, 74, 50, 88, 40, 60,
)
private const val WAVE_PLAYED_BARS = 12

private const val WAVE_BASELINE = 300f
private const val BAND_TOP = 352f
private const val BAND_BOTTOM = 524f
private const val DIVIDER_Y = 540f
private const val SCORE_LABEL_Y = 556f
private const val SCORE_Y = 587f
private const val BADGES_Y = 775f
private const val SHEET_LABEL_Y = 832f
private const val SHEET_TOP = 876f
private const val FOOTER_TOP = 1074f

private const val SHEET_MAX_CELLS = 40
private const val SHEET_MAX_PER_ROW = 20
private const val SONG_LIST_MAX = 10
private const val OPTION_HIGHLIGHT_INDEX = 1

/**
 * Quiz poster: a 10-second clip waveform, the five answer options and the answer sheet replace the
 * rhythm playfield lanes and judgement bars. Same palette and 4:5 frame as the rhythm poster so the
 * two share images stay recognisable as one app.
 */
internal fun renderMusicQuizPoster(
    context: Context,
    result: MusicQuizShareResult,
    locale: Locale,
    showSheet: Boolean,
    showSongs: Boolean,
    showQr: Boolean,
): Bitmap {
    val bitmap = Bitmap.createBitmap(POSTER_WIDTH, POSTER_HEIGHT, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bitmap)
    val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    val width = POSTER_WIDTH.toFloat()

    paint.shader = LinearGradient(0f, 0f, width, 660f, PANEL, SURFACE, Shader.TileMode.CLAMP)
    canvas.drawRect(0f, 0f, width, FOOTER_TOP, paint)
    paint.shader = null

    paint.color = CYAN
    canvas.drawRect(SIDE, 76f, SIDE + 44f, 82f, paint)
    paint.color = LINE
    canvas.drawRect(SIDE, 174f, width - SIDE, 176f, paint)
    canvas.drawRect(SIDE, DIVIDER_Y, width - SIDE, DIVIDER_Y + 2f, paint)

    canvas.posterLine(context.getString(R.string.music_games_quiz_title), SIDE, 101f, 484, 46f, CYAN, mediumFace)
    canvas.posterLine(result.mode, 568f, 109f, 440, 36f, MUTED, textFace, Layout.Alignment.ALIGN_OPPOSITE)

    canvas.drawClipWaveform(paint)
    canvas.posterLine(context.getString(R.string.quiz_share_clip_hint), SIDE, 312f, CONTENT.toInt(), 28f, MUTED)

    if (showSongs) {
        canvas.drawSongList(context, result)
    } else {
        canvas.drawOptionCards(paint)
    }

    canvas.posterLine(context.getString(R.string.game_share_score), SIDE, SCORE_LABEL_Y, CONTENT.toInt(), 32f, MUTED, mediumFace)
    val score = String.format(locale, "%,d", result.score)
    paint.typeface = displayFace
    paint.textSize = 150f
    val scoreSize = 150f * (CONTENT / paint.measureText(score)).coerceAtMost(1f)
    canvas.posterLine(score, SIDE, SCORE_Y, CONTENT.toInt(), scoreSize, PAPER, displayFace)
    if (result.badges.isNotEmpty()) {
        val badges = result.badges.joinToString("  ·  ") { context.getString(it) }
        canvas.posterLine(badges, SIDE, BADGES_Y, CONTENT.toInt(), 34f, LAVENDER, mediumFace)
    }

    val sheetBottom = canvas.drawAnswerSheet(context, result, showSheet)
    val metricsTop = min(sheetBottom + 26f, 968f)
    canvas.posterMetrics(context, result, locale, metricsTop, 50f, 28f)

    paint.color = PANEL
    canvas.drawRect(0f, FOOTER_TOP, width, POSTER_HEIGHT.toFloat(), paint)
    paint.color = LINE
    canvas.drawRect(0f, FOOTER_TOP, width, FOOTER_TOP + 2f, paint)
    ContextCompat.getDrawable(context, R.mipmap.ic_launcher_round)?.apply {
        setBounds(72, 1153, 170, 1251)
        draw(canvas)
    }
    canvas.posterLine("PiscesPlayer", 196f, 1140f, 530, 52f, PAPER, mediumFace)
    canvas.posterLine(context.getString(R.string.quiz_share_tagline), 196f, 1204f, 530, 33f, MUTED)
    if (showQr) {
        val qr = requireNotNull(BitmapFactory.decodeResource(context.resources, R.drawable.game_share_download_qr))
        val left = POSTER_WIDTH - SIDE.toInt() - qr.width
        val top = (FOOTER_TOP.toInt() + POSTER_HEIGHT - qr.height) / 2
        canvas.drawBitmap(qr, null, Rect(left, top, left + qr.width, top + qr.height), null)
        qr.recycle()
        canvas.posterLine(context.getString(R.string.game_share_scan_to_download), 196f, 1253f, 530, 28f, CYAN)
    }
    return bitmap
}

private fun Canvas.drawClipWaveform(paint: Paint) {
    val gap = 8f
    val barWidth = (CONTENT - gap * (WAVE_HEIGHTS.size - 1)) / WAVE_HEIGHTS.size
    WAVE_HEIGHTS.forEachIndexed { index, height ->
        paint.color = if (index < WAVE_PLAYED_BARS) CYAN else LINE
        val left = SIDE + index * (barWidth + gap)
        drawRoundRect(left, WAVE_BASELINE - height, left + barWidth, WAVE_BASELINE, 6f, 6f, paint)
    }
}

/** Five masked options with one highlighted answer: the quiz counterpart of the rhythm lanes. */
private fun Canvas.drawOptionCards(paint: Paint) {
    val gap = 12f
    val cardWidth = (CONTENT - gap * 4) / 5
    val cardHeight = 120f
    val top = BAND_TOP + (BAND_BOTTOM - BAND_TOP - cardHeight) / 2
    repeat(5) { index ->
        val left = SIDE + index * (cardWidth + gap)
        val highlighted = index == OPTION_HIGHLIGHT_INDEX
        paint.style = Paint.Style.FILL
        paint.color = SURFACE
        drawRoundRect(left, top, left + cardWidth, top + cardHeight, 14f, 14f, paint)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = if (highlighted) 3f else 2f
        paint.color = if (highlighted) CYAN else LINE
        drawRoundRect(left, top, left + cardWidth, top + cardHeight, 14f, 14f, paint)
        paint.style = Paint.Style.FILL
        paint.color = LINE
        drawRoundRect(left + 16f, top + 62f, left + 16f + cardWidth * 0.62f, top + 74f, 6f, 6f, paint)
        drawRoundRect(left + 16f, top + 86f, left + 16f + cardWidth * 0.4f, top + 98f, 6f, 6f, paint)
        posterLine(
            ('A' + index).toString(),
            left + 16f,
            top + 14f,
            cardWidth.toInt() - 32,
            30f,
            if (highlighted) CYAN else MUTED,
            mediumFace,
        )
        if (highlighted) {
            paint.color = CYAN
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = 4f
            drawCheck(left + cardWidth - 30f, top + 28f, 10f, paint)
            paint.style = Paint.Style.FILL
        }
    }
}

private fun Canvas.drawSongList(context: Context, result: MusicQuizShareResult) {
    val overflow = result.songs.size - SONG_LIST_MAX
    val label = context.getString(R.string.quiz_share_song_list) +
        if (overflow > 0) "  ·  " + context.getString(R.string.quiz_share_sheet_more, overflow) else ""
    posterLine(label, SIDE, BAND_TOP, CONTENT.toInt(), 26f, MUTED, mediumFace)
    val columnWidth = (CONTENT - 24f) / 2
    result.songs.take(SONG_LIST_MAX).forEachIndexed { index, song ->
        val column = index / (SONG_LIST_MAX / 2)
        val row = index % (SONG_LIST_MAX / 2)
        posterLine(
            song,
            SIDE + column * (columnWidth + 24f),
            BAND_TOP + 32f + row * 28f,
            columnWidth.toInt(),
            26f,
            PAPER,
        )
    }
}

/** Draws the answer sheet and returns the y coordinate right below it. */
private fun Canvas.drawAnswerSheet(context: Context, result: MusicQuizShareResult, visible: Boolean): Float {
    val marks = result.marks
    val rows = if (marks.size <= SHEET_MAX_PER_ROW) 1 else 2
    val perRow = ceil(min(marks.size, SHEET_MAX_CELLS).toFloat() / rows).toInt().coerceAtLeast(1)
    val cellHeight = if (rows == 1) 46f else 34f
    val gap = 8f
    val bottom = SHEET_TOP + rows * cellHeight + (rows - 1) * gap
    if (!visible || marks.isEmpty()) return bottom

    posterLine(context.getString(R.string.quiz_share_answer_sheet), SIDE, SHEET_LABEL_Y, 300, 28f, MUTED, mediumFace)
    val overflow = marks.size - SHEET_MAX_CELLS
    val summary = context.getString(
        R.string.quiz_share_sheet_summary,
        result.correctCount,
        result.wrongCount,
        result.timeoutCount,
    ) + if (overflow > 0) "  ·  " + context.getString(R.string.quiz_share_sheet_more, overflow) else ""
    posterLine(summary, SIDE + 320f, SHEET_LABEL_Y + 2f, CONTENT.toInt() - 320, 24f, MUTED, textFace, Layout.Alignment.ALIGN_OPPOSITE)

    val cellWidth = (CONTENT - gap * (perRow - 1)) / perRow
    val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    marks.take(SHEET_MAX_CELLS).forEachIndexed { index, mark ->
        val row = index / perRow
        val column = index % perRow
        val left = SIDE + column * (cellWidth + gap)
        val top = SHEET_TOP + row * (cellHeight + gap)
        paint.style = Paint.Style.FILL
        paint.color = if (mark == MusicQuizShareMark.CORRECT) CYAN else SURFACE
        drawRoundRect(left, top, left + cellWidth, top + cellHeight, 8f, 8f, paint)
        if (mark != MusicQuizShareMark.CORRECT) {
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = 2f
            paint.color = LINE
            drawRoundRect(left, top, left + cellWidth, top + cellHeight, 8f, 8f, paint)
        }
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = (cellHeight * 0.11f).coerceAtLeast(3f)
        paint.color = if (mark == MusicQuizShareMark.CORRECT) PANEL else MUTED
        val centerX = left + cellWidth / 2
        val centerY = top + cellHeight / 2
        val arm = min(cellWidth, cellHeight) * 0.26f
        when (mark) {
            MusicQuizShareMark.CORRECT -> drawCheck(centerX, centerY, arm, paint)
            MusicQuizShareMark.WRONG -> drawCross(centerX, centerY, arm, paint)
            MusicQuizShareMark.TIMEOUT -> drawLine(centerX - arm, centerY, centerX + arm, centerY, paint)
        }
        paint.style = Paint.Style.FILL
    }
    return bottom
}

private fun Canvas.drawCheck(centerX: Float, centerY: Float, arm: Float, paint: Paint) {
    val path = Path().apply {
        moveTo(centerX - arm, centerY)
        lineTo(centerX - arm * 0.25f, centerY + arm * 0.7f)
        lineTo(centerX + arm, centerY - arm * 0.7f)
    }
    drawPath(path, paint)
}

private fun Canvas.drawCross(centerX: Float, centerY: Float, arm: Float, paint: Paint) {
    drawLine(centerX - arm, centerY - arm, centerX + arm, centerY + arm, paint)
    drawLine(centerX - arm, centerY + arm, centerX + arm, centerY - arm, paint)
}

private fun Canvas.posterMetrics(
    context: Context,
    result: MusicQuizShareResult,
    locale: Locale,
    top: Float,
    size: Float,
    labelSize: Float,
) {
    val metrics = buildList {
        if (result.totalRounds > 0) {
            add(
                context.getString(R.string.quiz_share_correct) to
                    String.format(locale, "%,d / %,d", result.correctCount, result.totalRounds),
            )
        }
        add(context.getString(R.string.quiz_share_streak) to String.format(locale, "%,d", result.maxStreak))
        if (result.correctCount > 0) {
            add(
                context.getString(R.string.quiz_share_average_time) to
                    String.format(locale, "%.1fs", result.averageCorrectAnswerMs / 1_000.0),
            )
        }
    }
    val cellWidth = CONTENT / metrics.size
    metrics.forEachIndexed { index, (label, value) ->
        val left = SIDE + index * cellWidth
        posterLine(label, left, top, cellWidth.toInt() - 16, labelSize, MUTED)
        posterLine(value, left, top + labelSize + 12f, cellWidth.toInt() - 16, size, CYAN, displayFace)
    }
}

private fun Canvas.posterLine(
    text: String,
    x: Float,
    y: Float,
    width: Int,
    size: Float,
    color: Int,
    face: Typeface = textFace,
    alignment: Layout.Alignment = Layout.Alignment.ALIGN_NORMAL,
    maxLines: Int = 1,
): Int {
    val textPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = face
        textSize = size
        this.color = color
    }
    val layout = StaticLayout.Builder.obtain(text, 0, text.length, textPaint, width)
        .setAlignment(alignment)
        .setIncludePad(false)
        .setMaxLines(maxLines)
        .setEllipsize(TextUtils.TruncateAt.END)
        .build()
    val saved = save()
    translate(x, y)
    layout.draw(this)
    restoreToCount(saved)
    return layout.height
}
