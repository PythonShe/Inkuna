package app.inkuna.android.ui.nav

import android.annotation.SuppressLint
import android.net.Uri
import android.os.SystemClock
import androidx.fragment.app.Fragment
import androidx.fragment.app.FragmentManager
import app.inkuna.android.R
import app.inkuna.android.ui.ReaderPerf
import app.inkuna.android.ui.detail.BookDetailFragment
import app.inkuna.android.ui.main.MainFragment
import app.inkuna.android.ui.onboarding.ThemePickFragment
import app.inkuna.android.ui.onboarding.WelcomeFragment
import app.inkuna.android.ui.reader.ReaderFragment
import app.inkuna.android.ui.theme.InkMotion

/** Where the app can go. [route] names the back-stack entry, so a screen's
 *  identity (book, chapter) is part of it. */
sealed interface Destination {
    val route: String
    fun fragment(): Fragment

    data object Welcome : Destination {
        override val route = "welcome"
        override fun fragment() = WelcomeFragment()
    }

    data object ThemePick : Destination {
        override val route = "themepick"
        override fun fragment() = ThemePickFragment()
    }

    data object Main : Destination {
        override val route = "main"
        override fun fragment() = MainFragment()
    }

    /** Both book screens are core-addressed: the argument is a
     *  `Publication` id; the reader optionally takes a chapter href to
     *  open at instead of the saved position. */
    data class Detail(val publicationId: String) : Destination {
        override val route = "detail/${Uri.encode(publicationId)}"
        override fun fragment() = BookDetailFragment.newInstance(publicationId)
    }

    data class Reader(val publicationId: String, val chapterHref: String? = null) : Destination {
        override val route: String = "reader/${Uri.encode(publicationId)}" +
            if (chapterHref == null) "" else "?chapter=${Uri.encode(chapterHref)}"
        override fun fragment() = ReaderFragment.newInstance(publicationId, chapterHref)
    }
}

/**
 * The app's one back stack, over the activity's [FragmentManager].
 *
 * Every push replaces the container's fragment and records a back-stack
 * entry named by the destination's route; system back (and predictive back)
 * pops through the fragment manager itself. Covered screens keep their
 * state, not their views, which is what the Compose navigation host did too.
 */
class Navigator(
    private val fragments: FragmentManager,
    private val container: NavContainer,
) {
    /** Implemented by the activity that owns the navigator. */
    interface Host {
        val navigator: Navigator
    }

    /** Uptime until which a new push is dropped: a second tap landing
     *  inside the push transition must not stack two copies of a screen. */
    private var busyUntil = 0L

    init {
        // The leaving screen of a pop slides out over the one returning; a
        // push slides the new one in over the old, so the container's draw
        // order flips with the direction, for system back too.
        fragments.addOnBackStackChangedListener(object : FragmentManager.OnBackStackChangedListener {
            override fun onBackStackChanged() = Unit

            override fun onBackStackChangeStarted(fragment: Fragment, pop: Boolean) {
                container.drawDisappearingViewsFirst = !pop
            }
        })
    }

    /** Installs the first screen of a fresh activity, without motion. */
    fun start(destination: Destination) {
        fragments.beginTransaction()
            .setReorderingAllowed(true)
            .replace(R.id.nav_host, destination.fragment(), destination.route)
            .commit()
    }

    /** Pushes [destination] once; see [busyUntil]. */
    // The transition "resources" are ids, not anims: InkFragment.onCreateAnimator
    // maps each one to an animator built in code.
    @SuppressLint("ResourceType")
    fun push(destination: Destination) {
        if (fragments.isStateSaved) return
        val now = SystemClock.uptimeMillis()
        if (now < busyUntil) return
        busyUntil = now + InkMotion.durMed
        container.drawDisappearingViewsFirst = true
        fragments.beginTransaction()
            .setReorderingAllowed(true)
            .setCustomAnimations(
                R.id.nav_push_enter,
                R.id.nav_push_exit,
                R.id.nav_pop_enter,
                R.id.nav_pop_exit,
            )
            .replace(R.id.nav_host, destination.fragment(), destination.route)
            .addToBackStack(destination.route)
            .commit()
    }

    fun pop() {
        if (fragments.isStateSaved) return
        fragments.popBackStack()
    }

    /** Opens the reader for a core publication, popping back to an existing
     *  reader of the same route instead of stacking a second one (mirrors
     *  the iOS review fix). */
    fun openReader(publicationId: String, chapterHref: String? = null) {
        ReaderPerf.tapUptimeMs = SystemClock.uptimeMillis()
        val destination = Destination.Reader(publicationId, chapterHref)
        val existing = (0 until fragments.backStackEntryCount)
            .any { fragments.getBackStackEntryAt(it).name == destination.route }
        if (existing && !fragments.isStateSaved) {
            fragments.popBackStack(destination.route, 0)
        } else {
            push(destination)
        }
    }

    /**
     * Onboarding hands off to the shelf with a long cross-fade, not a push,
     * and leaves nothing behind to go back to. The pop and the replace are
     * queued together under reordering, so the fragment manager collapses
     * them: Welcome, which the pop would restore, never gets a view.
     */
    @SuppressLint("ResourceType") // Transition ids; see push.
    fun finishOnboarding() {
        if (fragments.isStateSaved) return
        (fragments.findFragmentById(R.id.nav_host) as? InkFragment)?.leavingForward = true
        fragments.popBackStack(null, FragmentManager.POP_BACK_STACK_INCLUSIVE)
        fragments.beginTransaction()
            .setReorderingAllowed(true)
            .setCustomAnimations(R.id.nav_fade_in, R.id.nav_fade_out)
            .replace(R.id.nav_host, Destination.Main.fragment(), Destination.Main.route)
            .commit()
    }
}
