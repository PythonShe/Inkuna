package app.inkuna.android.ui.onboarding

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.os.Build
import android.os.Bundle
import android.text.TextUtils
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.widget.NestedScrollView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import app.inkuna.android.R
import app.inkuna.android.model.AppSettings
import app.inkuna.android.ui.nav.InkFragment
import app.inkuna.android.ui.theme.InkText
import app.inkuna.android.ui.theme.InkTextStyle
import app.inkuna.android.ui.theme.ReadingTheme
import app.inkuna.android.ui.theme.bindPalette
import app.inkuna.android.ui.theme.textStyle
import app.inkuna.android.ui.theme.withAlpha
import app.inkuna.android.ui.view.MATCH
import app.inkuna.android.ui.view.WRAP
import app.inkuna.android.ui.view.dp
import app.inkuna.android.ui.view.dpF
import app.inkuna.android.ui.view.inkShadow
import app.inkuna.android.ui.view.roundedOutline
import app.inkuna.android.ui.widget.InkButton
import app.inkuna.android.ui.widget.InkButtonSize
import app.inkuna.android.ui.widget.displayTitle
import app.inkuna.android.ui.widget.eyebrowText
import app.inkuna.android.ui.widget.inkHaptic
import app.inkuna.android.ui.widget.inkText
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

class ThemePickFragment : InkFragment() {

    private val settings get() = AppSettings.get(requireContext().applicationContext)

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        val context = requireContext()
        // Paper and Moon are the canonical pair; selection matches by night
        // parity so a returning Calm/Quiet reader sees the right card ringed.
        val paper = ThemeCard(context, ReadingTheme.Paper) { pick(it) }
        val moon = ThemeCard(context, ReadingTheme.Moon) { pick(it) }
        val cards = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            addView(paper, LinearLayout.LayoutParams(0, WRAP, 1f))
            addView(moon, LinearLayout.LayoutParams(0, WRAP, 1f).apply { marginStart = dp(14) })
        }
        val scrolling = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            addView(context.eyebrowText(getString(R.string.themepick_eyebrow)))
            addView(
                context.displayTitle(getString(R.string.themepick_title)),
                LinearLayout.LayoutParams(WRAP, WRAP).apply { topMargin = dp(6) },
            )
            addView(cards, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(28) })
            addView(
                context.inkText(InkText.caption, getString(R.string.themepick_hint)) { it.textTertiary },
                LinearLayout.LayoutParams(WRAP, WRAP).apply { topMargin = dp(16) },
            )
        }
        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            // The ritual must stay completable: at large font scales the
            // title and two preview cards outgrow the viewport, so they
            // scroll and Continue stays pinned outside the scrolling region.
            addView(
                NestedScrollView(context).apply {
                    clipToPadding = false
                    addView(scrolling)
                },
                LinearLayout.LayoutParams(MATCH, 0, 1f),
            )
            addView(
                InkButton(context, size = InkButtonSize.Large).apply {
                    text = getString(R.string.themepick_continue)
                    setOnClickListener {
                        settings.setOnboarded(true)
                        navigator.finishOnboarding()
                    }
                },
                LinearLayout.LayoutParams(WRAP, WRAP).apply {
                    gravity = Gravity.CENTER_HORIZONTAL
                    topMargin = dp(16)
                },
            )
            bindPalette { setBackgroundColor(it.bgApp) }
        }
        ViewCompat.setOnApplyWindowInsetsListener(root) { _, insets ->
            val safe = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
            )
            root.setPadding(safe.left + dp(24), safe.top + dp(40), safe.right + dp(24), safe.bottom + dp(16))
            insets
        }
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                settings.snapshot.map { it.readingTheme.isNight }.distinctUntilChanged().collect { night ->
                    paper.chosen = !night
                    moon.chosen = night
                }
            }
        }
        return root
    }

    private fun pick(theme: ReadingTheme) {
        settings.setReadingTheme(theme)
    }
}

/** A preview of one reading surface: a sample paragraph in its colors. */
private class ThemeCard(
    context: Context,
    private val theme: ReadingTheme,
    onPick: (ReadingTheme) -> Unit,
) : LinearLayout(context) {

    private val fill = GradientDrawable().apply {
        cornerRadius = dpF(16f)
        setColor(theme.backgroundArgb)
    }
    private val name = context.getString(theme.nameRes)
    private val subtitle = context.getString(theme.subtitleRes)

    var chosen = false
        set(value) {
            field = value
            isSelected = value
            paint()
        }

    init {
        orientation = VERTICAL
        background = fill
        foreground = RippleDrawable(ColorStateList.valueOf(0x1F000000), null, GradientDrawable().apply {
            cornerRadius = dpF(16f)
            setColor(0xFF000000.toInt())
        })
        roundedOutline(dpF(16f))
        setPadding(dp(16), dp(18), dp(16), dp(16))
        addView(TextView(context).apply {
            textStyle(sample)
            setTextColor(theme.foregroundArgb)
            text = context.getString(R.string.themepick_sample)
            maxLines = 5
            ellipsize = TextUtils.TruncateAt.END
        })
        addView(TextView(context).apply {
            textStyle(InkText.ui)
            setTextColor(theme.foregroundArgb)
            text = name
        }, LayoutParams(WRAP, WRAP).apply { topMargin = dp(14) })
        addView(TextView(context).apply {
            textStyle(InkText.caption)
            setTextColor(withAlpha(theme.foregroundArgb, 0.62f))
            text = subtitle
        }, LayoutParams(WRAP, WRAP).apply { topMargin = dp(2) })
        // One spoken label: without it the app's first interactive screen
        // reads the whole sample paragraph aloud before naming the theme.
        contentDescription = context.getString(R.string.a11y_theme_tile, name, subtitle)
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_YES
        for (i in 0 until childCount) getChildAt(i).importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        setOnClickListener {
            inkHaptic(
                if (Build.VERSION.SDK_INT >= 34) HapticFeedbackConstants.SEGMENT_TICK
                else HapticFeedbackConstants.CLOCK_TICK
            )
            onPick(theme)
        }
        bindPalette { paint() }
    }

    private fun paint() {
        val ink = app.inkuna.android.ui.theme.InkThemeController.palette
        fill.setStroke(dp(3), if (chosen) withAlpha(ink.accent, 0.35f) else 0)
        inkShadow(if (chosen) 6f else 2f, ink)
    }

    override fun getAccessibilityClassName(): CharSequence = Button::class.java.name

    private companion object {
        val sample = InkTextStyle(serif = true, weight = 400, sizeSp = 13f, lineHeightSp = 21f)
    }
}
