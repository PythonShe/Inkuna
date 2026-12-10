package app.inkuna.android.ui.theme

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.graphics.Color

/**
 * Semantic color roles from the Inkuna design system (tokens/colors.css).
 * Two fixed palettes — Paper (day) and Moon (night) — selected by the app
 * appearance, not by wallpaper-derived dynamic color: the brand is the ink.
 */
@Immutable
data class InkColors(
    val bgApp: Color,
    val bgSurface: Color,
    val bgRaised: Color,
    val bgReading: Color,
    val bgRecessed: Color,
    val textDisplay: Color,
    val textBody: Color,
    val textSecondary: Color,
    val textTertiary: Color,
    val accent: Color,
    val accentFill: Color,
    val accentText: Color,
    val accentInk: Color,
    val accentSoft: Color,
    val moon: Color,
    val positive: Color,
    val danger: Color,
    val borderHairline: Color,
    val scrim: Color,
    val focusRing: Color,
    val isNight: Boolean,
)

/** The Compose view of an [InkPalette]; the palettes themselves live
 *  there, so the View and Compose layers can never drift apart. */
fun InkPalette.toInkColors() = InkColors(
    bgApp = Color(bgApp),
    bgSurface = Color(bgSurface),
    bgRaised = Color(bgRaised),
    bgReading = Color(bgReading),
    bgRecessed = Color(bgRecessed),
    textDisplay = Color(textDisplay),
    textBody = Color(textBody),
    textSecondary = Color(textSecondary),
    textTertiary = Color(textTertiary),
    accent = Color(accent),
    accentFill = Color(accentFill),
    accentText = Color(accentText),
    accentInk = Color(accentInk),
    accentSoft = Color(accentSoft),
    moon = Color(moon),
    positive = Color(positive),
    danger = Color(danger),
    borderHairline = Color(borderHairline),
    scrim = Color(scrim),
    focusRing = Color(focusRing),
    isNight = isNight,
)

val InkDayColors = InkPalette.Day.toInkColors()

val InkNightColors = InkPalette.Night.toInkColors()

/**
 * Deliberately not `staticCompositionLocalOf`: the day/night cross-fade
 * rewrites this value once per frame, and a static local would recompose the
 * entire app tree each time instead of only the readers.
 */
val LocalInkColors = compositionLocalOf { InkDayColors }
