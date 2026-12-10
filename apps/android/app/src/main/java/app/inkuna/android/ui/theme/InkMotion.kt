package app.inkuna.android.ui.theme

/** Motion durations (tokens/motion.css), in ms; the curves are
 *  [InkEasing]. Settles, never bounces. */
object InkMotion {
    /** Press feedback, small swaps. */
    const val durFast = 180

    /** Default fades, color changes, pushes. */
    const val durMed = 320

    /** Large surfaces and long hand-offs. */
    const val durSlow = 560
}
