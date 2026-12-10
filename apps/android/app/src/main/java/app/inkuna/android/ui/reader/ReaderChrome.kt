package app.inkuna.android.ui.reader

import android.annotation.SuppressLint
import android.content.Context
import android.content.res.ColorStateList
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.annotation.DrawableRes
import app.inkuna.android.R
import app.inkuna.android.ui.theme.InkEasing
import app.inkuna.android.ui.theme.InkMotion
import app.inkuna.android.ui.theme.InkPalette
import app.inkuna.android.ui.theme.InkText
import app.inkuna.android.ui.theme.bindPalette
import app.inkuna.android.ui.theme.textStyle
import app.inkuna.android.ui.theme.withAlpha
import app.inkuna.android.ui.view.PILL_RADIUS
import app.inkuna.android.ui.view.WRAP
import app.inkuna.android.ui.view.dp
import app.inkuna.android.ui.view.inkShadow
import app.inkuna.android.ui.view.roundedFill
import app.inkuna.android.ui.view.roundedOutline
import app.inkuna.android.ui.widget.InkButton
import app.inkuna.android.ui.widget.InkButtonSize
import app.inkuna.core.Coordinate
import kotlin.math.roundToInt

/** The glass fill of the reader's floating controls: raised ink, just shy
 *  of opaque, with the design's 6dp shadow. */
private fun View.glass(palette: InkPalette, fill: android.graphics.drawable.GradientDrawable) {
    fill.setColor(withAlpha(palette.bgRaised, 0.97f))
    inkShadow(6f, palette)
}

/** Press feedback for the glass controls: a quiet scale, no ripple. */
private fun View.pressScale(pressed: Boolean, scale: Float, alpha: Float = 1f) {
    animate().scaleX(if (pressed) scale else 1f).scaleY(if (pressed) scale else 1f)
        .alpha(if (pressed) alpha else 1f)
        .setDuration(InkMotion.durFast.toLong())
        .setInterpolator(InkEasing.quiet)
        .start()
}

/** 46dp circular glass control used by the reader's floating chrome. */
@SuppressLint("ViewConstructor")
internal class ReaderGlassButton(context: Context, @DrawableRes icon: Int, label: String) : FrameLayout(context) {
    private val image = ImageView(context).apply { importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO }
    private val fill = roundedFill(0, PILL_RADIUS)

    init {
        background = fill
        roundedOutline(PILL_RADIUS, clip = false)
        isClickable = true
        isFocusable = true
        addView(image, LayoutParams(dp(20), dp(20), Gravity.CENTER))
        setIcon(icon, label)
        bindPalette {
            glass(it, fill)
            image.imageTintList = ColorStateList.valueOf(it.textDisplay)
        }
    }

    fun setIcon(@DrawableRes icon: Int, label: String) {
        image.setImageResource(icon)
        contentDescription = label
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val side = MeasureSpec.makeMeasureSpec(dp(46), MeasureSpec.EXACTLY)
        super.onMeasure(side, side)
    }

    override fun setPressed(pressed: Boolean) {
        super.setPressed(pressed)
        pressScale(pressed, 0.97f)
    }

    override fun getAccessibilityClassName(): CharSequence = Button::class.java.name
}

/** Wide glass pill in the reading menu: label left, quiet icon right. */
@SuppressLint("ViewConstructor")
internal class ReaderMenuPill(context: Context, @DrawableRes icon: Int) : LinearLayout(context) {
    val label = TextView(context).apply { textStyle(InkText.ui) }
    private val image = ImageView(context).apply {
        setImageResource(icon)
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }
    private val fill = roundedFill(0, PILL_RADIUS)

    init {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        background = fill
        roundedOutline(PILL_RADIUS, clip = false)
        minimumWidth = dp(198)
        setPaddingRelative(dp(18), dp(13), dp(15), dp(13))
        isClickable = true
        isFocusable = true
        addView(label, LayoutParams(0, WRAP, 1f))
        addView(image, LayoutParams(dp(20), dp(20)).apply { marginStart = dp(14) })
        bindPalette {
            glass(it, fill)
            label.setTextColor(it.textDisplay)
            image.imageTintList = ColorStateList.valueOf(it.textSecondary)
        }
    }

    override fun setPressed(pressed: Boolean) {
        super.setPressed(pressed)
        pressScale(pressed, 0.98f, 0.85f)
    }

    override fun getAccessibilityClassName(): CharSequence = Button::class.java.name
}

/** The centered message (and retry) for a book that would not open. */
internal fun readerOpenFailed(context: Context, message: String, foreground: Int, onRetry: (() -> Unit)?): View =
    LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER_HORIZONTAL
        setPadding(dp(40), 0, dp(40), 0)
        addView(TextView(context).apply {
            textStyle(InkText.reading)
            gravity = Gravity.CENTER_HORIZONTAL
            text = message
            setTextColor(withAlpha(foreground, 0.75f))
        })
        if (onRetry != null) {
            addView(InkButton(context, size = InkButtonSize.Small).apply {
                text = context.getString(R.string.reader_retry)
                setOnClickListener { onRetry() }
            }, LinearLayout.LayoutParams(WRAP, WRAP).apply { topMargin = dp(18) - dp(8) })
        }
    }

/** Pure percent over an already-read position/count pair; no FFI crossings. */
internal fun readerPercent(book: ReaderViewModel.ReaderBook, position: UInt?, count: UInt?): Int {
    if (position == null || count == null) return (book.publication.progression * 100).roundToInt().coerceIn(0, 100)
    return (position.toDouble() / count.coerceAtLeast(1u).toDouble() * 100).roundToInt().coerceIn(0, 100)
}

internal fun readerPageInfo(context: Context, book: ReaderViewModel.ReaderBook, position: UInt?, count: UInt?): String =
    if (position != null && count != null) {
        val args = ReaderPositionFormat.resourceArgs(position, count)
        context.getString(R.string.reader_page_info, args[0], args[1], readerPercent(book, position, count))
    } else {
        context.getString(R.string.reader_percent, readerPercent(book, null, null))
    }

/**
 * The single position/count snapshot a coordinate resolves to: exactly one
 * positionOf plus one positionCount FFI crossing, from which every consumer
 * derives page info and percent without crossing again.
 */
internal fun readerPositionSnapshot(
    book: ReaderViewModel.ReaderBook,
    coordinate: Coordinate?,
): Pair<UInt?, UInt?> {
    val position = coordinate?.let { runCatching { book.session.positionOf(it) }.getOrNull() }
    return position to position?.let { book.session.positionCount() }
}

internal object ReaderPositionFormat {
    fun resourceArgs(position: UInt, count: UInt): List<Int> = listOf(position.toInt(), count.toInt())

    /**
     * The single-argument form, for a "p. N" resource with no count beside it.
     *
     * Passing a bare [UInt] to `getString` boxes it as `kotlin.UInt`, which
     * `String.format` cannot render with `%d`: it throws
     * `IllegalFormatConversionException`. Every core position crosses into
     * a resource through here.
     */
    fun resourceArg(position: UInt): Int = position.toInt()
}

internal enum class ReaderToast { BookmarkPlaced, LinkFailed }
