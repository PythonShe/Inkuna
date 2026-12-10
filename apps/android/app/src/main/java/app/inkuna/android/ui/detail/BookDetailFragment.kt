package app.inkuna.android.ui.detail

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.os.Bundle
import android.text.TextUtils
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.os.bundleOf
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.fragment.app.viewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import app.inkuna.android.R
import app.inkuna.android.ui.nav.InkFragment
import app.inkuna.android.ui.nav.Navigator
import app.inkuna.android.ui.theme.InkText
import app.inkuna.android.ui.theme.InkTextStyle
import app.inkuna.android.ui.theme.bindPalette
import app.inkuna.android.ui.theme.textStyle
import app.inkuna.android.ui.view.MATCH
import app.inkuna.android.ui.view.WRAP
import app.inkuna.android.ui.view.dp
import app.inkuna.android.ui.widget.BookCoverView
import app.inkuna.android.ui.widget.InkButton
import app.inkuna.android.ui.widget.InkButtonVariant
import app.inkuna.android.ui.widget.InkIconButton
import app.inkuna.android.ui.widget.InkProgressBar
import app.inkuna.android.ui.widget.RemoveBookDialogFragment
import app.inkuna.android.ui.widget.RemoveFailedDialogFragment
import app.inkuna.android.ui.widget.emptyState
import app.inkuna.android.ui.widget.inkText
import app.inkuna.android.ui.widget.sectionTitle
import app.inkuna.android.ui.widget.selectableBackground
import kotlinx.coroutines.launch

private val chapterTitle = InkTextStyle(serif = true, weight = 400, sizeSp = 16f, lineHeightSp = 21f)
private val chapterTitleCurrent = InkTextStyle(serif = true, weight = 600, sizeSp = 16f, lineHeightSp = 21f)

/**
 * Book detail: the cover held at arm's length, progress, and the core's
 * table of contents with the saved position's chapter inked in accent. A
 * chapter row opens the reader at that chapter; the button resumes the
 * saved position.
 *
 * One recycler for the whole screen: a long book's contents run to
 * hundreds of rows, and only the visible ones are built.
 */
class BookDetailFragment : InkFragment() {

    private val publicationId: String
        get() = requireArguments().getString(ARG_PUBLICATION).orEmpty()

    private val model: BookDetailViewModel by viewModels { BookDetailViewModel.factory(publicationId) }

