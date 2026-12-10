package app.inkuna.android.ui.widget

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Decoded book covers, shared by every cover on screen.
 *
 * Keyed by path and target width, and sized in bytes: an eighth of the
 * heap (at most 64 MB) holds every thumbnail a large library scrolls
 * through, so returning to a list draws its covers on the first frame
 * instead of re-decoding them. Decodes go to hardware bitmaps, which upload
 * to the GPU once at decode rather than on first draw, the cost a scrolling
 * list would otherwise pay mid-fling.
 */
object CoverLoader {

    private val cache = object : LruCache<String, Bitmap>(
        (Runtime.getRuntime().maxMemory() / 8).toInt().coerceAtMost(64 * 1024 * 1024),
    ) {
        override fun sizeOf(key: String, value: Bitmap) = value.allocationByteCount
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    // Bounded so a fast fling queues decodes rather than saturating the IO
    // pool the core's own work shares.
    private val decoder = Dispatchers.IO.limitedParallelism(3)

    fun key(path: String, widthPx: Int) = "$path#$widthPx"

    /** A cover decoded earlier at this size, if still cached. */
    fun cached(path: String, widthPx: Int): Bitmap? = cache.get(key(path, widthPx))

    /**
     * Decodes [path] sampled to about [widthPx] off the main thread and
     * delivers it on the main thread; null for a missing or corrupt file.
     * Cancel the returned job when the view is rebound to another book.
     */
    fun load(path: String, widthPx: Int, onLoaded: (Bitmap?) -> Unit): Job = scope.launch {
        val key = key(path, widthPx)
        val bitmap = cache.get(key) ?: withContext(decoder) {
            decodeSampled(path, widthPx)
        }?.also { cache.put(key, it) }
        onLoaded(bitmap)
    }

    private fun decodeSampled(path: String, targetWidthPx: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(path, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        val options = BitmapFactory.Options().apply {
            // The tile is 2:3, so the height budget is 1.5x the width; a
            // pathologically tall cover must be sampled by its height too or
            // it allocates its full pixel count at inSampleSize 1.
            inSampleSize = sampleSize(bounds.outWidth, bounds.outHeight, targetWidthPx, targetWidthPx * 3 / 2)
            inPreferredConfig = Bitmap.Config.HARDWARE
        }
        return BitmapFactory.decodeFile(path, options)
    }

    /** Largest power of two keeping both decoded axes at or above target. */
    private fun sampleSize(sourceWidth: Int, sourceHeight: Int, targetWidth: Int, targetHeight: Int): Int {
        if (targetWidth <= 0 || targetHeight <= 0) return 1
        var sample = 1
        while (sourceWidth / (sample * 2) >= targetWidth || sourceHeight / (sample * 2) >= targetHeight) {
            sample *= 2
        }
        return sample
    }
}
