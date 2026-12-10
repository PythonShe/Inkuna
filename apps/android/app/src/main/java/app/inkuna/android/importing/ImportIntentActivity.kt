package app.inkuna.android.importing

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import app.inkuna.android.MainActivity
import app.inkuna.android.model.AppSettings
import app.inkuna.android.ui.importing.ImportSheetFragment
import app.inkuna.android.ui.theme.InkThemeController
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * Handles an EPUB arriving from outside the app: tapped in Files, shared
 * from a mail client, opened from a browser download.
 *
 * It is a separate activity rather than a branch inside `MainActivity` for
 * two reasons: its import lifecycle stays isolated from the library shell,
 * and an inbound import should be able to run and get out of the way without
 * disturbing whatever the reader was doing. The window is transparent and
 * holds only the ordinary import sheet (whose dialog dims what is behind),
 * so it reads as a system-level "adding this book".
 *
 * The URI grant that comes with the intent lives only as long as this
 * activity, which is why the file is copied into cache immediately (see
 * [ImportStaging]) instead of being handed to the core by reference. The
 * run itself belongs to [ImportEngine] on the application write scope, so
 * backing out of this window does not abandon a book mid-import.
 *
 * It runs the inbound selection through the same engine, sheet, and
 * reporting the in-app flow uses: an EPUB from Files must not get a second,
 * lesser import path.
 */
class ImportIntentActivity : AppCompatActivity() {

    private var incoming: List<Uri> = emptyList()

    /**
     * Bumped on every intent this activity is handed. It is what separates
     * "the activity was recreated" (same delivery, must not import twice)
     * from "the same book was sent again" (a new delivery, must import);
     * the URI alone cannot tell those apart.
     *
     * Saved across recreation: the counter is half of the key the saved
     * [startedFor] is compared against, so losing it on a rotation would
     * read as a fresh delivery and import the same book twice.
     */
    private var delivery = 0

    /** The selection key whose run this window started, if any. */
    private var startedFor: String? = null

    private var starting: Job? = null

    private val selectionKey: String get() = "$delivery:" + incoming.joinToString("|")

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        delivery = savedInstanceState?.getInt(STATE_DELIVERY, 0) ?: 0
        startedFor = savedInstanceState?.getString(STATE_STARTED)
        // The URIs are restored alongside the counter: `setIntent` never
        // reaches the relaunch record, so after a rotation `getIntent()`
        // replays the FIRST delivery; trusting it would re-import that one
        // under the newest delivery's number.
        incoming = savedInstanceState
            ?.getParcelableArrayList(STATE_URIS, Uri::class.java)
            ?: urisFrom(intent)
        if (incoming.isEmpty()) {
            finish()
            return
        }
        supportFragmentManager.setFragmentResultListener(ImportSheetFragment.RESULT_DISMISSED, this) { _, result ->
            // Leaving is only right once OUR run's report was the one shown;
            // dismissing an earlier run's report merely frees the engine for
            // the waiting delivery.
            if (startedFor == selectionKey) done(result.getBoolean(ImportSheetFragment.KEY_CHANGED_LIBRARY))
        }
        // The same load MainActivity does, off the main thread while the
        // (transparent) launch window holds, so the sheet opens on the
        // reader's chosen ground instead of flashing the wrong one.
        val settings = AppSettings.get(applicationContext)
        lifecycleScope.launch {
            InkThemeController.snapTo(settings.load().readingTheme.isNight)
            startDelivery()
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                ImportEngine.state.collect { state -> if (state !is ImportState.Idle) showSheet() }
            }
        }
    }

    /**
     * Starts the current selection once the engine is free. An in-app run
     * may already be live; waiting for Idle and asking again, instead of
     * dropping the delivery, is what keeps this window from presenting a
     * stranger's report as this book's.
     */
    private fun startDelivery() {
        val key = selectionKey
        if (startedFor == key) return
        starting?.cancel()
        val uris = incoming
        starting = lifecycleScope.launch {
            while (startedFor != key) {
                ImportEngine.state.first { it is ImportState.Idle }
                if (ImportEngine.start(applicationContext, uris)) {
                    startedFor = key
                } else {
                    // The engine can refuse while its state still reads Idle:
                    // start() takes the run slot synchronously but publishes
                    // Running only after naming every file of the other
                    // selection. The StateFlow replays that stale Idle at
                    // once, so without a pause this loop would spin the main
                    // thread until the other run publishes.
                    delay(50)
                }
            }
        }
    }

    private fun showSheet() {
        val sheets = supportFragmentManager
        if (sheets.isStateSaved || sheets.findFragmentByTag(ImportSheetFragment.TAG) != null) return
        ImportSheetFragment().show(sheets, ImportSheetFragment.TAG)
    }

    private fun done(addedSomething: Boolean) {
        if (addedSomething) {
            // NEW_TASK so the library comes up in Inkuna's own task rather
            // than on top of the caller's (Files, Gmail) back stack.
            // SINGLE_TOP because CLEAR_TOP alone would finish and recreate a
            // standard-launch MainActivity, tearing down an open reader,
            // instead of onNewIntent-ing it.
            startActivity(
                Intent(this, MainActivity::class.java).addFlags(
                    Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
                )
            )
        }
        finish()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        // A recreation replays getIntent(); without this a rotation after a
        // second book arrived would re-run the *first* one.
        setIntent(intent)
        val next = urisFrom(intent)
        if (next.isNotEmpty()) {
            incoming = next
            delivery++
            if (lifecycle.currentState.isAtLeast(Lifecycle.State.CREATED)) startDelivery()
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt(STATE_DELIVERY, delivery)
        outState.putString(STATE_STARTED, startedFor)
        outState.putParcelableArrayList(STATE_URIS, ArrayList(incoming))
    }

    /**
     * Only `content:` URIs are accepted. `EXTRA_STREAM` is a plain extra
     * (StrictMode's file-URI check never sees it), so any installed app
     * could otherwise hand this exported activity a `file:///data/user/0/`
     * path into our own sandbox and have it opened under our uid.
     */
    private fun urisFrom(intent: Intent?): List<Uri> = when (intent?.action) {
        Intent.ACTION_VIEW -> listOfNotNull(intent.data)
        Intent.ACTION_SEND -> listOfNotNull(intent.streamExtra())
        Intent.ACTION_SEND_MULTIPLE -> intent.streamExtras()
        else -> emptyList()
    }.filter { it.scheme == "content" }

    // minSdk 33 is Tiramisu, so the typed Parcelable getters are the only
    // ones needed; no deprecated fallback.
    private fun Intent.streamExtra(): Uri? = getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)

    private fun Intent.streamExtras(): List<Uri> =
        getParcelableArrayListExtra(Intent.EXTRA_STREAM, Uri::class.java).orEmpty()

    private companion object {
        const val STATE_DELIVERY = "inkuna.import.delivery"
        const val STATE_STARTED = "inkuna.import.started"
        const val STATE_URIS = "inkuna.import.uris"
    }
}
