package app.inkuna.android.ui.nav

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.view.View
import android.widget.FrameLayout

/**
 * The navigator's fragment container, with a switchable draw order for a
 * leaving screen.
 *
 * A plain ViewGroup always draws a disappearing (animating-out) child last,
 * on top; FragmentContainerView always draws it first, and its switch is
 * library-internal. A push wants the leaving screen under the arriving one
 * and a pop wants it over, so this tracks the children the fragment manager
 * marks as transitioning and draws them on whichever side the navigator
 * asks for.
 */
@SuppressLint("ViewConstructor")
class NavContainer(context: Context) : FrameLayout(context) {

    var drawDisappearingViewsFirst = true

    private val disappearing = ArrayList<View>()
    private var drawingFirst = false

    override fun startViewTransition(view: View) {
        if (view.parent === this) disappearing.add(view)
        super.startViewTransition(view)
    }

    override fun endViewTransition(view: View) {
        disappearing.remove(view)
        super.endViewTransition(view)
    }

    override fun dispatchDraw(canvas: Canvas) {
        if (drawDisappearingViewsFirst && disappearing.isNotEmpty()) {
            drawingFirst = true
            val time = drawingTime
            for (view in disappearing.toList()) super.drawChild(canvas, view, time)
            drawingFirst = false
        }
        super.dispatchDraw(canvas)
    }

    override fun drawChild(canvas: Canvas, child: View, drawingTime: Long): Boolean {
        // Already drawn underneath in dispatchDraw.
        if (drawDisappearingViewsFirst && !drawingFirst && child in disappearing) return false
        return super.drawChild(canvas, child, drawingTime)
    }
}
