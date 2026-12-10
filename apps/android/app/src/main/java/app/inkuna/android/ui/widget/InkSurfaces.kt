package app.inkuna.android.ui.widget

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Paint
import android.view.Gravity
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.annotation.DrawableRes
import app.inkuna.android.ui.theme.InkText
import app.inkuna.android.ui.theme.bindPalette
import app.inkuna.android.ui.theme.textStyle
import app.inkuna.android.ui.theme.withAlpha
import app.inkuna.android.ui.view.PILL_RADIUS
import app.inkuna.android.ui.view.dp
import app.inkuna.android.ui.view.dpF
import app.inkuna.android.ui.view.inkShadow
import app.inkuna.android.ui.view.roundedFill
import app.inkuna.android.ui.view.roundedOutline

/** Surface, shadow and clip: the grouped-list card of the settings sheets
 *  (Account, reader Customize). Add rows and [GroupHairline]s to it. */
class GroupCard(context: Context) : LinearLayout(context) {
    private val fill = roundedFill(0, dpF(16f))

    init {
        orientation = VERTICAL
        background = fill
        roundedOutline(dpF(16f))
        bindPalette {
            fill.setColor(it.bgSurface)
            inkShadow(4f, it)
        }
    }
}

/** The grouped card's inset hairline between rows: one physical pixel. */
class GroupHairline(context: Context) : View(context) {
    private val paint = Paint()

    init {
        bindPalette {
            paint.color = it.borderHairline
            invalidate()
        }
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        setMeasuredDimension(MeasureSpec.getSize(widthMeasureSpec), 1)
    }

    override fun onDraw(canvas: Canvas) {
        canvas.drawRect(dpF(16f), 0f, width.toFloat(), height.toFloat(), paint)
    }
}

/**
 * Transient confirmation pill ("Bookmark placed."), ink-dark in both
 * themes. Announced, not just shown: the confirmation is the only signal
 * that the action landed.
 */
class InkToast(context: Context) : LinearLayout(context) {
    private val icon = ImageView(context)
    private val label = TextView(context).apply {
        textStyle(InkText.label)
        setTextColor(0xFFF2EBDD.toInt())
    }

    init {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        background = roundedFill(withAlpha(0xFF241F17.toInt(), 0.92f), PILL_RADIUS)
        roundedOutline(PILL_RADIUS, clip = false)
        setPadding(dp(18), dp(10), dp(18), dp(10))
        addView(icon, LayoutParams(dp(17), dp(17)).apply { marginEnd = dp(10) })
        addView(label)
        accessibilityLiveRegion = ACCESSIBILITY_LIVE_REGION_POLITE
        bindPalette {
            icon.imageTintList = ColorStateList.valueOf(it.accent)
            inkShadow(10f, it)
        }
    }

    fun show(text: CharSequence, @DrawableRes iconRes: Int) {
        icon.setImageResource(iconRes)
        label.text = text
    }
}
