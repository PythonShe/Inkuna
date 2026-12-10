package app.inkuna.android.ui.theme

import androidx.annotation.ColorInt
import androidx.annotation.StringRes
import androidx.compose.ui.graphics.Color
import app.inkuna.android.R

/**
 * The four reading surfaces from the Theme & type sheet. Picking a dark
 * reading theme (Quiet, Moon) also flips the surrounding app chrome to
 * night, and vice versa — one ritual, not two settings. Surface colors are
 * fixed, not day/night pairs: the reading surface IS the theme.
 */
enum class ReadingTheme(
    @param:StringRes val nameRes: Int,
    @param:StringRes val subtitleRes: Int,
    @param:ColorInt val backgroundArgb: Int,
    @param:ColorInt val foregroundArgb: Int,
    val isNight: Boolean,
) {
    Paper(R.string.theme_paper, R.string.theme_paper_subtitle, 0xFFF4EEE1.toInt(), 0xFF2C261D.toInt(), isNight = false),
    Calm(R.string.theme_calm, R.string.theme_calm_subtitle, 0xFFEDE3CE.toInt(), 0xFF3A3226.toInt(), isNight = false),
    Quiet(R.string.theme_quiet, R.string.theme_quiet_subtitle, 0xFF3B3833.toInt(), 0xFFD8D2C6.toInt(), isNight = true),
    Moon(R.string.theme_moon, R.string.theme_moon_subtitle, 0xFF1D1B16.toInt(), 0xFFE2D9C6.toInt(), isNight = true);

    /** Secondary ink on the reading surface (fg at 55%). */
    @get:ColorInt
    val dimmedArgb: Int get() = withAlpha(foregroundArgb, 0.55f)

    // Compose views of the same colors, for the screens not yet on Views.
    val background: Color get() = Color(backgroundArgb)
    val foreground: Color get() = Color(foregroundArgb)
    val dimmed: Color get() = Color(dimmedArgb)
}
