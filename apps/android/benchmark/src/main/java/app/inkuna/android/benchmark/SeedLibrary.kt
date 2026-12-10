package app.inkuna.android.benchmark

import android.content.ClipData
import android.content.Intent
import android.os.ParcelFileDescriptor
import androidx.core.content.FileProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Direction
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import java.io.File
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Not a benchmark: resets the benchmark app and fills its library, once per
 * device, before the suites in [ShellBenchmarks] run. Driven by
 * `scripts/android-benchmark.sh`, which first pushes any real books to
 * [HOST_BOOKS]; the synthetic [ShelfFixtures] shelf is always added.
 *
 * Everything goes through the app's own inbound import (one SEND_MULTIPLE
 * to `ImportIntentActivity`), so the seeded library is exactly what a reader
 * importing those files would have.
 */
@RunWith(AndroidJUnit4::class)
class SeedLibrary {

    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val device = UiDevice.getInstance(instrumentation)

    @Test
    fun seed() {
        device.executeShellCommand("pm clear $TARGET")

        val context = instrumentation.context
        val books = File(context.filesDir, "books").apply {
            deleteRecursively()
            mkdirs()
        }
        ShelfFixtures.write(books)
        copyHostBooks(books)

        // A cleared app starts in onboarding; walk it like a new reader.
        device.executeShellCommand("am start -W -n $TARGET/app.inkuna.android.MainActivity")
        device.await(By.text("Begin")).click()
        device.await(By.text("Continue")).click()
        device.await(By.text(Ui.TAB_TONIGHT))

        val uris = books.listFiles().orEmpty().sortedBy { it.name }.map {
            FileProvider.getUriForFile(context, AUTHORITY, it)
        }
        val clip = ClipData.newRawUri(null, uris.first()).apply {
            uris.drop(1).forEach { addItem(ClipData.Item(it)) }
        }
        context.startActivity(
            Intent(Intent.ACTION_SEND_MULTIPLE).apply {
                setClassName(TARGET, "app.inkuna.android.importing.ImportIntentActivity")
                type = "application/epub+zip"
                putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(uris))
                clipData = clip
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        )
        // A large real book can take minutes to import on an emulator, and a
        // long report pushes its Done button below the fold of the sheet.
        val deadline = System.currentTimeMillis() + 15 * 60_000L
        var done = device.findObject(By.text("Done"))
        while (done == null && System.currentTimeMillis() < deadline) {
            device.findObject(By.scrollable(true))?.scroll(Direction.DOWN, 1f)
            done = device.wait(Until.findObject(By.text("Done")), 2_000)
        }
        checkNotNull(done) { "The import never finished" }.click()
        device.waitForIdle()
        device.executeShellCommand("am force-stop $TARGET")
    }

    /** Copies what the host pushed into this APK's own files, which its
     *  FileProvider can serve; the shell user can read /data/local/tmp and
     *  hand the bytes over, the app process cannot. */
    private fun copyHostBooks(into: File) {
        val names = device.executeShellCommand("ls $HOST_BOOKS")
            .lines()
            .map(String::trim)
            .filter { it.isNotEmpty() && !it.contains("No such file") }
        names.forEachIndexed { index, name ->
            val extension = name.substringAfterLast('.', "epub").lowercase()
            val pfd = instrumentation.uiAutomation.executeShellCommand("cat $HOST_BOOKS/$name")
            ParcelFileDescriptor.AutoCloseInputStream(pfd).use { input ->
                File(into, "real-%02d.%s".format(index, extension)).outputStream().use { output ->
                    input.copyTo(output)
                }
            }
        }
    }

    companion object {
        const val AUTHORITY = "app.inkuna.android.benchmark.books"

        /** Real books from the host, with shell-safe names
         *  (see scripts/android-benchmark.sh). */
        const val HOST_BOOKS = "/data/local/tmp/inkuna-bench-books"
    }
}
