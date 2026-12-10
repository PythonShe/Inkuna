package app.inkuna.android.ui.theme

import androidx.annotation.ColorInt

/**
 * Semantic color roles from the Inkuna design system (tokens/colors.css), as
 * ARGB ints for the View layer. Two fixed palettes, [Day] (Paper) and
 * [Night] (Moon), selected by the reading theme rather than wallpaper-derived
 * dynamic color: the brand is the ink.
 */
data class InkPalette(
    @ColorInt val bgApp: Int,
    @ColorInt val bgSurface: Int,
    @ColorInt val bgRaised: Int,
    @ColorInt val bgReading: Int,
    @ColorInt val bgRecessed: Int,
    @ColorInt val textDisplay: Int,
    @ColorInt val textBody: Int,
    @ColorInt val textSecondary: Int,
    @ColorInt val textTertiary: Int,
    @ColorInt val accent: Int,
    @ColorInt val accentFill: Int,
    @ColorInt val accentText: Int,
    @ColorInt val accentInk: Int,
    @ColorInt val accentSoft: Int,
    @ColorInt val moon: Int,
    @ColorInt val positive: Int,
    @ColorInt val danger: Int,
    @ColorInt val borderHairline: Int,
    @ColorInt val scrim: Int,
    @ColorInt val focusRing: Int,
    val isNight: Boolean,
) {
    /** Elevation shadows are cast in ink rather than pure black, mirroring
     *  the iOS `InkShadow` tokens: a warm cast on paper, full black at night
     *  where a tinted shadow would disappear into the ground. */
    @get:ColorInt
    val shadow: Int get() = if (isNight) 0xFF000000.toInt() else 0xFF1E1911.toInt()

    companion object {
        val Day = InkPalette(
            bgApp = 0xFFF6F1E8.toInt(),        // paper-1
            bgSurface = 0xFFFBF8F2.toInt(),    // paper-0
            bgRaised = 0xFFFFFEFA.toInt(),
            bgReading = 0xFFF4EEE1.toInt(),
            bgRecessed = 0xFFEFE7D9.toInt(),   // paper-2
            textDisplay = 0xFF241F17.toInt(),  // ink-1
            textBody = 0xFF2C261D.toInt(),
            // ink-2, darkened from the design's #6B6255 to buy back the gap
            // that raising ink-3 to the AA floor closed: the two were L+0.014
            // apart, which renders as one level. Day paper has less headroom
            // above the floor than night, so the separation has to come out
            // of secondary.
            textSecondary = 0xFF60584C.toInt(),
            // ink-3, darkened from the design's #9A9083: at 2.6:1 it fell
            // under the legibility floor for captions, page numbers and
            // search placeholders. Measured on bgRecessed (4.52), the darkest
            // ground, not the kindest.
            textTertiary = 0xFF70675B.toInt(),
            // Three accent roles, because one amber cannot be both a fill and
            // an ink on cream paper. A filled surface only has to be dark
            // enough to carry its own label, and sitting near that floor is
            // what keeps it reading amber rather than brown; a glyph is thin
            // strokes on pale ground and has to go darker still.
            accent = 0xFFB4863B.toInt(),       // amber: brand mark, fills with no label
            accentFill = 0xFF8F6829.toInt(),   // --amber-deep; 4.8:1 under accentInk
            accentText = 0xFF7F5A1E.toInt(),   // 4.5:1+ on every day ground
            accentInk = 0xFFFBF8F2.toInt(),
            accentSoft = 0x1FB4863B,           // amber 12%
            moon = 0xFF8E97A6.toInt(),
            positive = 0xFF557153.toInt(),
            danger = 0xFF9C4A38.toInt(),
            borderHairline = 0x17241F17,       // ink-1 9%
            scrim = 0x6618140E,                // 40%
            focusRing = 0x59B4863B,            // amber 35%
            isNight = false,
        )

        val Night = InkPalette(
            bgApp = 0xFF191713.toInt(),
            bgSurface = 0xFF211E18.toInt(),
            bgRaised = 0xFF2A261F.toInt(),
            bgReading = 0xFF1D1B16.toInt(),
            bgRecessed = 0xFF14120E.toInt(),
            textDisplay = 0xFFEEE6D6.toInt(),
            textBody = 0xFFE2D9C6.toInt(),
            textSecondary = 0xFFA89D8C.toInt(),
            // Lightened to clear AA on bgRaised (4.52), the lightest night ground.
            textTertiary = 0xFF948C7D.toInt(),
            // Lamplight amber on near-black: fill and ink want the same value
            // here, so all three roles collapse and night is unaffected by
            // the day split.
            accent = 0xFFD9AE63.toInt(),
            accentFill = 0xFFD9AE63.toInt(),
            accentText = 0xFFD9AE63.toInt(),
            accentInk = 0xFF241F17.toInt(),
            accentSoft = 0x24D9AE63,           // amber 14%
            moon = 0xFFA9B2C0.toInt(),
            positive = 0xFF7E9B7B.toInt(),
            danger = 0xFFC07660.toInt(),
            borderHairline = 0x17EEE6D6,       // 9%
            scrim = 0x8C0A0907.toInt(),        // 55%
            focusRing = 0x59D9AE63,            // 35%
            isNight = true,
        )

        /**
         * The palette [fraction] of the way from [Day] to [Night]; the
         * day/night cross-fade samples this once per frame. [isNight]
         * follows the destination so text contrast decisions flip at once.
         */
        fun lerp(fraction: Float, night: Boolean): InkPalette {
            if (fraction <= 0f) return Day.copy(isNight = night)
            if (fraction >= 1f) return Night.copy(isNight = night)
            val a = Day
            val b = Night
            fun c(x: Int, y: Int) = lerpArgb(x, y, fraction)
            return InkPalette(
                bgApp = c(a.bgApp, b.bgApp),
                bgSurface = c(a.bgSurface, b.bgSurface),
                bgRaised = c(a.bgRaised, b.bgRaised),
                bgReading = c(a.bgReading, b.bgReading),
                bgRecessed = c(a.bgRecessed, b.bgRecessed),
                textDisplay = c(a.textDisplay, b.textDisplay),
                textBody = c(a.textBody, b.textBody),
                textSecondary = c(a.textSecondary, b.textSecondary),
                textTertiary = c(a.textTertiary, b.textTertiary),
                accent = c(a.accent, b.accent),
                accentFill = c(a.accentFill, b.accentFill),
                accentText = c(a.accentText, b.accentText),
                accentInk = c(a.accentInk, b.accentInk),
                accentSoft = c(a.accentSoft, b.accentSoft),
                moon = c(a.moon, b.moon),
                positive = c(a.positive, b.positive),
                danger = c(a.danger, b.danger),
                borderHairline = c(a.borderHairline, b.borderHairline),
                scrim = c(a.scrim, b.scrim),
                focusRing = c(a.focusRing, b.focusRing),
                isNight = night,
            )
        }
    }
}

/** Per-channel linear blend of two ARGB colors. */
@ColorInt
fun lerpArgb(@ColorInt from: Int, @ColorInt to: Int, fraction: Float): Int {
    fun ch(shift: Int): Int {
        val a = (from ushr shift) and 0xFF
        val b = (to ushr shift) and 0xFF
        return (a + (b - a) * fraction + 0.5f).toInt().coerceIn(0, 255) shl shift
    }
    return ch(24) or ch(16) or ch(8) or ch(0)
}

/** [color] with its alpha replaced by [alpha] (0..1). */
@ColorInt
fun withAlpha(@ColorInt color: Int, alpha: Float): Int =
    ((alpha.coerceIn(0f, 1f) * 255f + 0.5f).toInt() shl 24) or (color and 0x00FFFFFF)
