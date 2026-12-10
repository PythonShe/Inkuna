package app.inkuna.android.benchmark

import androidx.benchmark.macro.BaselineProfileMode
import androidx.benchmark.macro.CompilationMode
import androidx.benchmark.macro.ExperimentalMetricApi
import androidx.benchmark.macro.FrameTimingMetric
import androidx.benchmark.macro.MemoryUsageMetric
import androidx.benchmark.macro.StartupMode
import androidx.benchmark.macro.StartupTimingMetric
import androidx.benchmark.macro.junit4.MacrobenchmarkRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The shell's performance baseline: the same scenarios run against the
 * Compose shell and its View rewrite, so before/after is one diff of the
 * JSON these write. Run through `scripts/android-benchmark.sh` after
 * [SeedLibrary].
 *
 * Compilation is "as shipped" for a sideloaded APK: whatever baseline
 * profile the app and its libraries carry, if any.
 */
@OptIn(ExperimentalMetricApi::class)
@RunWith(AndroidJUnit4::class)
class ShellBenchmarks {

    @get:Rule
    val rule = MacrobenchmarkRule()

    private val compilation = CompilationMode.Partial(BaselineProfileMode.UseIfAvailable)

    @Test
    fun startupCold() = startup(StartupMode.COLD)

    @Test
    fun startupWarm() = startup(StartupMode.WARM)

    private fun startup(mode: StartupMode) = rule.measureRepeated(
        packageName = TARGET,
        metrics = listOf(StartupTimingMetric()),
        compilationMode = compilation,
        startupMode = mode,
        iterations = STARTUP_ITERATIONS,
        setupBlock = { pressHome() },
    ) {
        launchToTonight()
    }

    @Test
    fun libraryScroll() = rule.measureRepeated(
        packageName = TARGET,
        metrics = listOf(FrameTimingMetric(), MemoryUsageMetric(MemoryUsageMetric.Mode.Max)),
        compilationMode = compilation,
        iterations = FRAME_ITERATIONS,
        setupBlock = {
            relaunchToTonight()
            selectTab(Ui.TAB_LIBRARY)
            device.await(By.textContains(ShelfFixtures.TITLE_PREFIX))
        },
    ) {
        flingLibrary()
    }

    @Test
    fun tabSwitch() = rule.measureRepeated(
        packageName = TARGET,
        metrics = listOf(FrameTimingMetric()),
        compilationMode = compilation,
        iterations = FRAME_ITERATIONS,
        setupBlock = { relaunchToTonight() },
    ) {
        repeat(2) {
            listOf(Ui.TAB_LIBRARY, Ui.TAB_SEARCH, Ui.TAB_STATS, Ui.TAB_TONIGHT).forEach {
                selectTab(it)
            }
        }
    }

    @Test
    fun bookDetailPushPop() = rule.measureRepeated(
        packageName = TARGET,
        metrics = listOf(FrameTimingMetric()),
        compilationMode = compilation,
        iterations = FRAME_ITERATIONS,
        setupBlock = {
            relaunchToTonight()
            selectTab(Ui.TAB_LIBRARY)
        },
    ) {
        repeat(3) { round ->
            // The first few rows on screen, whichever books sort there.
            device.await(By.textStartsWith(ShelfFixtures.TITLE_PREFIX))
            device.findObjects(By.textStartsWith(ShelfFixtures.TITLE_PREFIX))
                .sortedBy { it.visibleBounds.top }[round].click()
            device.await(By.text(Ui.CONTENTS))
            device.pressBack()
            device.await(By.textContains(ShelfFixtures.TITLE_PREFIX))
        }
    }

    @Test
    fun readerPageTurnsLatin() = pageTurns(Ui.latinBook)

    @Test
    fun readerPageTurnsCjk() = pageTurns(Ui.cjkBook)

    private fun pageTurns(title: String) = rule.measureRepeated(
        packageName = TARGET,
        metrics = listOf(FrameTimingMetric(), MemoryUsageMetric(MemoryUsageMetric.Mode.Max)),
        compilationMode = compilation,
        iterations = FRAME_ITERATIONS,
        setupBlock = {
            relaunchToTonight()
            openReader(title)
        },
    ) {
        repeat(PAGE_TURNS) { swipeToNextPage() }
    }

    private companion object {
        const val STARTUP_ITERATIONS = 10
        const val FRAME_ITERATIONS = 5
        const val PAGE_TURNS = 15
    }
}
