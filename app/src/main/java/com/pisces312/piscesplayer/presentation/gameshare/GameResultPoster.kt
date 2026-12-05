package com.pisces312.piscesplayer.presentation.gameshare

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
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

private const val POSTER_WIDTH = 1080
private const val POSTER_HEIGHT = 1350
internal const val GAME_POSTER_ASPECT_RATIO = POSTER_WIDTH.toFloat() / POSTER_HEIGHT

private const val SIDE = 72f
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

internal fun renderGameResultPoster(
    context: Context,
    result: GameResultShare,
    locale: Locale,
    showQr: Boolean,
): Bitmap {
    val bitmap = Bitmap.createBitmap(POSTER_WIDTH, POSTER_HEIGHT, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bitmap)
    val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    val width = POSTER_WIDTH.toFloat()

    paint.shader = LinearGradient(0f, 0f, width, 660f, PANEL, SURFACE, Shader.TileMode.CLAMP)
    canvas.drawRect(0f, 0f, width, 1074f, paint)
    paint.shader = null
    // Four lanes and hit markers echo the rhythm playfield while keeping the score area readable.
    paint.color = LINE
    paint.strokeWidth = 2f
    for (lane in 0..4) {
        canvas.drawLine(809f + 72f * lane, 0f, 560f + 155f * lane, 650f, paint)
    }
    paint.color = 0x665DA6C6
    canvas.drawRoundRect(912f, 244f, 980f, 255f, 5f, 5f, paint)
    canvas.drawRoundRect(858f, 315f, 914f, 326f, 5f, 5f, paint)
    canvas.drawRoundRect(798f, 386f, 842f, 397f, 5f, 5f, paint)
    paint.color = CYAN
    canvas.drawRect(SIDE, 76f, SIDE + 44f, 82f, paint)
    paint.color = LINE
    canvas.drawRect(SIDE, 174f, width - SIDE, 176f, paint)
    canvas.drawRect(SIDE, 654f, width - SIDE, 656f, paint)

    canvas.posterLine(context.getString(result.game), SIDE, 101f, 484, 46f, CYAN, mediumFace)
    canvas.posterLine(result.mode, 568f, 109f, 440, 36f, MUTED, textFace, Layout.Alignment.ALIGN_OPPOSITE)
    result.song?.let { song ->
        val titleHeight = canvas.posterLine(song.title, SIDE, 198f, 936, 50f, PAPER, mediumFace, maxLines = 2)
        canvas.posterLine(song.artist, SIDE, 204f + titleHeight, 936, 34f, MUTED)
    }

    val scoreTop = if (result.song == null) 323f else 388f
    canvas.posterLine(context.getString(R.string.game_share_score), SIDE, scoreTop, 936, 32f, MUTED, mediumFace)
    val score = String.format(locale, "%,d", result.score)
    paint.typeface = displayFace
    paint.textSize = 150f
    val scoreSize = 150f * (936f / paint.measureText(score)).coerceAtMost(1f)
    canvas.posterLine(score, SIDE, scoreTop + 31f, 936, scoreSize, PAPER, displayFace)
    if (result.badges.isNotEmpty()) {
        val badges = result.badges.joinToString("  ·  ") { context.getString(it) }
        canvas.posterLine(badges, SIDE, scoreTop + 218f, 936, 34f, LAVENDER, mediumFace)
    }

    canvas.posterMetrics(context, result.stats, 700f, 54f, 32f, CYAN)
    canvas.posterMetrics(context, result.details, 900f, 42f, 29f, PAPER)

    paint.color = PANEL
    canvas.drawRect(0f, 1074f, width, POSTER_HEIGHT.toFloat(), paint)
    paint.color = LINE
    canvas.drawRect(0f, 1074f, width, 1076f, paint)
    ContextCompat.getDrawable(context, R.mipmap.ic_launcher_round)?.apply {
        setBounds(72, 1153, 170, 1251)
        draw(canvas)
    }
    canvas.posterLine("PiscesPlayer", 196f, 1140f, 530, 52f, PAPER, mediumFace)
    canvas.posterLine(context.getString(R.string.game_share_tagline), 196f, 1204f, 530, 33f, MUTED)
    if (showQr) {
        val qr = requireNotNull(BitmapFactory.decodeResource(context.resources, R.drawable.game_share_download_qr))
        val left = POSTER_WIDTH - SIDE.toInt() - qr.width
        val top = (1076 + POSTER_HEIGHT - qr.height) / 2
        canvas.drawBitmap(qr, null, Rect(left, top, left + qr.width, top + qr.height), null)
        qr.recycle()
        canvas.posterLine(context.getString(R.string.game_share_scan_to_download), 196f, 1253f, 530, 28f, CYAN)
    }
    return bitmap
}

private fun Canvas.posterMetrics(
    context: Context,
    metrics: List<ShareMetric>,
    top: Float,
    size: Float,
    labelSize: Float,
    color: Int,
) {
    if (metrics.isEmpty()) return
    val width = (POSTER_WIDTH - 2 * SIDE) / metrics.size
    metrics.forEachIndexed { index, metric ->
        val left = SIDE + index * width
        val cellWidth = width.toInt() - 16
        posterLine(context.getString(metric.label), left, top, cellWidth, labelSize, MUTED)
        posterLine(metric.value, left, top + labelSize + 12f, cellWidth, size, color, displayFace)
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
