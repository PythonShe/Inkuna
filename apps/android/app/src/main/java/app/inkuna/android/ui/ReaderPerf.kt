package app.inkuna.android.ui

/** When the tap that opened the reader landed, for its first-page timing log. */
object ReaderPerf {
    @Volatile var tapUptimeMs: Long = 0L
}
