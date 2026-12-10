package app.inkuna.android.ui.widget

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.view.Gravity
import android.view.View
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.Button
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.annotation.DrawableRes
import androidx.appcompat.widget.AppCompatTextView
import androidx.core.content.ContextCompat
import app.inkuna.android.ui.theme.InkEasing
import app.inkuna.android.ui.theme.InkMotion
import app.inkuna.android.ui.theme.InkPalette
import app.inkuna.android.ui.theme.InkText
import app.inkuna.android.ui.theme.InkThemeController
import app.inkuna.android.ui.theme.bindPalette
import app.inkuna.android.ui.theme.lerpArgb
import app.inkuna.android.ui.theme.textStyle
import app.inkuna.android.ui.view.PILL_RADIUS
import app.inkuna.android.ui.view.WRAP
import app.inkuna.android.ui.view.dp
import app.inkuna.android.ui.view.dpF
import app.inkuna.android.ui.view.roundedFill

/** [Recessed]: a quiet pill on the recessed ground (the reader's
 *  Customize / Reset buttons). [Danger]: destructive ink on no ground; a
 *  filled red pill would outweigh every amber one it sits beside. */
enum class InkButtonVariant { Primary, Secondary, Ghost, Recessed, Danger }
enum class InkButtonSize { Small, Medium, Large }

/**
 * Pill button from the design system: quiet press scale, no bounce.
 *
 * The view is at least 48dp tall, the Android touch floor; the drawn pill
 * keeps the design's own height and sits centered inside it, so Small and
 * Medium pills look as designed and still take a thumb.
 */
@SuppressLint("ViewConstructor")
class InkButton(
    context: Context,
    private val variant: InkButtonVariant = InkButtonVariant.Primary,
    size: InkButtonSize = InkButtonSize.Medium,
) : FrameLayout(context) {

    private val pill = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        val (h, v) = when (size) {
            InkButtonSize.Small -> 14 to 7
            InkButtonSize.Medium -> 20 to 10
            InkButtonSize.Large -> 26 to 14
        }
        setPadding(dp(h), dp(v), dp(h), dp(v))
    }
    private val icon = ImageView(context).apply { visibility = GONE }
    private val label = TextView(context).apply {
        textStyle(if (size == InkButtonSize.Small) InkText.label else InkText.ui)
        maxLines = 1
    }
    private val fill = roundedFill(0, PILL_RADIUS)

    init {
        minimumHeight = dp(48)
        pill.background = fill
        pill.addView(icon, LinearLayout.LayoutParams(dp(18), dp(18)).apply { marginEnd = dp(8) })
        pill.addView(label)
        addView(pill, LayoutParams(WRAP, WRAP, Gravity.CENTER))
        isClickable = true
        isFocusable = true
        bindPalette { apply(it) }
    }

    var text: CharSequence
        get() = label.text
        set(value) {
            label.text = value
        }

    fun setIcon(@DrawableRes res: Int?) {
        if (res == null) {
            icon.visibility = GONE
        } else {
            icon.setImageResource(res)
            icon.visibility = VISIBLE
        }
    }

    /** Stretches the pill to the button's width, content centered: for a
     *  stack of capsules that read as one unit. */
    fun fillWidth() {
        pill.gravity = Gravity.CENTER
        pill.layoutParams = LayoutParams(app.inkuna.android.ui.view.MATCH, WRAP, Gravity.CENTER)
    }

    override fun setEnabled(enabled: Boolean) {
        super.setEnabled(enabled)
        pill.alpha = if (enabled) 1f else 0.4f
    }

    override fun setPressed(pressed: Boolean) {
        super.setPressed(pressed)
        val scale = if (pressed && isEnabled) 0.97f else 1f
        pill.animate().scaleX(scale).scaleY(scale)
            .setDuration(InkMotion.durFast.toLong())
            .setInterpolator(InkEasing.quiet)
            .start()
    }

    override fun getAccessibilityClassName(): CharSequence = Button::class.java.name

    private fun apply(ink: InkPalette) {
        val (container, content) = when (variant) {
            InkButtonVariant.Primary -> ink.accentFill to ink.accentInk
            InkButtonVariant.Secondary -> ink.accentSoft to ink.accentText
            InkButtonVariant.Ghost -> 0 to ink.textBody
            InkButtonVariant.Recessed -> ink.bgRecessed to ink.textDisplay
            InkButtonVariant.Danger -> 0 to ink.danger
        }
        fill.setColor(container)
        label.setTextColor(content)
        icon.imageTintList = ColorStateList.valueOf(content)
    }
}

/** Filter chip: accent-filled when selected, hairline outline otherwise. */
class InkChip(context: Context) : FrameLayout(context) {

