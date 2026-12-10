package app.inkuna.android.ui.main

import android.content.res.ColorStateList
import android.graphics.drawable.StateListDrawable
import android.os.Bundle
import android.os.Looper
import android.os.MessageQueue
import android.view.LayoutInflater
import android.view.Menu
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.core.content.ContextCompat
import androidx.fragment.app.Fragment
import androidx.lifecycle.Lifecycle
import app.inkuna.android.R
import app.inkuna.android.ui.library.LibraryFragment
import app.inkuna.android.ui.nav.InkFragment
import app.inkuna.android.ui.search.SearchFragment
import app.inkuna.android.ui.stats.StatsFragment
import app.inkuna.android.ui.theme.bindPalette
import app.inkuna.android.ui.tonight.TonightFragment
import app.inkuna.android.ui.view.MATCH
import app.inkuna.android.ui.view.WRAP
import com.google.android.material.bottomnavigation.BottomNavigationView
import com.google.android.material.navigation.NavigationBarView

/** The four shelf destinations, addressed by identity like iOS's MainTab. */
enum class MainTab(
    @param:StringRes val labelRes: Int,
    @param:DrawableRes val icon: Int,
    @param:DrawableRes val selectedIcon: Int,
    val create: () -> Fragment,
) {
    Tonight(R.string.tab_tonight, R.drawable.ic_auto_stories, R.drawable.ic_auto_stories_filled, ::TonightFragment),
    Library(R.string.tab_library, R.drawable.ic_library_books, R.drawable.ic_library_books_filled, ::LibraryFragment),
    Search(R.string.tab_search, R.drawable.ic_search, R.drawable.ic_search_filled, ::SearchFragment),
    Stats(R.string.tab_stats, R.drawable.ic_bar_chart, R.drawable.ic_bar_chart_filled, ::StatsFragment),
}

/**
 * The tab scaffold, on the platform's Material navigation bar, the same
 * call iOS made in adopting the system tab bar over the prototype's
 * floating capsule.
 *
 * Each tab is a child fragment added once and then shown or hidden, so a
 * tab keeps its views and scroll position across switches. Hidden tabs are
 * held at STARTED and the shown one resumes, so each tab's reload-on-resume
 * runs on every return to it.
 *
 * Once the first tab has content the others are built, laid out and left
 * invisible, one per idle pass of the main thread, so their data, rows and
 * cover bitmaps exist before a first visit. Built on the tap, the Library's
 * first visit allocated its cover bitmaps while the render thread waited,
 * one to three long frames.
 */
class MainFragment : InkFragment() {

    private lateinit var bar: BottomNavigationView
    private var selected = MainTab.Tonight
    private var prebuilding = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Restored only here: a return from the back stack recreates the
        // view on this same instance, which still knows its tab.
        savedInstanceState?.getString(STATE_TAB)?.let { selected = MainTab.valueOf(it) }
    }

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        val context = requireContext()
        val content = FrameLayout(context).apply { id = R.id.main_tab_content }
        bar = BottomNavigationView(context).apply {
            labelVisibilityMode = NavigationBarView.LABEL_VISIBILITY_LABELED
            itemTextAppearanceActive = R.style.TextAppearance_Inkuna_NavLabel
            itemTextAppearanceInactive = R.style.TextAppearance_Inkuna_NavLabel
            itemIconTintList = null
            MainTab.entries.forEachIndexed { index, tab ->
                menu.add(Menu.NONE, index, index, tab.labelRes).icon = StateListDrawable().apply {
                    addState(intArrayOf(android.R.attr.state_checked), ContextCompat.getDrawable(context, tab.selectedIcon))
                    addState(intArrayOf(), ContextCompat.getDrawable(context, tab.icon))
                }
            }
            selectedItemId = selected.ordinal
            setOnItemSelectedListener {
                show(MainTab.entries[it.itemId])
                true
            }
            // Re-tapping the current tab is a no-op, not a reload.
            setOnItemReselectedListener { }
        }
        val states = arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf())
        bar.bindPalette { ink ->
            bar.setBackgroundColor(ink.bgSurface)
            val tint = ColorStateList(states, intArrayOf(ink.accentText, ink.textSecondary))
            bar.itemIconTintList = tint
            bar.itemTextColor = tint
            bar.itemActiveIndicatorColor = ColorStateList.valueOf(ink.accentSoft)
            bar.itemRippleColor = ColorStateList.valueOf(ink.accentSoft)
        }
        return LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            addView(content, LinearLayout.LayoutParams(MATCH, 0, 1f))
            addView(bar, LinearLayout.LayoutParams(MATCH, WRAP))
            bindPalette { setBackgroundColor(it.bgApp) }
        }
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        // After a restore or a return from the back stack the child manager
        // already holds the tabs, shown and hidden as they were.
        if (childFragmentManager.findFragmentByTag(selected.name) == null) show(selected)
        // Tonight calls prebuildTabs() once its content is up; any other
        // first tab has no such moment to wait for.
        if (selected != MainTab.Tonight) prebuildTabs()
    }

    /** Builds the tabs not yet visited, hidden, while the main thread idles. */
    fun prebuildTabs() {
        if (prebuilding) return
        prebuilding = true
        Looper.myQueue().addIdleHandler(object : MessageQueue.IdleHandler {
            override fun queueIdle(): Boolean {
                // Gone or saving state: stop; a new view registers afresh.
                if (!isAdded || view == null || childFragmentManager.isStateSaved) {
                    prebuilding = false
                    return false
                }
                val fragments = childFragmentManager
                val next = MainTab.entries.firstOrNull { fragments.findFragmentByTag(it.name) == null }
                if (next == null) return false
                val fragment = next.create()
                fragments.beginTransaction()
                    .setReorderingAllowed(true)
                    .add(R.id.main_tab_content, fragment, next.name)
                    .hide(fragment)
                    .setMaxLifecycle(fragment, Lifecycle.State.STARTED)
                    .commitNow()
                // hide() leaves the view GONE, which skips layout, so a list
                // would bind no rows and decode no covers until the tap.
                // INVISIBLE lays it out undrawn; show() and hide() take over
                // from the first visit.
                fragment.view?.visibility = View.INVISIBLE
                return true
            }
        })
    }

    override fun onDestroyView() {
        super.onDestroyView()
        prebuilding = false
    }

    private fun show(tab: MainTab) {
        selected = tab
        val fragments = childFragmentManager
        val transaction = fragments.beginTransaction().setReorderingAllowed(true)
        MainTab.entries.forEach { other ->
            val existing = fragments.findFragmentByTag(other.name)
            when {
                other == tab && existing == null -> {
                    val fragment = other.create()
                    transaction.add(R.id.main_tab_content, fragment, other.name)
                    transaction.setMaxLifecycle(fragment, Lifecycle.State.RESUMED)
                }
                other == tab -> {
                    transaction.show(existing!!)
                    transaction.setMaxLifecycle(existing, Lifecycle.State.RESUMED)
                }
                existing != null -> {
                    transaction.hide(existing)
                    transaction.setMaxLifecycle(existing, Lifecycle.State.STARTED)
                }
            }
        }
        transaction.commitNow()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(STATE_TAB, selected.name)
    }

    private companion object {
        const val STATE_TAB = "inkuna.main.tab"
    }
}
