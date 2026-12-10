package app.inkuna.android.ui

import android.os.Process
import android.os.SystemClock
import android.util.Log
import android.view.Choreographer

/**
 * Launch marks for the cross-shell startup comparison, logged as the iOS
 * shell's PerfSignposts logs them: milliseconds from process start to the
 * app's first code, and to the first frame showing Tonight's content.
 * Macrobenchmark's TTID/TTFD stay the Android numbers of record; these put
 * both shells on one scale, with the loader's share split out.
 */
object LaunchPerf {
    private var reportedApp = false
    private var reportedContent = false

    fun appLaunched() {
        if (reportedApp) return
        reportedApp = true
        log("launch_to_app_ms")
    }

    /** After the frame carrying the content: the first callback precedes
     *  it, the second follows. */
    fun contentReady() {
        if (reportedContent) return
        reportedContent = true
        Choreographer.getInstance().postFrameCallback {
            Choreographer.getInstance().postFrameCallback { log("launch_to_content_ms") }
        }
    }

    private fun log(name: String) =
        Log.i("InkunaPerf", "$name=${SystemClock.uptimeMillis() - Process.getStartUptimeMillis()}")
}
