package com.pisces312.piscesplayer.utils

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import androidx.annotation.ColorInt
import androidx.annotation.DrawableRes
import androidx.core.content.ContextCompat
import androidx.core.graphics.createBitmap
import androidx.core.graphics.drawable.IconCompat
import com.pisces312.piscesplayer.R
import com.pisces312.piscesplayer.data.home.HomeCardType

internal object HomeShortcutIconFactory {
    data class Style(@ColorInt val background: Int, @DrawableRes val glyph: Int)

    private val styles = mapOf(
        HomeCardType.AI_PLAYLIST to Style(0xFF6659FF.toInt(), R.drawable.rounded_auto_awesome_24),
        HomeCardType.DAILY_MIX to Style(0xFFB76318.toInt(), R.drawable.ic_home_shortcut_sun),
        HomeCardType.GAME_RHYTHM to Style(0xFF434CB0.toInt(), R.drawable.ic_home_shortcut_wave),
        HomeCardType.GAME_QUIZ to Style(0xFF007C78.toInt(), R.drawable.rounded_question_mark_24),
        HomeCardType.GAME_KARAOKE to Style(0xFFA83875.toInt(), R.drawable.pop_mic),
        HomeCardType.GAME_TALKING_PIANO to Style(0xFF6651A8.toInt(), R.drawable.rounded_music_note_24),
        HomeCardType.SOUNDSCAPE to Style(0xFF334975.toInt(), R.drawable.ic_home_shortcut_moon),
        HomeCardType.LEARN_CLASSICAL to Style(0xFF86542D.toInt(), R.drawable.rounded_library_music_24),
        HomeCardType.LEARN_MIDI to Style(0xFF3066A6.toInt(), R.drawable.rounded_music_note_24),
        HomeCardType.LEARN_EAR to Style(0xFF536B69.toInt(), R.drawable.rounded_headphones_24),
        HomeCardType.LEARN_METRONOME to Style(0xFF546E7A.toInt(), R.drawable.rounded_timer_24),
        HomeCardType.STREAMING to Style(0xFF056C90.toInt(), R.drawable.ic_home_shortcut_cloud),
        HomeCardType.SETTINGS to Style(0xFF4C596E.toInt(), R.drawable.rounded_settings_24),
        HomeCardType.PLAYLIST to Style(0xFF6659FF.toInt(), R.drawable.rounded_queue_music_24),
    )

    fun style(type: HomeCardType): Style = styles.getValue(type)

    fun createIcon(context: Context, type: HomeCardType): IconCompat {
        val (background, glyph) = style(type)
        val size = 192
        val bitmap = createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(background)
        val drawable = checkNotNull(ContextCompat.getDrawable(context, glyph)).mutate()
        drawable.setTint(Color.WHITE)
        // The adaptive mask uses the center two thirds of the source image.
        val inset = 59
        drawable.setBounds(inset, inset, size - inset, size - inset)
        drawable.draw(canvas)
        return IconCompat.createWithAdaptiveBitmap(bitmap)
    }
}
