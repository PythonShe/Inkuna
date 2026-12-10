package app.inkuna.android.ui.library

import android.content.Context
import android.graphics.Rect
import android.os.Bundle
import android.text.SpannableString
import android.text.style.ForegroundColorSpan
import android.view.HapticFeedbackConstants
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.PopupMenu
import androidx.annotation.StringRes
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.fragment.app.viewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import app.inkuna.android.R
import app.inkuna.android.model.AppSettings
import app.inkuna.android.model.BookRow
import app.inkuna.android.ui.importing.BookImportHost
import app.inkuna.android.ui.importing.addBooksButton
import app.inkuna.android.ui.importing.emptyLibraryInvite
import app.inkuna.android.ui.nav.Destination
import app.inkuna.android.ui.nav.InkFragment
import app.inkuna.android.ui.theme.InkThemeController
import app.inkuna.android.ui.theme.bindPalette
import app.inkuna.android.ui.view.MATCH
import app.inkuna.android.ui.view.WRAP
import app.inkuna.android.ui.view.dp
import app.inkuna.android.ui.widget.BookGridCellView
import app.inkuna.android.ui.widget.BookListRowView
import app.inkuna.android.ui.widget.InkIconButton
import app.inkuna.android.ui.widget.InkSearchField
import app.inkuna.android.ui.widget.InkSegmentedControl
import app.inkuna.android.ui.widget.RemoveBookDialogFragment
import app.inkuna.android.ui.widget.RemoveFailedDialogFragment
import app.inkuna.android.ui.widget.displayTitle
import app.inkuna.android.ui.widget.emptyState
import app.inkuna.android.ui.widget.inkHaptic
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

/** The cover width the grid aims for on phones (the shelf tile width);
 *  columns are however many fit, never fewer than two. Matches iOS. */
private const val GRID_CELL_TARGET_DP = 104

/** The airier target on tablets (smallest screen width >= 600dp, the
 *  platform's own sw600dp convention): an 11" tablet lands on three columns
 *  in portrait and four in landscape. Matches iOS. */
private const val GRID_CELL_TARGET_TABLET_DP = 250

private const val GRID_GAP_DP = 12
private const val GRID_ROW_GAP_DP = 20

@StringRes
private fun emptyMessage(emptiness: LibraryEmptiness): Int = when (emptiness) {
    is LibraryEmptiness.WholeLibrary -> R.string.library_empty_all
    is LibraryEmptiness.Shelf -> when (emptiness.kind) {
        LibraryEmptiness.Shelf.Kind.Finished -> R.string.library_empty_finished
        LibraryEmptiness.Shelf.Kind.Wishlist -> R.string.library_empty_wishlist
        LibraryEmptiness.Shelf.Kind.NoMatches -> R.string.library_empty_query
        LibraryEmptiness.Shelf.Kind.Unopenable -> R.string.library_unopenable
        LibraryEmptiness.Shelf.Kind.Reading -> R.string.library_empty_reading
    }
}

private val SEGMENT_LABELS = mapOf(
    LibrarySegment.Reading to R.string.library_seg_reading,
    LibrarySegment.Finished to R.string.library_seg_finished,
    LibrarySegment.Wishlist to R.string.library_seg_wishlist,
)

/**
 * The Library tab: search, the Reading/Finished/Wishlist segments, and the
 * books, as list rows or a cover grid (the reader's persisted choice). The
 * whole tab is one recycler: the header is a full-span item, list rows span
 * every column, and search results always come back as list rows (a
 * match's title and author are the evidence it matched).
 *
 * TODO(core): the Wishlist segment has no core shelf yet (file-less
 * publications are deferred to their own spec), so it stays visible and
 * empty.
 */
class LibraryFragment : InkFragment() {

    private val model: LibraryViewModel by viewModels()
    private val importer = BookImportHost(this) { model.reload() }
    private val settings by lazy { AppSettings.get(requireContext().applicationContext) }

