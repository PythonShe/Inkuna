package app.inkuna.android

import android.app.UiModeManager
import android.os.Bundle
import android.view.ViewTreeObserver
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.WindowCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.withStarted
import app.inkuna.android.debug.ParityDigestRunner
import app.inkuna.android.model.AppSettings
import app.inkuna.android.reminder.EveningReminder
import app.inkuna.android.ui.LaunchPerf
import app.inkuna.android.ui.nav.Destination
import app.inkuna.android.ui.nav.NavContainer
import app.inkuna.android.ui.nav.Navigator
import app.inkuna.android.ui.theme.InkThemeController
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

class MainActivity : AppCompatActivity(), Navigator.Host {

    override lateinit var navigator: Navigator
        private set

    /** Holds the first frame until settings have loaded; see onCreate. */
    private var ready = false

    override fun onCreate(savedInstanceState: Bundle?) {
        LaunchPerf.appLaunched()
        super.onCreate(savedInstanceState)
        if (BuildConfig.DEBUG && intent.getBooleanExtra("inkuna.parityDigest", false)) {
            lifecycleScope.launch {
                ParityDigestRunner.run(applicationContext)
            }
            return
        }
        enableEdgeToEdge()
        // The container exists from the start so the fragment manager can
        // restore a saved back stack into it.
        val container = NavContainer(this).apply { id = R.id.nav_host }
        setContentView(container)
        navigator = Navigator(supportFragmentManager, container)

        // Settings live in the core's database, and opening it runs schema
        // migrations and an orphaned-file sweep synchronously, so the load
        // happens off the main thread while the launch window holds, the way
        // iOS holds its launch screen: nothing draws until it lands. The
        // first frame then shows the right theme and start screen, and the
        // core library is already warm. A load failure falls back to
        // defaults; the first screen that needs the shelf retries and
        // surfaces the error.
        container.viewTreeObserver.addOnPreDrawListener(object : ViewTreeObserver.OnPreDrawListener {
            override fun onPreDraw(): Boolean {
                if (ready) container.viewTreeObserver.removeOnPreDrawListener(this)
                return ready
            }
        })

        val settings = AppSettings.get(applicationContext)
        lifecycleScope.launch {
            val initial = settings.load()
            applyNight(initial.readingTheme.isNight, animate = false)
            // Keyed on the container, not on savedInstanceState: an activity
            // recreated while the first load was still running restored no
            // destination. The commit waits for STARTED, since a load that
            // lands after the user left would otherwise commit after state
            // saving and throw.
            withStarted {
                if (supportFragmentManager.findFragmentById(R.id.nav_host) == null) {
                    navigator.start(if (initial.onboarded) Destination.Main else Destination.Welcome)
                }
            }
            ready = true
            container.invalidate()
            // Re-anchor the pending reminder to the current timezone: the
            // enqueued delay is elapsed time, so a zone change while the app
            // slept would fire the nudge at the old zone's 21:00. REPLACE
            // policy makes this idempotent.
            if (initial.eveningReminder) {
                EveningReminder.schedule(applicationContext, initial.reminderMinutes)
            }
            repeatOnLifecycle(Lifecycle.State.CREATED) {
                settings.snapshot
                    .map { it.readingTheme.isNight }
                    .distinctUntilChanged()
                    .collect { applyNight(it, animate = true) }
            }
        }
    }

    /**
     * The app never follows system dark mode; the reading surface decides.
     * Keeps the palette, the system bar icons and the per-app night
     * qualifier (the launch window's background) in step with it.
     */
    private fun applyNight(night: Boolean, animate: Boolean) {
        if (animate) InkThemeController.animateTo(night) else InkThemeController.snapTo(night)
        WindowCompat.getInsetsController(window, window.decorView).apply {
            isAppearanceLightStatusBars = !night
            isAppearanceLightNavigationBars = !night
        }
        getSystemService(UiModeManager::class.java)?.setApplicationNightMode(
            if (night) UiModeManager.MODE_NIGHT_YES else UiModeManager.MODE_NIGHT_NO
        )
    }
}
