package app.inkuna.android.ui.widget

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.text.TextUtils
import android.util.TypedValue
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.ViewGroup
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.Button
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import app.inkuna.android.R
import app.inkuna.android.model.BookRow
import app.inkuna.android.ui.theme.InkText
import app.inkuna.android.ui.theme.InkTextStyle
import app.inkuna.android.ui.theme.bindPalette
import app.inkuna.android.ui.theme.textStyle
import app.inkuna.android.ui.view.WRAP
import app.inkuna.android.ui.view.dp

/** Heading serif at a smaller size, the title line under shelf covers. */
private val shelfTitle = InkTextStyle(serif = true, weight = 500, sizeSp = 14f, lineHeightSp = 18f)

/** Heading serif for list rows. */
private val rowTitle = InkTextStyle(serif = true, weight = 500, sizeSp = 17f, lineHeightSp = 22f)

/**
 * Library and search result row: cover, title/author, progress, and a
 * cloud badge for a book not on the device.
 *
 * A hand-measured [ViewGroup] rather than nested linear layouts: rows are
 * what a long library flings through, so each measures in one pass.
 */
class BookListRowView(context: Context) : ViewGroup(context) {

    private val cover = BookCoverView(context)
    private val title = TextView(context).apply {
        textStyle(rowTitle)
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
    }
    private val author = TextView(context).apply {
        textStyle(InkText.label)
        typeface = Typeface.create(Typeface.SANS_SERIF, 400, false)
    }
    private val progressBar = InkProgressBar(context)
    private val percent = TextView(context).apply { textStyle(InkText.caption) }
    private val cloud = ImageView(context).apply {
        setImageResource(R.drawable.ic_cloud_download)
        contentDescription = context.getString(R.string.a11y_not_downloaded)
    }

    private val coverWidth = dp(52)
    private val gap = dp(14)
    private val padV = dp(12)

    init {
        addView(cover)
        addView(title)
        addView(author)
        addView(progressBar)
        addView(percent)
        addView(cloud)
        isClickable = true
        isFocusable = true
        background = context.selectableBackground()
        bindPalette { ink ->
            title.setTextColor(ink.textDisplay)
            author.setTextColor(ink.textSecondary)
            percent.setTextColor(ink.textTertiary)
            cloud.imageTintList = ColorStateList.valueOf(ink.textTertiary)
        }
    }

    fun bind(book: BookRow, downloaded: Boolean = true) {
        cover.bind(book.title, book.author, book.seed, book.coverPath)
        title.text = book.title
        author.text = book.author
        val progress = book.progress
        val showProgress = progress != null
        progressBar.visibility = if (showProgress) VISIBLE else GONE
        percent.visibility = if (showProgress) VISIBLE else GONE
        if (progress != null) {
            progressBar.setProgress(progress, animate = false)
            percent.text = context.getString(R.string.reader_percent, progress)
        }
        cloud.visibility = if (downloaded) GONE else VISIBLE
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val width = MeasureSpec.getSize(widthMeasureSpec)
        val exactly = MeasureSpec.EXACTLY
        cover.measure(MeasureSpec.makeMeasureSpec(coverWidth, exactly), 0)
        val cloudSpace = if (cloud.visibility == VISIBLE) {
            cloud.measure(MeasureSpec.makeMeasureSpec(dp(20), exactly), MeasureSpec.makeMeasureSpec(dp(20), exactly))
            dp(20) + gap
        } else {
            0
        }
        val textWidth = (width - paddingLeft - paddingRight - coverWidth - gap - cloudSpace).coerceAtLeast(0)
        val atMost = MeasureSpec.makeMeasureSpec(textWidth, MeasureSpec.AT_MOST)
        val unspecified = MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED)
        title.measure(MeasureSpec.makeMeasureSpec(textWidth, exactly), unspecified)
        author.measure(atMost, unspecified)
        var column = title.measuredHeight + dp(2) + author.measuredHeight
        if (progressBar.visibility == VISIBLE) {
            progressBar.measure(MeasureSpec.makeMeasureSpec(dp(72), exactly), unspecified)
            percent.measure(atMost, unspecified)
            column += dp(8) + maxOf(progressBar.measuredHeight, percent.measuredHeight)
        }
        val height = maxOf(cover.measuredHeight, column) + 2 * padV
        setMeasuredDimension(width, height)
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        val rtl = layoutDirection == LAYOUT_DIRECTION_RTL
        val w = r - l
        val h = b - t
        fun place(child: View, start: Int, top: Int) {
            val left = if (rtl) w - start - child.measuredWidth else start
            child.layout(left, top, left + child.measuredWidth, top + child.measuredHeight)
        }
        var x = paddingLeft
        place(cover, x, (h - cover.measuredHeight) / 2)
        x += coverWidth + gap
        var column = title.measuredHeight + dp(2) + author.measuredHeight
        val progressRow = if (progressBar.visibility == VISIBLE) {
            maxOf(progressBar.measuredHeight, percent.measuredHeight)
        } else {
            0
        }
        if (progressRow > 0) column += dp(8) + progressRow
        var y = (h - column) / 2
        place(title, x, y)
        y += title.measuredHeight + dp(2)
        place(author, x, y)
        y += author.measuredHeight
        if (progressRow > 0) {
            y += dp(8)
            place(progressBar, x, y + (progressRow - progressBar.measuredHeight) / 2)
            place(percent, x + progressBar.measuredWidth + dp(8), y + (progressRow - percent.measuredHeight) / 2)
        }
        if (cloud.visibility == VISIBLE) {
            place(cloud, w - paddingRight - cloud.measuredWidth, (h - cloud.measuredHeight) / 2)
        }
    }

    override fun getAccessibilityClassName(): CharSequence = Button::class.java.name
}