    private var header: View? = null
    private var search: InkSearchField? = null
    private var segments: InkSegmentedControl? = null
    private var viewMode: InkIconButton? = null
    private var list: LibraryList? = null
    private val libraryAdapter = LibraryAdapter()

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        val context = requireContext()
        val search = InkSearchField(context).apply {
            placeholder = getString(R.string.library_search_placeholder)
            onQuery = model::setQuery
        }
        val segments = InkSegmentedControl(context).apply {
            // Addressed by index: two shelves may well share a translation,
            // and a label round-trip would then pick the wrong one.
            setOptions(LibrarySegment.entries.map { getString(SEGMENT_LABELS.getValue(it)) }, 0)
            onSelect = { index -> model.setSegment(LibrarySegment.entries[index]) }
        }
        val viewMode = InkIconButton(context, R.drawable.ic_grid_view).apply {
            bindPalette { tint = it.textDisplay }
            setOnClickListener { settings.setLibraryGrid(!settings.snapshot.value.libraryGrid) }
        }
        header = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            // The "+" rides beside the title, as it does on iOS: one
            // affordance in one place across both shells.
            addView(LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = android.view.Gravity.CENTER_VERTICAL
                addView(context.displayTitle(getString(R.string.library_title)), LinearLayout.LayoutParams(0, WRAP, 1f))
                addView(viewMode)
                addView(addBooksButton(context, importer::pick))
            }, LinearLayout.LayoutParams(MATCH, WRAP))
            addView(search, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(20) })
            addView(segments, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(16) })
            setPadding(0, 0, 0, dp(8))
        }
        this.search = search
        this.segments = segments
        this.viewMode = viewMode
        return LibraryList(context).also {
            it.adapter = libraryAdapter
            list = it
        }
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        importer.attach()
        childFragmentManager.setFragmentResultListener(RemoveBookDialogFragment.RESULT_CONFIRMED, viewLifecycleOwner) { _, result ->
            view.inkHaptic(HapticFeedbackConstants.CONFIRM)
            model.remove(result.getString(RemoveBookDialogFragment.ARG_ID)!!)
        }
        childFragmentManager.setFragmentResultListener(RemoveFailedDialogFragment.RESULT_DISMISSED, viewLifecycleOwner) { _, _ ->
            model.clearRemoveFailure()
        }
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                model.state.combine(settings.snapshot) { state, prefs -> state to prefs.libraryGrid }
                    .collect { (state, grid) -> render(state, grid) }
            }
        }
    }

    // Shelf membership moves behind this screen's back: a book marked
    // finished on its detail screen must have changed shelves by the time
    // the pop lands here (the Tonight tab reloads the same way).
    override fun onResume() {
        super.onResume()
        model.reload()
    }

    override fun onDestroyView() {
        super.onDestroyView()
        header = null
        search = null
        segments = null
        viewMode = null
        // The adapter outlives the view on the back stack; detaching lets
        // RecyclerView drop its holders, which pin the old view tree.
        list?.adapter = null
        list = null
    }

    private fun render(state: LibraryUiState, gridPreferred: Boolean) {
        search?.setQuery(state.query)
        segments?.select(LibrarySegment.entries.indexOf(state.segment))
        // The glyph shows what a tap switches to: rows while the grid is up.
        viewMode?.apply {
            setIcon(if (gridPreferred) R.drawable.ic_list else R.drawable.ic_grid_view)
            contentDescription = getString(if (gridPreferred) R.string.library_view_list else R.string.library_view_grid)
        }
        // Search results always render as rows: a match's title and author
        // are the evidence it matched, and covers alone can't carry that.
        val grid = gridPreferred && state.query.isBlank()
        val items = buildList {
            add(LibraryItem.Header)
            when {
                // Empty states stand full width; an empty library gets the
                // invitation to import, the one place a full block earns its
                // space over the "+" above.
                state.rows.isEmpty() -> add(LibraryItem.Empty(state.emptiness))
                else -> state.rows.forEachIndexed { index, row -> add(LibraryItem.Book(row, grid, index)) }
            }
        }
        libraryAdapter.submitList(items)

        // Resolved against the live rows: a book that left the shelf while
        // the confirmation was up takes the dialog with it.
        RemoveBookDialogFragment.dismissUnless(childFragmentManager, state.rows.map { it.id })
        // The shelf reports a refused removal the same way the detail screen
        // does: without it the book simply reappears with no explanation.
        if (state.removeFailed) RemoveFailedDialogFragment.show(childFragmentManager)
    }

    private fun open(id: String) = navigator.push(Destination.Detail(id))

    /** The long-press menu on a shelf item. Remove is its only entry today,
     *  so it stays a menu rather than a swipe: a swipe would exist on rows
     *  and vanish on grid tiles. */
    private fun showActions(anchor: View, book: BookRow) {
        anchor.inkHaptic()
        val remove = SpannableString(getString(R.string.remove_action)).apply {
            setSpan(ForegroundColorSpan(InkThemeController.palette.danger), 0, length, 0)
        }
        PopupMenu(anchor.context, anchor).apply {
            setForceShowIcon(true)
            menu.add(remove).setIcon(
                anchor.context.getDrawable(R.drawable.ic_delete_outline)?.mutate()?.apply {
                    setTint(InkThemeController.palette.danger)
                }
            ).setOnMenuItemClickListener {
                RemoveBookDialogFragment.show(childFragmentManager, book.id, book.title)
                true
            }
            show()
        }
    }

    private sealed interface LibraryItem {
        val key: String

        data object Header : LibraryItem {
            override val key = "header"
        }

        data class Empty(val emptiness: LibraryEmptiness) : LibraryItem {
            override val key = "empty"
        }

        /** [index] places the row gap: only grid rows after the first get
         *  one. */
        data class Book(val row: BookRow, val grid: Boolean, val index: Int) : LibraryItem {
            override val key = row.id
        }
    }

    private class Holder(view: View) : RecyclerView.ViewHolder(view)

    private inner class LibraryAdapter : ListAdapter<LibraryItem, Holder>(Diff) {
        private val ids = HashMap<String, Long>()

        init {
            setHasStableIds(true)
        }

        override fun getItemId(position: Int): Long =
            ids.getOrPut(getItem(position).key) { ids.size.toLong() }

        override fun getItemViewType(position: Int): Int = when (val item = getItem(position)) {
            LibraryItem.Header -> TYPE_HEADER
            is LibraryItem.Empty -> if (item.emptiness is LibraryEmptiness.WholeLibrary) TYPE_INVITE else TYPE_EMPTY
            is LibraryItem.Book -> if (item.grid) TYPE_CELL else TYPE_ROW
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
            val context = parent.context
            return when (viewType) {
                // The fragment owns the header, so the search field keeps its
                // text, focus and IME connection across mode and shelf
                // changes; it is never recycled into another position.
                TYPE_HEADER -> Holder(FrameLayout(context).apply {
                    val owned = header!!
                    (owned.parent as? ViewGroup)?.removeView(owned)
                    addView(owned)
                }).apply { setIsRecyclable(false) }
                TYPE_INVITE -> Holder(emptyLibraryInvite(context, importer::pick))
                TYPE_EMPTY -> Holder(context.emptyState())
                TYPE_CELL -> Holder(BookGridCellView(context))
                else -> Holder(BookListRowView(context))
            }.also { it.itemView.layoutParams = RecyclerView.LayoutParams(MATCH, WRAP) }
        }

        override fun onBindViewHolder(holder: Holder, position: Int) {
            when (val item = getItem(position)) {
                LibraryItem.Header -> Unit
                is LibraryItem.Empty -> (holder.itemView as? android.widget.TextView)
                    ?.setText(emptyMessage(item.emptiness))
                is LibraryItem.Book -> {
                    val row = item.row
                    when (val view = holder.itemView) {
                        is BookGridCellView -> {
                            view.bind(row)
                            view.onMenu = { showActions(view, row) }
                        }
                        // The core owns every book's file, so a listed book is
                        // always on disk: no cloud-only state to badge.
                        is BookListRowView -> view.bind(row, downloaded = true)
                    }
                    holder.itemView.setOnClickListener { open(row.id) }
                    holder.itemView.setOnLongClickListener {
                        showActions(it, row)
                        true
                    }
                }
            }
        }
    }

    private object Diff : DiffUtil.ItemCallback<LibraryItem>() {
        override fun areItemsTheSame(old: LibraryItem, new: LibraryItem) =
            old.key == new.key && old.javaClass == new.javaClass &&
                (old !is LibraryItem.Book || old.grid == (new as LibraryItem.Book).grid)

        override fun areContentsTheSame(old: LibraryItem, new: LibraryItem) = old == new
    }

    /**
     * The recycler with ScrollScreen's manners: page-margin gutters, air
     * below the status bar and above the tab bar, the keyboard as an inset
     * (edge-to-edge means no window resize), and scrolling or a tap on
     * quiet space putting the keyboard away, as the search screens on iOS
     * do. Columns adapt to whatever width the window offers (rotation,
     * split screen, tablets) from the target tile width, floored at two so
     * covers never balloon on narrow phones.
     */
    private inner class LibraryList(context: Context) : RecyclerView(context) {
        private val grid = GridLayoutManager(context, 2)
        private val margin = dp(20)
        private val gap = dp(GRID_GAP_DP)
        private val rowGap = dp(GRID_ROW_GAP_DP)
        private val cellTarget = dp(
            if (resources.configuration.smallestScreenWidthDp >= 600) GRID_CELL_TARGET_TABLET_DP else GRID_CELL_TARGET_DP
        )

        init {
            layoutManager = grid
            clipToPadding = false
            // Rows rebind in place; the default change cross-fade would
            // flash every cover on a reload.
            itemAnimator = null
            setPadding(margin, dp(24), margin, dp(32))
            grid.spanSizeLookup = object : GridLayoutManager.SpanSizeLookup() {
                override fun getSpanSize(position: Int): Int =
                    if (libraryAdapter.getItemViewType(position) == TYPE_CELL) 1 else grid.spanCount
            }
            addItemDecoration(CellSpacing())
            ViewCompat.setOnApplyWindowInsetsListener(this) { _, insets ->
                val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
                val location = IntArray(2)
                getLocationInWindow(location)
                val below = (rootView.height - location[1] - height).coerceAtLeast(0)
                val ime = (insets.getInsets(WindowInsetsCompat.Type.ime()).bottom - below).coerceAtLeast(0)
                setPadding(margin + bars.left, bars.top + dp(24), margin + bars.right, dp(32) + ime)
                insets
            }
            addOnScrollListener(object : OnScrollListener() {
                override fun onScrollStateChanged(recyclerView: RecyclerView, newState: Int) {
                    if (newState == SCROLL_STATE_DRAGGING) dismissKeyboard()
                }
            })
        }

        override fun onMeasure(widthSpec: Int, heightSpec: Int) {
            val available = MeasureSpec.getSize(widthSpec) - paddingLeft - paddingRight
            val columns = maxOf(2, (available + gap) / (cellTarget + gap))
            if (columns != grid.spanCount) grid.spanCount = columns
            super.onMeasure(widthSpec, heightSpec)
        }

        override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
            if (ev.actionMasked == MotionEvent.ACTION_DOWN) {
                val focused = findFocus() as? EditText
                if (focused != null && !hit(focused, ev)) dismissKeyboard()
            }
            return super.dispatchTouchEvent(ev)
        }

        private fun hit(view: View, ev: MotionEvent): Boolean {
            val location = IntArray(2)
            view.getLocationOnScreen(location)
            return ev.rawX >= location[0] && ev.rawX < location[0] + view.width &&
                ev.rawY >= location[1] && ev.rawY < location[1] + view.height
        }

        fun dismissKeyboard() {
            val focused = findFocus() as? EditText ?: return
            focused.clearFocus()
            context.getSystemService(InputMethodManager::class.java)?.hideSoftInputFromWindow(focused.windowToken, 0)
        }

        /** Equal cell widths with [gap] between columns, and [rowGap]
         *  above every grid row but the first; the header keeps its own
         *  rhythm. */
        private inner class CellSpacing : ItemDecoration() {
            override fun getItemOffsets(outRect: Rect, view: View, parent: RecyclerView, state: State) {
                val position = parent.getChildAdapterPosition(view)
                if (position == NO_POSITION || libraryAdapter.getItemViewType(position) != TYPE_CELL) return
                val columns = grid.spanCount
                val column = (view.layoutParams as GridLayoutManager.LayoutParams).spanIndex
                val start = column * gap / columns
                val end = gap - (column + 1) * gap / columns
                if (parent.layoutDirection == LAYOUT_DIRECTION_RTL) outRect.set(end, 0, start, 0) else outRect.set(start, 0, end, 0)
                val index = (libraryAdapter.currentList[position] as LibraryItem.Book).index
                if (index >= columns) outRect.top = rowGap
            }
        }
    }

    private companion object {
        const val TYPE_HEADER = 0
        const val TYPE_INVITE = 1
        const val TYPE_EMPTY = 2
        const val TYPE_CELL = 3
        const val TYPE_ROW = 4
    }
}