    private val pill = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(14), dp(7), dp(14), dp(7))
    }
    private val icon = ImageView(context).apply { visibility = GONE }
    private val label = TextView(context).apply {
        textStyle(InkText.label)
        maxLines = 1
    }
    private val fill = GradientDrawable().apply { cornerRadius = PILL_RADIUS }
    private var fraction = 0f
    private var animator: ValueAnimator? = null

    init {
        // The pill stays the design's height; the hit area is the 48dp
        // Android floor around it.
        minimumHeight = dp(48)
        pill.background = fill
        pill.addView(icon, LinearLayout.LayoutParams(dp(16), dp(16)).apply { marginEnd = dp(6) })
        pill.addView(label)
        addView(pill, LayoutParams(WRAP, WRAP, Gravity.CENTER))
        isClickable = true
        isFocusable = true
        bindPalette { paint(it) }
    }

    var text: CharSequence
        get() = label.text
        set(value) {
            label.text = value
        }

    fun setIcon(@DrawableRes res: Int?) {
        if (res == null) {
            icon.visibility = GONE
        } else {
            icon.setImageResource(res)
            icon.visibility = VISIBLE
        }
    }

    override fun setSelected(selected: Boolean) {
        val changed = selected != isSelected
        super.setSelected(selected)
        val target = if (selected) 1f else 0f
        animator?.cancel()
        if (!changed || !isAttachedToWindow) {
            fraction = target
            paint(InkThemeController.palette)
            return
        }
        animator = ValueAnimator.ofFloat(fraction, target).apply {
            duration = InkMotion.durFast.toLong()
            interpolator = InkEasing.quiet
            addUpdateListener {
                fraction = it.animatedValue as Float
                paint(InkThemeController.palette)
            }
            start()
        }
    }

    // A filter reads as a choice, not a command: TalkBack must hear which
    // chip is active.
    override fun onInitializeAccessibilityNodeInfo(info: AccessibilityNodeInfo) {
        super.onInitializeAccessibilityNodeInfo(info)
        info.isCheckable = true
        info.isChecked = isSelected
    }

    private fun paint(ink: InkPalette) {
        fill.setColor(lerpArgb(ink.bgSurface, ink.accentFill, fraction))
        fill.setStroke(dp(1), lerpArgb(ink.borderHairline, 0, fraction))
        val fg = lerpArgb(ink.textSecondary, ink.accentInk, fraction)
        label.setTextColor(fg)
        icon.imageTintList = ColorStateList.valueOf(fg)
    }
}

/**
 * Bare circular icon button; accent-tinted soft fill when active. A 48dp
 * hit area around a [sizeDp] circle, with a circular ripple.
 */
@SuppressLint("ViewConstructor")
class InkIconButton(
    context: Context,
    @DrawableRes iconRes: Int,
    private val sizeDp: Int = 40,
    iconSizeDp: Int = 22,
) : View(context) {

    private var icon: Drawable = ContextCompat.getDrawable(context, iconRes)!!.mutate()
    private val iconSize = dp(iconSizeDp)
    private val circle = Paint(Paint.ANTI_ALIAS_FLAG)
    private var palette = InkThemeController.palette

    /** Overrides the palette's ink; null follows [active]. */
    var tint: Int? = null
        set(value) {
            field = value
            applyTint()
        }

    var active = false
        set(value) {
            field = value
            applyTint()
            invalidate()
        }

    init {
        isClickable = true
        isFocusable = true
        foreground = RippleDrawable(ColorStateList.valueOf(0x1F000000), null, null).apply {
            radius = dp(sizeDp) / 2
        }
        bindPalette {
            palette = it
            applyTint()
            invalidate()
        }
    }

    fun setIcon(@DrawableRes res: Int) {
        icon = ContextCompat.getDrawable(context, res)!!.mutate()
        placeIcon(width, height)
        applyTint()
        invalidate()
    }

    private fun applyTint() {
        icon.setTint(tint ?: if (active) palette.accentText else palette.textBody)
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val side = maxOf(dp(48), dp(sizeDp))
        setMeasuredDimension(resolveSize(side, widthMeasureSpec), resolveSize(side, heightMeasureSpec))
    }

    private fun placeIcon(w: Int, h: Int) {
        val cx = w / 2
        val cy = h / 2
        icon.setBounds(cx - iconSize / 2, cy - iconSize / 2, cx + iconSize / 2, cy + iconSize / 2)
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        placeIcon(w, h)
        val cx = w / 2
        val cy = h / 2
        val r = dp(sizeDp) / 2
        foreground?.setHotspotBounds(cx - r, cy - r, cx + r, cy + r)
    }

    override fun onDraw(canvas: Canvas) {
        if (active) {
            circle.color = palette.accentSoft
            canvas.drawCircle(width / 2f, height / 2f, dpF(sizeDp / 2f), circle)
        }
        icon.draw(canvas)
    }

    override fun getAccessibilityClassName(): CharSequence = Button::class.java.name
}

