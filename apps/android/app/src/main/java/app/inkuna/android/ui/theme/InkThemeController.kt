package app.inkuna.android.ui.theme

import android.animation.ValueAnimator
import android.view.View
import androidx.annotation.MainThread
import app.inkuna.android.R
import kotlin.math.abs

/**
 * The live app palette for the View layer, and the day/night cross-fade.
 *
 * One process-wide [palette], because the reading theme is one setting for
 * every window. A flip runs a single [ValueAnimator] that re-samples
 * [InkPalette.lerp] once per frame and hands the result to every bound view
 * ([bindPalette]); interaction stays live during the fade, as on iOS, where
 * the window cross-fades. Main thread only.
 */
@MainThread
object InkThemeController {

    var palette: InkPalette = InkPalette.Day
        private set

    var isNight: Boolean = false
        private set

    private var fraction = 0f
    private var animator: ValueAnimator? = null
    private val listeners = LinkedHashSet<PaletteListener>()

    fun interface PaletteListener {
        fun onPalette(palette: InkPalette)
    }

    /** Jumps to [night] without a fade: launch, before the first frame. */
    fun snapTo(night: Boolean) {
        animator?.cancel()
        animator = null
        isNight = night
        set(if (night) 1f else 0f)
    }

    /** Cross-fades to [night] over the medium duration, from wherever an
     *  interrupted fade had got to. */
    fun animateTo(night: Boolean) {
        if (night == isNight && animator == null) return
        isNight = night
        val target = if (night) 1f else 0f
        animator?.cancel()
        animator = ValueAnimator.ofFloat(fraction, target).apply {
            duration = (InkMotion.durMed * abs(target - fraction)).toLong().coerceAtLeast(1L)
            interpolator = InkEasing.quiet
            addUpdateListener { set(it.animatedValue as Float) }
            start()
        }
    }

    fun addListener(listener: PaletteListener) {
        listeners += listener
    }

    fun removeListener(listener: PaletteListener) {
        listeners -= listener
    }

    private fun set(value: Float) {
        fraction = value
        palette = InkPalette.lerp(value, isNight)
        if (value == 0f || value == 1f) animator = null
        // A listener may unbind itself (a view detaching mid-fade).
        for (listener in listeners.toTypedArray()) listener.onPalette(palette)
    }
}

/**
 * Applies the live palette to this view now and on every change while it
 * is attached, so a view never holds a listener (or a leak) past its
 * window. A view has slots: binding the same [slot] again replaces the
 * earlier binding (so a rebind never stacks), while helpers that color a
 * view for its caller (the text color of [app.inkuna.android.ui.widget.inkText])
 * use a slot of their own and survive the caller's own binding.
 */
fun View.bindPalette(slot: Int = 0, apply: (InkPalette) -> Unit) {
    val bindings = getTag(R.id.ink_palette_binding) as? PaletteBindings ?: PaletteBindings().also {
        setTag(R.id.ink_palette_binding, it)
        addOnAttachStateChangeListener(it)
        if (isAttachedToWindow) InkThemeController.addListener(it)
    }
    bindings.slots[slot] = apply
    apply(InkThemeController.palette)
}

/** The slot [app.inkuna.android.ui.widget.inkText] colors text through. */
const val PALETTE_SLOT_TEXT = 1

private class PaletteBindings : View.OnAttachStateChangeListener, InkThemeController.PaletteListener {
    val slots = LinkedHashMap<Int, (InkPalette) -> Unit>(2)

    override fun onViewAttachedToWindow(v: View) {
        InkThemeController.addListener(this)
        // The palette may have moved while the view sat in the back stack.
        onPalette(InkThemeController.palette)
    }

    override fun onViewDetachedFromWindow(v: View) {
        InkThemeController.removeListener(this)
    }

    override fun onPalette(palette: InkPalette) {
        for (apply in slots.values) apply(palette)
    }
}
