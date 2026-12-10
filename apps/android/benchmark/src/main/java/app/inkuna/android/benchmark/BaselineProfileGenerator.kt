package app.inkuna.android.benchmark

import androidx.benchmark.macro.junit4.BaselineProfileRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Records the app's baseline profile from the journeys [ShellBenchmarks]
 * measures: cold start to Tonight, the tabs, a library fling, a book's
 * detail page and reader page turns. A sideloaded APK has no Play cloud
 * profile, so without this the shell's own code starts interpreted.
 *
 * Run through `scripts/android-baseline-profile.sh`, which copies the
 * result to `app/src/main/baseline-prof.txt`; needs [SeedLibrary] first.
 */
@RunWith(AndroidJUnit4::class)
class BaselineProfileGenerator {

    @get:Rule
    val rule = BaselineProfileRule()

    @Test
    fun generate() = rule.collect(packageName = TARGET) {
        relaunchToTonight()
        selectTab(Ui.TAB_SEARCH)
        selectTab(Ui.TAB_STATS)
        selectTab(Ui.TAB_LIBRARY)
        flingLibrary()
        openReader(Ui.latinBook)
        repeat(PAGE_TURNS) { swipeToNextPage() }
        device.pressBack()
        device.await(By.text(Ui.CONTENTS))
        device.pressBack()
    }

    private companion object {
        const val PAGE_TURNS = 6
    }
}