/**
 * A library grid tile: the cover with its title beneath, nothing else (the
 * shelf treatment minus the author line), so a wall of covers stays quiet.
 * The author still reaches assistive tech through the tile's label,
 * matching the list rows.
 */
class BookGridCellView(context: Context) : LinearLayout(context) {
    private val cover = BookCoverView(context)
    private val title = TextView(context).apply {
        textStyle(shelfTitle)
        maxLines = 2
        ellipsize = TextUtils.TruncateAt.END
    }

    /** Re-declared for TalkBack: the tile hides its children, so a long
     *  press menu is invisible unless named as a custom action. */
    var onMenu: (() -> Unit)? = null

    init {
        orientation = VERTICAL
        addView(cover)
        addView(title, LayoutParams(WRAP, WRAP).apply { topMargin = dp(9) })
        isClickable = true
        isFocusable = true
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_YES
        title.importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        bindPalette { title.setTextColor(it.textDisplay) }
    }

    fun bind(book: BookRow) {
        cover.bind(book.title, book.author, book.seed, book.coverPath)
        title.text = book.title
        contentDescription = context.getString(R.string.a11y_book_row, book.title, book.author)
    }

    override fun onInitializeAccessibilityNodeInfo(info: AccessibilityNodeInfo) {
        super.onInitializeAccessibilityNodeInfo(info)
        if (onMenu != null) {
            info.addAction(
                AccessibilityNodeInfo.AccessibilityAction(
                    R.id.a11y_book_actions,
                    context.getString(R.string.a11y_book_actions),
                )
            )
        }
    }

    override fun performAccessibilityAction(action: Int, arguments: android.os.Bundle?): Boolean {
        if (action == R.id.a11y_book_actions) {
            onMenu?.invoke()
            return onMenu != null
        }
        return super.performAccessibilityAction(action, arguments)
    }

    override fun getAccessibilityClassName(): CharSequence = Button::class.java.name
}

/** A cover on a horizontal shelf: 104dp cover, title, author. */
class ShelfBookView(context: Context) : LinearLayout(context) {
    private val cover = BookCoverView(context)
    private val title = TextView(context).apply {
        textStyle(shelfTitle)
        maxLines = 2
        ellipsize = TextUtils.TruncateAt.END
    }
    private val author = TextView(context).apply {
        textStyle(InkText.caption)
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
    }

    init {
        orientation = VERTICAL
        addView(cover, LayoutParams(dp(104), WRAP))
        addView(title, LayoutParams(WRAP, WRAP).apply { topMargin = dp(9) })
        addView(author, LayoutParams(WRAP, WRAP).apply { topMargin = dp(2) })
        isClickable = true
        isFocusable = true
        // One spoken label for the whole tile.
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_YES
        title.importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        author.importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        bindPalette {
            title.setTextColor(it.textDisplay)
            author.setTextColor(it.textTertiary)
        }
    }

    fun bind(book: BookRow) {
        cover.bind(book.title, book.author, book.seed, book.coverPath)
        title.text = book.title
        author.text = book.author
        contentDescription = context.getString(R.string.a11y_book_row, book.title, book.author)
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) =
        super.onMeasure(MeasureSpec.makeMeasureSpec(dp(104), MeasureSpec.EXACTLY), heightMeasureSpec)

    override fun getAccessibilityClassName(): CharSequence = Button::class.java.name
}

/** Horizontal cover shelf. Shadows reach past the row because nothing in
 *  it clips. Rebinding reuses the tiles already there. */
class ShelfRow(context: Context) : HorizontalScrollView(context) {
    var onOpenBook: ((String) -> Unit)? = null
    private val strip = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        clipChildren = false
        clipToPadding = false
    }

    init {
        isHorizontalScrollBarEnabled = false
        clipChildren = false
        clipToPadding = false
        overScrollMode = OVER_SCROLL_NEVER
        addView(strip)
    }

    fun bind(books: List<BookRow>) {
        while (strip.childCount > books.size) strip.removeViewAt(strip.childCount - 1)
        books.forEachIndexed { index, book ->
            val tile = strip.getChildAt(index) as? ShelfBookView ?: ShelfBookView(context).also {
                strip.addView(it, LinearLayout.LayoutParams(WRAP, WRAP).apply {
                    if (index > 0) marginStart = dp(16)
                })
            }
            tile.bind(book)
            tile.setOnClickListener { onOpenBook?.invoke(book.id) }
        }
    }
}

/** The platform's bounded press ripple, the default touch feedback. */
fun Context.selectableBackground() = TypedValue().let {
    theme.resolveAttribute(android.R.attr.selectableItemBackground, it, true)
    getDrawable(it.resourceId)
}

/** A haptic that honors the in-app haptics setting. */
fun View.inkHaptic(type: Int = HapticFeedbackConstants.LONG_PRESS) {
    if (app.inkuna.android.model.AppSettings.get(context.applicationContext).snapshot.value.haptics) {
        performHapticFeedback(type)
    }
}
