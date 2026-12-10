package app.inkuna.android.ui.widget

import android.content.Context
import android.view.Gravity
import android.widget.TextView
import app.inkuna.android.ui.theme.InkPalette
import app.inkuna.android.ui.theme.InkText
import app.inkuna.android.ui.theme.InkTextStyle
import app.inkuna.android.ui.theme.PALETTE_SLOT_TEXT
import app.inkuna.android.ui.theme.bindPalette
import app.inkuna.android.ui.theme.textStyle
import app.inkuna.android.ui.view.dp
import java.util.Locale

/** A TextView in [style] whose color follows the live palette. */
fun Context.inkText(
    style: InkTextStyle,
    text: CharSequence? = null,
    color: (InkPalette) -> Int,
): TextView = TextView(this).apply {
    textStyle(style)
    if (text != null) this.text = text
    bindPalette(PALETTE_SLOT_TEXT) { setTextColor(color(it)) }
}

/** Uppercase eyebrow label with caps tracking; locale-aware uppercasing. */
fun Context.eyebrowText(text: String): TextView =
    inkText(InkText.eyebrow, text.uppercase(Locale.getDefault())) { it.textSecondary }

fun Context.displayTitle(text: String): TextView =
    inkText(InkText.display, text) { it.textDisplay }.apply { isAccessibilityHeading = true }

fun Context.sectionTitle(text: String): TextView =
    inkText(InkText.sectionTitle, text) { it.textDisplay }.apply { isAccessibilityHeading = true }

/** Centered quiet empty state with 48dp of vertical breathing room. */
fun Context.emptyState(text: String? = null): TextView =
    inkText(InkText.reading, text) { it.textTertiary }.apply {
        gravity = Gravity.CENTER_HORIZONTAL
        setPadding(0, dp(48), 0, dp(48))
    }
