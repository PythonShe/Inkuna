package app.inkuna.android.ui.reader

import android.animation.Animator
import android.view.View
import androidx.compose.runtime.Composable
import androidx.core.os.bundleOf
import app.inkuna.android.R
import app.inkuna.android.model.AppSettings
import app.inkuna.android.ui.bridge.ComposeBridgeFragment
import app.inkuna.android.ui.theme.InkEasing
import app.inkuna.android.ui.theme.InkMotion

/** The reader, still a composable, hosted until it moves to Views. */
class ReaderFragment : ComposeBridgeFragment() {

    @Composable
    override fun Content(snapshot: AppSettings.Snapshot) {
        ReaderScreen(
            publicationId = requireArguments().getString(ARG_PUBLICATION).orEmpty(),
            initialChapterHref = requireArguments().getString(ARG_CHAPTER),
            settings = settings,
            snapshot = snapshot,
            onBack = { navigator.pop() },
        )
    }

    /**
     * Fading the reader would composite the whole page through an animated
     * alpha layer every frame, so its push and pop slide without the fade.
     * The pop rides the system back gesture, which commits mid-slide; the
     * sharp page curve would play the remainder in a blink, so leaving a
     * book takes the slow duration on the quiet curve instead.
     */
    override fun navAnimator(key: Int, view: View): Animator? {
        val width = view.resources.displayMetrics.widthPixels.toFloat()
        return when (key) {
            R.id.nav_push_enter -> slide(view, width, 0f, fadeIn = null)
            R.id.nav_pop_exit -> slide(
                view, 0f, width, fadeIn = null,
                duration = InkMotion.durSlow.toLong(),
                easing = InkEasing.quiet,
            )
            else -> null
        }
    }

    companion object {
        private const val ARG_PUBLICATION = "publicationId"
        private const val ARG_CHAPTER = "chapter"

        fun newInstance(publicationId: String, chapterHref: String?) = ReaderFragment().apply {
            arguments = bundleOf(ARG_PUBLICATION to publicationId, ARG_CHAPTER to chapterHref)
        }
    }
}
