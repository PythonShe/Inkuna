package app.inkuna.android.ui.reader

/**
 * The reader's vertical reading band, mirrored verbatim by the iOS shell
 * (`apps/ios/Inkuna/Reader/ReaderMetrics.swift`): both platforms must
 * render the same air around the page on comparable hardware. Change a
 * value here, change its sibling too. Values are dp; insets go in and
 * bands come out as dp as well.
 *
 * Phones pad relative to the system insets (the caller hands in the
 * larger of the status-bar and display-cutout insets, so the bonus is
 * pure breathing room) with floors so inset-less devices never feel
 * cramped. Tablets have no cutout and a broad canvas: a fixed, generous
 * band, not an inset-driven one.
 */
object ReaderMetrics {
    /** Air between the top system inset and the first line on phones. */
    const val PHONE_TOP_BONUS = 12f

    /** Floor for the top band on phones with small top insets. */
    const val PHONE_TOP_MINIMUM = 40f

    /** Air between the bottom system inset and the last line on phones,
     *  wide enough that the page-info footer lives inside the band. */
    const val PHONE_BOTTOM_BONUS = 28f

    /** Floor for the bottom band on phones with button navigation. */
    const val PHONE_BOTTOM_MINIMUM = 48f

    /** Fixed top and bottom band on tablets. */
    const val TABLET_VERTICAL = 64f

    /** The footer's bottom edge sits this far above the bottom inset. */
    const val FOOTER_LIFT = 6f

    fun contentTop(systemTopDp: Float, isTablet: Boolean): Float =
        if (isTablet) TABLET_VERTICAL else maxOf(systemTopDp + PHONE_TOP_BONUS, PHONE_TOP_MINIMUM)

    fun contentBottom(systemBottomDp: Float, isTablet: Boolean): Float =
        if (isTablet) TABLET_VERTICAL else maxOf(systemBottomDp + PHONE_BOTTOM_BONUS, PHONE_BOTTOM_MINIMUM)
}