/** Thin reading-progress bar: 3dp track, accent fill, settling animation. */
class InkProgressBar(context: Context) : View(context) {

    private val track = Paint(Paint.ANTI_ALIAS_FLAG)
    private val bar = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rect = RectF()
    private var fraction = 0f
    private var animator: ValueAnimator? = null

    init {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        bindPalette {
            track.color = it.bgRecessed
            bar.color = it.accent
            invalidate()
        }
    }

    /** 0..100; animates from wherever the bar stands. */
    fun setProgress(progress: Int, animate: Boolean = true) {
        val target = progress.coerceIn(0, 100) / 100f
        animator?.cancel()
        if (!animate || !isAttachedToWindow) {
            fraction = target
            invalidate()
            return
        }
        animator = ValueAnimator.ofFloat(fraction, target).apply {
            duration = InkMotion.durSlow.toLong()
            interpolator = InkEasing.page
            addUpdateListener {
                fraction = it.animatedValue as Float
                invalidate()
            }
            start()
        }
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        setMeasuredDimension(MeasureSpec.getSize(widthMeasureSpec), dp(3))
    }

    override fun onDraw(canvas: Canvas) {
        val r = height / 2f
        rect.set(0f, 0f, width.toFloat(), height.toFloat())
        canvas.drawRoundRect(rect, r, r, track)
        if (fraction > 0f) {
            rect.right = width * fraction
            canvas.drawRoundRect(rect, r, r, bar)
        }
    }
}

/**
 * Recessed pill segmented control with a raised selected segment.
 * Addressed by index, never by label: two segments can share a translation.
 */
class InkSegmentedControl(context: Context) : LinearLayout(context) {

    var onSelect: ((Int) -> Unit)? = null
    private val track = roundedFill(0, PILL_RADIUS)
    private var selectedIndex = 0

    init {
        orientation = HORIZONTAL
        background = track
        setPadding(dp(3), dp(3), dp(3), dp(3))
        bindPalette { ink ->
            track.setColor(ink.bgRecessed)
            for (i in 0 until childCount) paintSegment(getChildAt(i) as Segment, i == selectedIndex, ink)
        }
    }

    fun setOptions(options: List<String>, selected: Int) {
        removeAllViews()
        options.forEachIndexed { index, option ->
            val segment = Segment(context).apply {
                text = option
                setOnClickListener { onSelect?.invoke(index) }
            }
            addView(segment, LayoutParams(0, WRAP, 1f).apply { if (index > 0) marginStart = dp(2) })
        }
        select(selected)
    }

    fun select(index: Int) {
        selectedIndex = index
        val ink = InkThemeController.palette
        for (i in 0 until childCount) paintSegment(getChildAt(i) as Segment, i == index, ink)
    }

    private fun paintSegment(segment: Segment, selected: Boolean, ink: InkPalette) {
        segment.isSelected = selected
        segment.fill.setColor(if (selected) ink.bgRaised else 0)
        segment.setTextColor(if (selected) ink.textBody else ink.textSecondary)
        segment.elevation = if (selected) dpF(1f) else 0f
        segment.outlineAmbientShadowColor = ink.shadow
        segment.outlineSpotShadowColor = ink.shadow
    }

    private class Segment(context: Context) : AppCompatTextView(context) {
        val fill = roundedFill(0, PILL_RADIUS)

        init {
            textStyle(InkText.label)
            gravity = Gravity.CENTER
            minHeight = dp(48)
            setPadding(0, dp(7), 0, dp(7))
            background = fill
            maxLines = 1
        }

        override fun onInitializeAccessibilityNodeInfo(info: AccessibilityNodeInfo) {
            super.onInitializeAccessibilityNodeInfo(info)
            info.isCheckable = true
            info.isChecked = isSelected
        }
    }
}

/** The palette's switch colors: amber track when on, raised rail when off. */
fun com.google.android.material.materialswitch.MaterialSwitch.inkColors() {
    val states = arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf())
    bindPalette { ink ->
        trackTintList = ColorStateList(states, intArrayOf(ink.accentFill, ink.bgRaised))
        thumbTintList = ColorStateList(states, intArrayOf(ink.accentInk, ink.textTertiary))
        trackDecorationTintList = ColorStateList(states, intArrayOf(0, ink.textTertiary))
    }
}
