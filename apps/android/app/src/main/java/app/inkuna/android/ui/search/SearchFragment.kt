package app.inkuna.android.ui.search

import android.graphics.Typeface
import android.os.Bundle
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.TextUtils
import android.text.style.ForegroundColorSpan
import android.text.style.StyleSpan
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import androidx.fragment.app.viewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import app.inkuna.android.R
import app.inkuna.android.ui.nav.Destination
import app.inkuna.android.ui.nav.InkFragment
import app.inkuna.android.ui.reader.clampedLeadingContext
import app.inkuna.android.ui.theme.InkText
import app.inkuna.android.ui.theme.InkThemeController
import app.inkuna.android.ui.view.MATCH
import app.inkuna.android.ui.view.WRAP
import app.inkuna.android.ui.view.dp
import app.inkuna.android.ui.widget.BookListRowView
import app.inkuna.android.ui.widget.InkSearchField
import app.inkuna.android.ui.widget.ScrollScreen
import app.inkuna.android.ui.widget.ShelfRow
import app.inkuna.android.ui.widget.displayTitle
import app.inkuna.android.ui.widget.emptyState
import app.inkuna.android.ui.widget.eyebrowText
import app.inkuna.android.ui.widget.inkText
import app.inkuna.android.ui.widget.selectableBackground
import kotlinx.coroutines.launch

/**
 * The Search tab: library search through the core (case-folded, CJK-safe
 * matching over titles and authors) with a shelf of the freshest imports
 * while the query is empty.
 */
class SearchFragment : InkFragment() {

    private val model: SearchViewModel by viewModels()

    private lateinit var field: InkSearchField
    private lateinit var empty: TextView
    private lateinit var discoverTitle: TextView
    private lateinit var discover: ShelfRow
    private lateinit var results: LinearLayout
    private lateinit var fullTextTitle: TextView
    private lateinit var fullText: LinearLayout

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        val context = requireContext()
        val screen = ScrollScreen(context)
        val content = screen.content
        content.addView(context.displayTitle(getString(R.string.search_title)))
        field = InkSearchField(context).apply {
            placeholder = getString(R.string.search_placeholder)
            onQuery = model::setQuery
        }
        content.addView(field, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(20) })
        empty = context.emptyState()
        content.addView(empty, LinearLayout.LayoutParams(MATCH, WRAP))
        discoverTitle = context.eyebrowText(getString(R.string.search_recently_added))
        content.addView(discoverTitle, LinearLayout.LayoutParams(WRAP, WRAP).apply {
            topMargin = dp(24)
            bottomMargin = dp(16)
        })
        discover = ShelfRow(context).apply { onOpenBook = ::open }
        content.addView(discover, LinearLayout.LayoutParams(MATCH, WRAP))
        results = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        content.addView(results, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(12) })
        // Books whose text matches, under the ones whose covers do.
        fullTextTitle = context.eyebrowText(getString(R.string.search_in_books))
        content.addView(fullTextTitle, LinearLayout.LayoutParams(WRAP, WRAP).apply {
            topMargin = dp(24)
            bottomMargin = dp(8)
        })
        fullText = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        content.addView(fullText, LinearLayout.LayoutParams(MATCH, WRAP))
        return screen
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                model.state.collect(::render)
            }
        }
    }

    // Progress moves while the reader is open, and imports land from other
    // tabs; result rows are stale by the time the reader is popped.
    override fun onResume() {
        super.onResume()
        model.reload()
    }

    private fun open(id: String) = navigator.push(Destination.Detail(id))

    private fun render(state: SearchViewModel.UiState) {
        field.setQuery(state.query)
        val blank = state.query.isBlank()
        val noMatches = state.searched && state.results.isEmpty() && state.fullText.isEmpty()
        empty.text = when {
            state.failed -> getString(R.string.library_unopenable)
            !blank && noMatches -> getString(R.string.library_empty_query)
            else -> null
        }
        empty.visibility = if (empty.text.isNullOrEmpty()) View.GONE else View.VISIBLE

        // An empty library has nothing to discover; the quiet screen leaves
        // the search field standing alone.
        val showDiscover = !state.failed && blank && state.discover.isNotEmpty()
        discoverTitle.visibility = if (showDiscover) View.VISIBLE else View.GONE
        discover.visibility = if (showDiscover) View.VISIBLE else View.GONE
        if (showDiscover) discover.bind(state.discover)

        val showResults = !state.failed && !blank && state.searched
        val rows = if (showResults) state.results else emptyList()
        reuse(results, rows.size, { BookListRowView(requireContext()) }) { row: BookListRowView, i ->
            val book = rows[i]
            // The core owns every book's file, so a listed book is always on
            // disk: no cloud-only state to badge.
            row.bind(book, downloaded = true)
            row.setOnClickListener { open(book.id) }
        }
        val hits = if (showResults) state.fullText else emptyList()
        fullTextTitle.visibility = if (hits.isNotEmpty()) View.VISIBLE else View.GONE
        reuse(fullText, hits.size, { FullTextResult() }) { result: FullTextResult, i ->
            result.bind(hits[i])
        }
    }

    /** Grows or shrinks [parent] to [count] children of one kind and binds
     *  each, so typing a query rebinds rows instead of rebuilding them. */
    private inline fun <reified T : View> reuse(
        parent: LinearLayout,
        count: Int,
        create: () -> T,
        bind: (T, Int) -> Unit,
    ) {
        while (parent.childCount > count) parent.removeViewAt(parent.childCount - 1)
        while (parent.childCount < count) parent.addView(create(), LinearLayout.LayoutParams(MATCH, WRAP))
        for (i in 0 until count) bind(parent.getChildAt(i) as T, i)
    }

    /**
     * One book whose text matches: the shelf's row with the core's excerpt
     * under it and the matched run lit in the accent. The excerpt opens the
     * book exactly as the row does: one target, two halves.
     */
    private inner class FullTextResult : LinearLayout(requireContext()) {
        private val row = BookListRowView(context)
        private val excerpt = context.inkText(InkText.reading) { it.textSecondary }.apply {
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
            background = context.selectableBackground()
            setPadding(0, 0, 0, dp(12))
        }

        init {
            orientation = VERTICAL
            addView(row, LayoutParams(MATCH, WRAP))
            addView(excerpt, LayoutParams(MATCH, WRAP))
        }

        fun bind(hit: SearchViewModel.FullTextRow) {
            row.bind(hit.book, downloaded = true)
            val open = View.OnClickListener { open(hit.book.id) }
            row.setOnClickListener(open)
            excerpt.setOnClickListener(open)
            // Head-clamped so the two-line tail truncation can never push the
            // match itself out of the excerpt.
            val text = SpannableStringBuilder(clampedLeadingContext(hit.excerptPre))
            val start = text.length
            text.append(hit.excerptMatch)
            text.setSpan(
                ForegroundColorSpan(InkThemeController.palette.accentText),
                start,
                text.length,
                Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
            )
            text.setSpan(StyleSpan(Typeface.BOLD), start, text.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            text.append(hit.excerptPost)
            excerpt.text = text
        }
    }
}
