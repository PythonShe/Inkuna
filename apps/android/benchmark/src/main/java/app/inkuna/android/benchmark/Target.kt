package app.inkuna.android.benchmark

import androidx.benchmark.macro.MacrobenchmarkScope
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.BySelector
import androidx.test.uiautomator.Direction
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.UiObject2
import androidx.test.uiautomator.Until
import java.io.File

/** The `benchmark` build type of :app, see app/build.gradle.kts. */
const val TARGET = "app.inkuna.android.bench"

/**
 * Every scenario drives the app by what a reader sees (tab labels, button
 * text, a book row's title in the default list layout), never by view IDs or
 * Compose test tags. That is what lets one suite measure the Compose shell
 * and its View rewrite alike.
 */
object Ui {
    const val TAB_TONIGHT = "Tonight"
    const val TAB_LIBRARY = "Library"
    const val TAB_SEARCH = "Search"
    const val TAB_STATS = "Stats"
    const val KEEP_READING = "Keep reading"
    const val CONTENTS = "Contents"
    /** The reader footer ("p. 3 of 668 · 0%") appears once the first
     *  page is laid out. */
    const val PAGE_FOOTER_PREFIX = "p. "

    /** Book title fragments for the two reader scenarios; overridable with
     *  `-e latinBook …` / `-e cjkBook …` for a different seed set. */
    val latinBook: String get() = argument("latinBook", "Ayckbourn")
    // By the author's Latin name: UiAutomator cannot type Han text into the
    // search field, and the title line is Han only.
    val cjkBook: String get() = argument("cjkBook", "Beauvoir")

    private fun argument(name: String, fallback: String): String =
        InstrumentationRegistry.getArguments().getString(name) ?: fallback
}

private const val WAIT_MS = 15_000L

fun UiDevice.await(selector: BySelector, timeoutMs: Long = WAIT_MS): UiObject2 =
    wait(Until.findObject(selector), timeoutMs) ?: run {
        // Leave the evidence next to the results the script pulls.
        val dir = InstrumentationRegistry.getInstrumentation().context.externalMediaDirs.first()
        val stamp = System.currentTimeMillis()
        takeScreenshot(File(dir, "timeout-$stamp.png"))
        File(dir, "timeout-$stamp.xml").outputStream().use { dumpWindowHierarchy(it) }
        error("Timed out after ${timeoutMs}ms waiting for $selector (see timeout-$stamp.*)")
    }

/** Launches to the first tab with content on screen. */
fun MacrobenchmarkScope.launchToTonight() {
    startActivityAndWait()
    device.await(By.text(Ui.TAB_TONIGHT))
}

/**
 * A fresh process at the first tab, for the frame scenarios' setup. They
 * pass no `startupMode`: with one, Macrobenchmark kills the process after
 * the setup block, and the measure block would drive the launcher.
 */
fun MacrobenchmarkScope.relaunchToTonight() {
    killProcess()
    device.executeShellCommand("cmd statusbar collapse")
    launchToTonight()
}

fun MacrobenchmarkScope.selectTab(label: String) {
    // A screen title can repeat its tab's label; the navigation bar's item
    // is always the lowest match on screen.
    device.await(By.text(label))
    device.findObjects(By.text(label)).maxBy { it.visibleBounds.top }.click()
    device.waitForIdle()
}

/** Filters the library down to [titleFragment] and opens its detail page. */
fun MacrobenchmarkScope.openDetail(titleFragment: String) {
    selectTab(Ui.TAB_LIBRARY)
    // The field itself, by class: Compose also exposes its placeholder as a
    // separate text node carrying the same words, which takes no input.
    device.await(By.clazz("android.widget.EditText")).text = titleFragment
    // TextView, not text alone: the search field now holds the same text.
    device.await(By.clazz("android.widget.TextView").textContains(titleFragment)).click()
    device.await(By.text(Ui.CONTENTS))
}

fun MacrobenchmarkScope.openReader(titleFragment: String) {
    openDetail(titleFragment)
    device.await(By.text(Ui.KEEP_READING)).click()
    device.await(By.textStartsWith(Ui.PAGE_FOOTER_PREFIX), timeoutMs = 30_000)
    // Let the first page's layout and the push transition settle so the
    // measured window holds only page turns.
    Thread.sleep(1_000)
}

/** A drag page turn across the middle of the page, as a thumb does it. */
fun MacrobenchmarkScope.swipeToNextPage() {
    val y = device.displayHeight / 2
    device.swipe(device.displayWidth * 4 / 5, y, device.displayWidth / 5, y, 12)
    device.waitForIdle()
}

fun MacrobenchmarkScope.flingLibrary() {
    // Looked up per fling: a list can be re-created under the test, and a
    // held reference then goes stale.
    fun flingOnce(direction: Direction) {
        val list = device.await(By.scrollable(true))
        // Keep clear of the gesture-navigation edges.
        list.setGestureMargin(device.displayWidth / 5)
        list.fling(direction)
    }
    repeat(3) { flingOnce(Direction.DOWN) }
    repeat(3) { flingOnce(Direction.UP) }
}