    private var header: Header? = null
    private val adapter = DetailAdapter()

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        val context = requireContext()
        header = Header(context)
        val margin = dp(20)
        return RecyclerView(context).apply {
            layoutManager = LinearLayoutManager(context)
            adapter = this@BookDetailFragment.adapter
            itemAnimator = null
            clipToPadding = false
            bindPalette { setBackgroundColor(it.bgApp) }
            ViewCompat.setOnApplyWindowInsetsListener(this) { view, insets ->
                val safe = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
                view.setPadding(margin + safe.left, safe.top + dp(12), margin + safe.right, safe.bottom + dp(64))
                insets
            }
        }
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        childFragmentManager.setFragmentResultListener(RemoveBookDialogFragment.RESULT_CONFIRMED, viewLifecycleOwner) { _, _ ->
            // The callback lands after the core answers; by then this
            // fragment may be gone (rotation, back), and only a live one
            // should leave the screen.
            model.delete(onDone = { (activity as? Navigator.Host)?.navigator?.takeIf { isAdded }?.pop() })
        }
        // The core deletes the file and the cover along with the row, so
        // there is no undo to offer: a failure is reported plainly instead.
        childFragmentManager.setFragmentResultListener(RemoveFailedDialogFragment.RESULT_DISMISSED, viewLifecycleOwner) { _, _ ->
            model.clearRemoveFailure()
        }
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                model.state.collect(::render)
            }
        }
    }

    // Progress moves while the reader is open; the screen behind it is
    // stale by the time the reader is popped.
    override fun onResume() {
        super.onResume()
        model.reload()
    }

    override fun onDestroyView() {
        // The adapter outlives the view on the back stack; detaching lets
        // RecyclerView drop its holders, which pin the old view tree.
        (view as? RecyclerView)?.adapter = null
        super.onDestroyView()
        header = null
    }

    private fun render(state: BookDetailViewModel.UiState) {
        header?.bind(state)
        val book = state.book
        val items = buildList {
            add(Item.Head)
            // Still fetching: the screen holds quiet instead of flashing
            // placeholder metadata that names the wrong book.
            if (book != null) {
                add(Item.Section)
                if (state.chapters.isEmpty()) {
                    add(Item.Empty(R.string.detail_no_contents))
                } else {
                    state.chapters.forEachIndexed { index, chapter ->
                        add(Item.Chapter(chapter, index, index == state.currentChapterIndex))
                    }
                }
            } else if (state.failed) {
                add(Item.Empty(R.string.library_unopenable))
            }
        }
        adapter.submitList(items)
        if (state.removeFailed) RemoveFailedDialogFragment.show(childFragmentManager)
    }

    private fun read(chapterHref: String?) = navigator.openReader(publicationId, chapterHref)

    /** Back, cover, title, progress and the action capsules. */
    private inner class Header(context: Context) : LinearLayout(context) {
        private val book = LinearLayout(context).apply {
            orientation = VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
        }
        private val cover = BookCoverView(context)
        private val title = context.inkText(InkText.displaySmall) { it.textDisplay }.apply {
            gravity = Gravity.CENTER_HORIZONTAL
        }
        private val author = context.inkText(InkText.label.copy(weight = 400)) { it.textSecondary }
        private val progress = InkProgressBar(context)
        private val position = context.inkText(InkText.caption) { it.textTertiary }
        private val finish = InkButton(context, InkButtonVariant.Secondary).apply {
            fillWidth()
            setOnClickListener { model.toggleFinished() }
        }

        init {
            orientation = VERTICAL
            addView(InkIconButton(context, R.drawable.ic_arrow_back).apply {
                contentDescription = getString(R.string.a11y_back)
                setOnClickListener { navigator.pop() }
            }, LayoutParams(WRAP, WRAP))
            book.addView(cover, LayoutParams(dp(150), WRAP))
            book.addView(title, LayoutParams(MATCH, WRAP).apply { topMargin = dp(22) })
            book.addView(author, LayoutParams(WRAP, WRAP).apply { topMargin = dp(5) })
            book.addView(progress, LayoutParams(dp(200), WRAP).apply { topMargin = dp(20) })
            book.addView(position, LayoutParams(WRAP, WRAP).apply { topMargin = dp(8) })
            // The capsules read as a unit; the narrower ones stretch to the
            // widest. Each sits in a 48dp touch box around a 40dp pill, so
            // the stack overlaps the boxes to keep the design's 8dp gaps.
            val overlap = -(dp(48) - dp(40)) + dp(8)
            book.addView(LinearLayout(context).apply {
                orientation = VERTICAL
                addView(InkButton(context).apply {
                    text = getString(R.string.tonight_keep_reading)
                    setIcon(R.drawable.ic_auto_stories)
                    fillWidth()
                    setOnClickListener { read(null) }
                }, LayoutParams(MATCH, WRAP))
                // Explicit shelf toggle: un-finishing sticks even at
                // end-of-book, because auto-finish only fires on an upward
                // crossing of the threshold.
                addView(finish, LayoutParams(MATCH, WRAP).apply { topMargin = overlap })
                // Destructive, so it is quiet ink rather than a third filled
                // pill, and it sits last: past everything the screen is
                // actually inviting you to do.
                addView(InkButton(context, InkButtonVariant.Danger).apply {
                    text = getString(R.string.remove_action)
                    setIcon(R.drawable.ic_delete_outline)
                    fillWidth()
                    setOnClickListener { confirmRemove() }
                }, LayoutParams(MATCH, WRAP).apply { topMargin = overlap })
            }, LayoutParams(WRAP, WRAP).apply { topMargin = dp(18) - (dp(48) - dp(40)) / 2 })
            addView(book, LayoutParams(MATCH, WRAP).apply { topMargin = dp(18) })
        }

        fun bind(state: BookDetailViewModel.UiState) {
            val row = state.book
            book.visibility = if (row == null) GONE else VISIBLE
            if (row == null) return
            cover.bind(row.title, row.author, row.seed, row.coverPath)
            title.text = row.title
            author.text = row.author
            val percent = row.progress ?: 0
            progress.setProgress(percent)
            // The honest position line, entirely in the core's position
            // space: "p. N of M" only when the book carries a coordinate the
            // core can resolve to a position, and knows its count; never a
            // fictional page number.
            //
            // ENGINE-SWAP INTERIM: this does NOT match the reader's own
            // page-info line, which is core-computed from the canonical
            // projection (different N and M for the same book). Only books
            // whose coordinate came from the core's rebaseline show a page
            // number here at all; the reader writes no coordinate during the
            // interim, so a freshly-read book degrades to the percentage
            // rather than showing a number that disagrees with its own
            // percentage. The two lines converge when the reader moves onto
            // the core engine.
            val at = state.position
            val count = state.positionCount
            position.text = if (at != null && count != null && count > 0) {
                getString(R.string.reader_page_info, at, count, percent)
            } else {
                getString(R.string.reader_percent, percent)
            }
            finish.text = getString(if (state.finished) R.string.detail_move_to_reading else R.string.detail_mark_finished)
            finish.setIcon(if (state.finished) R.drawable.ic_undo else R.drawable.ic_check_circle)
        }
    }

    private fun confirmRemove() {
        val title = model.state.value.book?.title ?: return
        RemoveBookDialogFragment.show(childFragmentManager, publicationId, title)
    }

    /** A TOC row: numeral and title, nested entries stepping in with their
     *  depth, a hairline beneath. The current chapter is inked in accent. */
    private class ChapterRowView(context: Context) : LinearLayout(context) {
        private val numeral = TextView(context).apply {
            textStyle(InkText.caption)
            minWidth = dp(26)
        }
        private val title = TextView(context).apply {
            maxLines = 3
            ellipsize = TextUtils.TruncateAt.END
        }
        private val hairline = Paint()
        private var current = false
        private var accent = 0
        private var tertiary = 0
        private var display = 0

        init {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            isClickable = true
            isFocusable = true
            background = context.selectableBackground()
            setWillNotDraw(false)
            addView(numeral, LayoutParams(WRAP, WRAP))
            addView(title, LayoutParams(0, WRAP, 1f).apply { marginStart = dp(12) })
            // One spoken label for the row.
            numeral.importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
            title.importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
            bindPalette {
                accent = it.accentText
                tertiary = it.textTertiary
                display = it.textDisplay
                hairline.color = it.borderHairline
                paint()
                invalidate()
            }
        }

        fun bind(chapter: BookDetailViewModel.DetailChapter, current: Boolean) {
            this.current = current
            numeral.text = chapter.numeral
            title.text = chapter.title
            title.textStyle(if (current) chapterTitleCurrent else chapterTitle)
            paint()
            val start = dp(2) + dp(chapter.depth.coerceAtMost(4) * 14)
            setPaddingRelative(start, dp(13), dp(2), dp(13))
            contentDescription = context.getString(R.string.a11y_chapter_row_no_page, chapter.numeral, chapter.title)
        }

        private fun paint() {
            numeral.setTextColor(if (current) accent else tertiary)
            title.setTextColor(if (current) accent else display)
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            // A device pixel, whatever the density: the hairline token.
            canvas.drawRect(0f, height - 1f, width.toFloat(), height.toFloat(), hairline)
        }

        override fun getAccessibilityClassName(): CharSequence = Button::class.java.name
    }

    private sealed interface Item {
        data object Head : Item
        data object Section : Item
        data class Empty(val message: Int) : Item
        data class Chapter(val chapter: BookDetailViewModel.DetailChapter, val index: Int, val current: Boolean) : Item
    }

    private class Holder(view: View) : RecyclerView.ViewHolder(view)

    private inner class DetailAdapter : ListAdapter<Item, Holder>(Diff) {
        override fun getItemViewType(position: Int) = when (getItem(position)) {
            Item.Head -> TYPE_HEAD
            Item.Section -> TYPE_SECTION
            is Item.Empty -> TYPE_EMPTY
            is Item.Chapter -> TYPE_CHAPTER
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
            val context = parent.context
            val view = when (viewType) {
                // Fragment-owned and never recycled: it holds the screen's
                // bound state, rebound from render().
                TYPE_HEAD -> header!!.also { (it.parent as? ViewGroup)?.removeView(it) }
                TYPE_SECTION -> context.sectionTitle(getString(R.string.detail_contents)).apply {
                    setPadding(0, dp(40), 0, dp(8))
                }
                TYPE_EMPTY -> context.emptyState()
                else -> ChapterRowView(context)
            }
            view.layoutParams = RecyclerView.LayoutParams(MATCH, WRAP)
            return Holder(view).apply { if (viewType == TYPE_HEAD) setIsRecyclable(false) }
        }

        override fun onBindViewHolder(holder: Holder, position: Int) {
            when (val item = getItem(position)) {
                is Item.Empty -> (holder.itemView as TextView).setText(item.message)
                is Item.Chapter -> (holder.itemView as ChapterRowView).apply {
                    bind(item.chapter, item.current)
                    setOnClickListener { read(item.chapter.href) }
                }
                else -> Unit
            }
        }
    }

    private object Diff : DiffUtil.ItemCallback<Item>() {
        override fun areItemsTheSame(old: Item, new: Item) = when {
            old is Item.Chapter && new is Item.Chapter -> old.index == new.index
            else -> old == new || (old is Item.Empty && new is Item.Empty)
        }

        override fun areContentsTheSame(old: Item, new: Item) = old == new
    }

    companion object {
        private const val ARG_PUBLICATION = "publicationId"
        private const val TYPE_HEAD = 0
        private const val TYPE_SECTION = 1
        private const val TYPE_EMPTY = 2
        private const val TYPE_CHAPTER = 3

        fun newInstance(publicationId: String) = BookDetailFragment().apply {
            arguments = bundleOf(ARG_PUBLICATION to publicationId)
        }
    }
}
