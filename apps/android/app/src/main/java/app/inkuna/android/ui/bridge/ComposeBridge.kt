package app.inkuna.android.ui.bridge

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.ViewCompositionStrategy
import app.inkuna.android.model.AppSettings
import app.inkuna.android.ui.nav.InkFragment
import app.inkuna.android.ui.theme.InkTheme

/**
 * Migration bridge: a screen fragment whose content is still a composable.
 * Each screen leaves this class when it moves to Views, and the class goes
 * with the last one (see apps/android/CLAUDE.md, "Migration").
 */
abstract class ComposeBridgeFragment : InkFragment() {

    protected val settings: AppSettings
        get() = AppSettings.get(requireContext().applicationContext)

    @Composable
    protected abstract fun Content(snapshot: AppSettings.Snapshot)

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?,
    ): View = ComposeView(requireContext()).apply {
        setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
        setContent {
            val snapshot by settings.snapshot.collectAsState()
            InkTheme(night = snapshot.readingTheme.isNight) {
                // The haptics toggle: every composable that fires feedback
                // reads LocalHapticFeedback, so a silent implementation here
                // turns them all off together.
                val haptics = if (snapshot.haptics) LocalHapticFeedback.current else SilentHaptics
                CompositionLocalProvider(LocalHapticFeedback provides haptics) {
                    Box(Modifier.fillMaxSize().background(InkTheme.colors.bgApp)) {
                        Content(snapshot)
                    }
                }
            }
        }
    }
}

/**
 * A tab whose screen is still a composable. The tab bar sits below the
 * fragment, so the screen pads only for the status bar and side cutouts,
 * as Scaffold's inner padding did.
 */
abstract class ComposeTabBridgeFragment : ComposeBridgeFragment() {
    @Composable
    protected abstract fun TabContent(innerPadding: PaddingValues)

    @Composable
    override fun Content(snapshot: AppSettings.Snapshot) {
        TabContent(
            WindowInsets.safeDrawing
                .only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal)
                .asPaddingValues()
        )
    }
}

/** What LocalHapticFeedback resolves to while the haptics setting is off. */
private object SilentHaptics : HapticFeedback {
    override fun performHapticFeedback(hapticFeedbackType: HapticFeedbackType) {}
}
