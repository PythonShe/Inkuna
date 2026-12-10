package app.inkuna.android.ui.theme

import android.graphics.Typeface
import android.util.TypedValue
import android.view.animation.PathInterpolator
import android.widget.TextView
import kotlin.math.roundToInt

/**
 * A type-scale entry for the View layer (tokens/typography.css). Families
 * are the platform's, as on iOS (New York/SF): system serif falls back to
 * Noto Serif CJK for Han text, which a bundled Latin serif would break.
 */
class InkTextStyle(
    val serif: Boolean,
    val weight: Int,
    val sizeSp: Float,
    val lineHeightSp: Float,
    val letterSpacingEm: Float = 0f,
) {
    val typeface: Typeface by lazy {
        Typeface.create(if (serif) Typeface.SERIF else Typeface.SANS_SERIF, weight, false)
    }

    fun copy(weight: Int = this.weight) = InkTextStyle(serif, weight, sizeSp, lineHeightSp, letterSpacingEm)
}

object InkText {
    /** 40sp hero/screen titles */
    val display = InkTextStyle(serif = true, weight = 300, sizeSp = 40f, lineHeightSp = 46f)

    /** 28sp section titles */
    val title = InkTextStyle(serif = true, weight = 400, sizeSp = 28f, lineHeightSp = 34f)

    /** 22sp in-screen section titles (design 1.4rem) */
    val sectionTitle = InkTextStyle(serif = true, weight = 400, sizeSp = 22f, lineHeightSp = 28f)

    /** 30sp book-detail title, stat numerals */
    val displaySmall = InkTextStyle(serif = true, weight = 300, sizeSp = 30f, lineHeightSp = 36f)

    /** 20sp card/book titles */
    val heading = InkTextStyle(serif = true, weight = 500, sizeSp = 20f, lineHeightSp = 26f)

    /** 17sp book body */
    val reading = InkTextStyle(serif = true, weight = 400, sizeSp = 17f, lineHeightSp = 28f)

    /** 15sp UI labels */
    val ui = InkTextStyle(serif = false, weight = 500, sizeSp = 15f, lineHeightSp = 21f)

    /** 13sp secondary UI */
    val label = InkTextStyle(serif = false, weight = 500, sizeSp = 13f, lineHeightSp = 18f)

    /** 12sp metadata */
    val caption = InkTextStyle(serif = false, weight = 400, sizeSp = 12f, lineHeightSp = 16f)

    /** Uppercase eyebrow labels: caption + wide tracking (--tracking-caps) */
    val eyebrow = InkTextStyle(serif = false, weight = 400, sizeSp = 12f, lineHeightSp = 16f, letterSpacingEm = 0.08f)
}

/**
 * Sets family, size, line height and tracking from [style]. Font padding is
 * off so text sits on the same metrics Compose used, and the fixed line
 * height keeps a Han line exactly as tall as a Latin one in the design's
 * fixed-height rows.
 */
fun TextView.textStyle(style: InkTextStyle) {
    typeface = style.typeface
    setTextSize(TypedValue.COMPLEX_UNIT_SP, style.sizeSp)
    includeFontPadding = false
    letterSpacing = style.letterSpacingEm
    lineHeight = TypedValue.applyDimension(
        TypedValue.COMPLEX_UNIT_SP,
        style.lineHeightSp,
        resources.displayMetrics,
    ).roundToInt()
}

/** View-side curves for the motion tokens in [InkMotion]. */
object InkEasing {
    /** Default fades, color changes */
    val quiet get() = PathInterpolator(0.4f, 0f, 0.2f, 1f)

    /** Page turns, sheets, pushes */
    val page get() = PathInterpolator(0.22f, 1f, 0.36f, 1f)
}
