package app.inkuna.android.ui.widget

import android.content.Context
import android.view.MotionEvent
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.LinearLayout
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.widget.NestedScrollView
import app.inkuna.android.ui.view.MATCH
import app.inkuna.android.ui.view.WRAP
import app.inkuna.android.ui.view.dp

/**
 * Shared scaffold for the four tab screens: a vertical scroll with
 * page-margin gutters, 24dp of air below the status bar and 32dp above the
 * tab bar. Add rows to [content].
 *
 * Edge-to-edge means the keyboard is an inset, not a window resize, so the
 * bottom padding grows by however much of the keyboard reaches past this
 * view; otherwise the last rows sit behind it and can't be scrolled into
 * view. Scrolling, or a tap away from the focused field, puts the keyboard
 * away, as the search screens on iOS do.
 */
class ScrollScreen(context: Context) : NestedScrollView(context) {

    val content = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }

    private val margin = dp(20)
    private var topInset = 0
    private var imeOverlap = 0

    init {
        isFillViewport = true
        clipToPadding = false
        addView(content, LayoutParams(MATCH, WRAP))
        ViewCompat.setOnApplyWindowInsetsListener(this) { _, insets ->
            val bars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
            )
            topInset = bars.top
            // Only the part of the keyboard that covers this view counts; the
            // tab bar below already holds the rest of the screen.
            val location = IntArray(2)
            getLocationInWindow(location)
            val below = (rootView.height - location[1] - height).coerceAtLeast(0)
            imeOverlap = (insets.getInsets(WindowInsetsCompat.Type.ime()).bottom - below).coerceAtLeast(0)
            content.setPadding(margin + bars.left, topInset + dp(24), margin + bars.right, dp(32) + imeOverlap)
            insets
        }
        content.setPadding(margin, dp(24), margin, dp(32))
        setOnScrollChangeListener { _, _, y, _, oldY -> if (y != oldY) dismissKeyboard() }
    }

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        if (ev.actionMasked == MotionEvent.ACTION_DOWN) {
            val focused = findFocus() as? EditText
            if (focused != null && !hitTest(focused, ev)) dismissKeyboard()
        }
        return super.dispatchTouchEvent(ev)
    }

    private fun hitTest(view: android.view.View, ev: MotionEvent): Boolean {
        val location = IntArray(2)
        view.getLocationOnScreen(location)
        val x = ev.rawX
        val y = ev.rawY
        return x >= location[0] && x < location[0] + view.width && y >= location[1] && y < location[1] + view.height
    }

    fun dismissKeyboard() {
        val focused = findFocus() as? EditText ?: return
        focused.clearFocus()
        context.getSystemService(InputMethodManager::class.java)
            ?.hideSoftInputFromWindow(focused.windowToken, 0)
    }
}
