package app.inkuna.android.ui.nav

import android.animation.Animator
import android.animation.AnimatorSet
import android.animation.ObjectAnimator
import android.view.View
import androidx.fragment.app.Fragment
import app.inkuna.android.R
import app.inkuna.android.ui.theme.InkEasing
import app.inkuna.android.ui.theme.InkMotion

/**
 * Base for every screen fragment: the push/pop motion and access to the
 * [Navigator].
 *
 * Motion is built here rather than in animator resources because it is
 * relative to the screen's width (a push slides a full width in and the
 * covered screen a quarter out), which an XML animator cannot express.
 * The navigator hands the transition through `setCustomAnimations` as
 * `R.id.nav_*` keys; [onCreateAnimator] answers every one, so they are
 * never loaded as resources. Animators also give predictive back its
 * seekable progress for free.
 */
abstract class InkFragment : Fragment() {

    protected val navigator: Navigator
        get() = (requireActivity() as Navigator.Host).navigator

    /** Set by the navigator when a pop is really a forward hand-off, so
     *  this screen leaves the way a covered screen does. */
    var leavingForward = false

    /** Override to replace one leg of the default motion; return null to
     *  keep the default. */
    protected open fun navAnimator(key: Int, view: View): Animator? = null

    override fun onCreateAnimator(transit: Int, enter: Boolean, nextAnim: Int): Animator? {
        val view = view ?: return null
        if (nextAnim == 0) return null
        val key = if (leavingForward && nextAnim == R.id.nav_pop_exit) R.id.nav_push_exit else nextAnim
        return navAnimator(key, view) ?: defaultAnimator(key, view)
    }

    private fun defaultAnimator(key: Int, view: View): Animator? {
        val width = view.resources.displayMetrics.widthPixels.toFloat()
        return when (key) {
            R.id.nav_push_enter -> slide(view, width, 0f, fadeIn = true)
            R.id.nav_push_exit -> slide(view, 0f, -width / 4f, fadeIn = false)
            R.id.nav_pop_enter -> slide(view, -width / 4f, 0f, fadeIn = true)
            R.id.nav_pop_exit -> slide(view, 0f, width, fadeIn = false)
            R.id.nav_fade_in -> fade(view, 0f, 1f, InkMotion.durSlow.toLong())
            R.id.nav_fade_out -> fade(view, 1f, 0f, InkMotion.durMed.toLong())
            else -> null
        }
    }

    companion object {
        /** A horizontal slide on the page curve, with an optional
         *  cross-fade on the quiet curve. */
        fun slide(
            view: View,
            from: Float,
            to: Float,
            fadeIn: Boolean?,
            duration: Long = InkMotion.durMed.toLong(),
            easing: android.animation.TimeInterpolator = InkEasing.page,
        ): Animator {
            val move = ObjectAnimator.ofFloat(view, View.TRANSLATION_X, from, to).apply {
                this.duration = duration
                interpolator = easing
            }
            if (fadeIn == null) return move
            val fade = fade(view, if (fadeIn) 0f else 1f, if (fadeIn) 1f else 0f, InkMotion.durMed.toLong())
            return AnimatorSet().apply { playTogether(move, fade) }
        }

        fun fade(view: View, from: Float, to: Float, duration: Long): Animator =
            ObjectAnimator.ofFloat(view, View.ALPHA, from, to).apply {
                this.duration = duration
                interpolator = InkEasing.quiet
            }
    }
}
