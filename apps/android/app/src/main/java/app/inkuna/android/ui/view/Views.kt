package app.inkuna.android.ui.view

import android.content.Context
import android.graphics.Outline
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import androidx.annotation.ColorInt
import androidx.fragment.app.Fragment
import app.inkuna.android.ui.theme.InkPalette
import kotlin.math.roundToInt

/** Density-independent pixels to whole pixels, rounded as Compose does. */
fun Context.dp(value: Float): Int =
    TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, value, resources.displayMetrics).roundToInt()

fun Context.dp(value: Int): Int = dp(value.toFloat())

fun Context.dpF(value: Float): Float =
    TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, value, resources.displayMetrics)

fun View.dp(value: Float): Int = context.dp(value)

fun View.dp(value: Int): Int = context.dp(value)

fun View.dpF(value: Float): Float = context.dpF(value)

fun Fragment.dp(value: Int): Int = requireContext().dp(value)

fun Fragment.dpF(value: Float): Float = requireContext().dpF(value)

const val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
const val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT

/** A flat rounded fill, the background of every pill and card. Radius in
 *  px; a radius past half the height reads as a pill. */
fun roundedFill(@ColorInt color: Int, radiusPx: Float): GradientDrawable =
    GradientDrawable().apply {
        shape = GradientDrawable.RECTANGLE
        cornerRadius = radiusPx
        setColor(color)
    }

/** A pill's radius: large enough for any height the design uses. */
const val PILL_RADIUS = 10_000f

/** Clips to a rounded rectangle and casts the outline shadow from it. */
class RoundedOutline(private val radiusPx: Float) : ViewOutlineProvider() {
    override fun getOutline(view: View, outline: Outline) {
        val radius = radiusPx.coerceAtMost(minOf(view.width, view.height) / 2f)
        outline.setRoundRect(0, 0, view.width, view.height, radius)
    }
}

/** Gives the view a rounded outline (clip + shadow shape) of [radiusPx]. */
fun View.roundedOutline(radiusPx: Float, clip: Boolean = true) {
    outlineProvider = RoundedOutline(radiusPx)
    clipToOutline = clip
}

/**
 * Elevation shadow in ink rather than pure black, mirroring the iOS
 * `InkShadow` tokens (see [InkPalette.shadow]). Pair with [roundedOutline]
 * so the shadow follows the shape.
 */
fun View.inkShadow(elevationDp: Float, palette: InkPalette) {
    elevation = dpF(elevationDp)
    outlineAmbientShadowColor = palette.shadow
    outlineSpotShadowColor = palette.shadow
}
