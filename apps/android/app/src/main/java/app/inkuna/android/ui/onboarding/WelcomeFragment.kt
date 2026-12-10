package app.inkuna.android.ui.onboarding

import android.animation.Animator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.os.Bundle
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.widget.NestedScrollView
import app.inkuna.android.R
import app.inkuna.android.ui.nav.Destination
import app.inkuna.android.ui.nav.InkFragment
import app.inkuna.android.ui.theme.InkMotion
import app.inkuna.android.ui.theme.InkPalette
import app.inkuna.android.ui.theme.InkText
import app.inkuna.android.ui.theme.InkTextStyle
import app.inkuna.android.ui.theme.bindPalette
import app.inkuna.android.ui.theme.withAlpha
import app.inkuna.android.ui.view.MATCH
import app.inkuna.android.ui.view.WRAP
import app.inkuna.android.ui.view.dp
import app.inkuna.android.ui.view.dpF
import app.inkuna.android.ui.widget.InkButton
import app.inkuna.android.ui.widget.InkButtonSize
import app.inkuna.android.ui.widget.inkText

class WelcomeFragment : InkFragment() {

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        val context = requireContext()
        val column = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            addView(BrandMark(context), LinearLayout.LayoutParams(dp(44), dp(44)))
            addView(
                context.inkText(wordmark, getString(R.string.app_name)) { it.textDisplay },
                LinearLayout.LayoutParams(WRAP, WRAP).apply { topMargin = dp(26) },
            )
            addView(
                context.inkText(InkText.reading, getString(R.string.welcome_tagline)) { it.textSecondary }.apply {
                    gravity = Gravity.CENTER_HORIZONTAL
                    maxWidth = dp(384)
                },
                LinearLayout.LayoutParams(WRAP, WRAP).apply { topMargin = dp(14) },
            )
            addView(
                InkButton(context, size = InkButtonSize.Large).apply {
                    text = getString(R.string.welcome_begin)
                    setOnClickListener { navigator.push(Destination.ThemePick) }
                },
                LinearLayout.LayoutParams(WRAP, WRAP).apply { topMargin = dp(44) },
            )
        }
        // Centred content overflows off both ends when it outgrows the
        // viewport (large font scale, split screen), so it scrolls and the
        // Begin button stays reachable.
        return NestedScrollView(context).apply {
            isFillViewport = true
            addView(column, ViewGroup.LayoutParams(MATCH, WRAP))
            bindPalette { setBackgroundColor(it.bgApp) }
            ViewCompat.setOnApplyWindowInsetsListener(this) { _, insets ->
                val safe = insets.getInsets(
                    WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
                )
                column.setPadding(safe.left + dp(36), safe.top + dp(24), safe.right + dp(36), safe.bottom + dp(24))
                insets
            }
        }
    }

    // The welcome card fades away under the theme picker; it does not slide.
    override fun navAnimator(key: Int, view: View): Animator? =
        if (key == R.id.nav_push_exit) fade(view, 1f, 0f, InkMotion.durMed.toLong()) else null

    private companion object {
        val wordmark = InkTextStyle(serif = true, weight = 300, sizeSp = 54f, lineHeightSp = 58f)
    }
}

/**
 * The canonical Inkuna mark (assets/brand/inkuna-mark.svg): an ink disc
 * with a paper moon floating inside, tangent to the rim at the upper right,
 * scaled from the 1024 canvas to 44dp and drawn in theme ink so it reads
 * in both day and night.
 */
private class BrandMark(context: Context) : View(context) {
    private val disc = Paint(Paint.ANTI_ALIAS_FLAG)
    private val moon = Paint(Paint.ANTI_ALIAS_FLAG)

    init {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        bindPalette { ink: InkPalette ->
            disc.color = withAlpha(ink.textDisplay, 0.9f)
            moon.color = ink.bgApp
            invalidate()
        }
    }

    override fun onDraw(canvas: Canvas) {
        val r = width / 2f
        canvas.drawCircle(r, r, r, disc)
        val moonRadius = dpF(27.2f) / 2f
        canvas.drawCircle(dpF(16.8f) + moonRadius, dpF(2.1f) + moonRadius, moonRadius, moon)
    }
}
