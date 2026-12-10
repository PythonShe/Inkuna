package app.inkuna.android.ui.reader

import android.annotation.SuppressLint
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.text.Editable
import android.text.InputType
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.TextUtils
import android.text.TextWatcher
import android.text.style.ForegroundColorSpan
import android.text.style.StyleSpan
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import app.inkuna.android.R
import app.inkuna.android.ui.theme.InkPalette
import app.inkuna.android.ui.theme.InkText
import app.inkuna.android.ui.theme.InkTextStyle
import app.inkuna.android.ui.theme.InkThemeController
import app.inkuna.android.ui.theme.bindPalette
import app.inkuna.android.ui.theme.textStyle
import app.inkuna.android.ui.theme.withAlpha
import app.inkuna.android.ui.view.MATCH
import app.inkuna.android.ui.view.WRAP
import app.inkuna.android.ui.view.dp
import app.inkuna.android.ui.view.dpF
import app.inkuna.android.ui.view.inkShadow
import app.inkuna.android.ui.view.roundedFill
import app.inkuna.android.ui.view.roundedOutline
import app.inkuna.android.ui.widget.SheetCloseButton
import app.inkuna.android.ui.widget.selectableBackground
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * A single Han, Kana or Hangul character is a whole word (月 and 书 are
 * real queries), so the two-character floor is a Latin rule and must not
 * apply to CJK text.
 */
private fun isCjk(text: String): Boolean = text.any { char ->
    when (Character.UnicodeScript.of(char.code)) {
        Character.UnicodeScript.HAN,
        Character.UnicodeScript.HIRAGANA,
        Character.UnicodeScript.KATAKANA,
        Character.UnicodeScript.HANGUL -> true
        else -> false
    }
}

/** Queries shorter than this match too much to be useful; Latin only. */
internal fun isSearchable(query: String): Boolean {
    val trimmed = query.trim()
    return trimmed.length > 1 || (trimmed.isNotEmpty() && isCjk(trimmed))
}

/**
 * The core's leading context can run long enough that a two-line
 * tail-truncating text pushes the match itself off screen. Keep only the
 * tail of the pre-text: enough to read into the match, never enough to
 * hide it. Shared with the Search tab's excerpts.
 */
internal fun clampedLeadingContext(pre: String): String {
    val budget = 16
    return if (pre.length > budget) "…" + pre.takeLast(budget) else pre
}

/**
 * A beat of quiet before the core is asked: a fast typist's keystrokes
 * cancel their predecessors rather than queueing a query each.
 */
private const val SEARCH_DEBOUNCE_MS = 250L

private val snippetStyle = InkTextStyle(serif = true, weight = 400, sizeSp = 15f, lineHeightSp = 22f)

/**
 * In-book search over the core's case-folded, CJK-aware index. Every hit
 * carries a real place in the book, so tapping one moves the navigator
 * there and leaves the panel behind.
 *
 * The view covers the reader: a tap outside the glass panel closes the
 * search, a tap on the panel's quiet areas only puts the keyboard away.
 */
@SuppressLint("ViewConstructor")
internal class ReaderSearchPanel(
    context: Context,
    private val scope: CoroutineScope,
    private val search: suspend (String) -> ReaderViewModel.SearchOutcome,
    private val onSelect: (ReaderViewModel.SearchHit) -> Unit,
    private val onClose: () -> Unit,
) : FrameLayout(context) {

    private val input = EditText(context).apply {
        textStyle(InkText.ui.copy(weight = 400))
        background = null
        isSingleLine = true
        imeOptions = EditorInfo.IME_ACTION_SEARCH
        inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        hint = context.getString(R.string.reader_search_placeholder)
        setPadding(0, dp(8), 0, dp(8))
        setOnEditorActionListener { _, action, _ ->
            if (action == EditorInfo.IME_ACTION_SEARCH) dismissKeyboard()
            action == EditorInfo.IME_ACTION_SEARCH
        }
    }
    private val hairline = View(context)
    private val empty = TextView(context).apply {
        textStyle(snippetStyle)
        gravity = Gravity.CENTER_HORIZONTAL
        setPadding(0, dp(18), 0, dp(8))
        accessibilityLiveRegion = ACCESSIBILITY_LIVE_REGION_POLITE
    }
    private val adapter = ResultsAdapter()
    private val results = RecyclerView(context).apply {
        layoutManager = LinearLayoutManager(context)
        adapter = this@ReaderSearchPanel.adapter
        itemAnimator = null
        overScrollMode = OVER_SCROLL_NEVER
        accessibilityLiveRegion = ACCESSIBILITY_LIVE_REGION_POLITE
        // Dragging through the results puts the keyboard away, matching the
        // interactive dismissal the iOS panel's result list has.
        addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrollStateChanged(recyclerView: RecyclerView, newState: Int) {
                if (newState == RecyclerView.SCROLL_STATE_DRAGGING) dismissKeyboard()
            }
        })
    }
    private val panelFill = roundedFill(0, dpF(16f))
    private val panel = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        background = panelFill
        roundedOutline(dpF(16f), clip = true)
        setPadding(dp(16), dp(14), dp(16), dp(14))
        isClickable = true
        // Taps on the panel's quiet areas stop here (without this they reach
        // the backdrop and dismiss the search mid-typing) and only put the
        // keyboard away.
        setOnClickListener { dismissKeyboard() }
    }

    private var query = ""
    private var pending: Job? = null

    init {
        isClickable = true
        setOnClickListener { onClose() }
        val searchIcon = ImageView(context).apply {
            setImageResource(R.drawable.ic_search)
            importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        panel.addView(LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(searchIcon, LinearLayout.LayoutParams(dp(20), dp(20)))
            addView(input, LinearLayout.LayoutParams(0, WRAP, 1f).apply { marginStart = dp(10) })
            addView(SheetCloseButton(context).apply { setOnClickListener { onClose() } },
                LinearLayout.LayoutParams(WRAP, WRAP).apply { marginStart = dp(10) })
        }, LinearLayout.LayoutParams(MATCH, WRAP))
        panel.addView(hairline, LinearLayout.LayoutParams(MATCH, 1).apply { topMargin = dp(10) })
        panel.addView(empty, LinearLayout.LayoutParams(MATCH, WRAP))
        // Grows with results toward the keyboard or screen edge, then
        // scrolls, matching iOS.
        panel.addView(results, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(4) })
        addView(panel, LayoutParams(MATCH, WRAP))

        input.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) = onQuery(s?.toString().orEmpty())
        })
        bindPalette { ink ->
            panelFill.setColor(withAlpha(ink.bgRaised, 0.97f))
            panel.inkShadow(6f, ink)
            searchIcon.imageTintList = ColorStateList.valueOf(ink.textTertiary)
            input.setTextColor(ink.textDisplay)
            input.setHintTextColor(ink.textTertiary)
            input.textCursorDrawable?.setTint(ink.accentText)
            input.highlightColor = ink.accentSoft
            hairline.setBackgroundColor(ink.borderHairline)
            empty.setTextColor(ink.textTertiary)
            adapter.notifyItemRangeChanged(0, adapter.itemCount)
        }
        ViewCompat.setOnApplyWindowInsetsListener(this) { _, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            val ime = insets.getInsets(WindowInsetsCompat.Type.ime())
            // The bottom margin keeps the grown panel off the screen edge
            // when no keyboard is up; the keyboard takes over when it is.
            setPadding(
                dp(14) + bars.left,
                bars.top + dp(8),
                dp(14) + bars.right,
                dp(14) + maxOf(bars.bottom, ime.bottom),
            )
            insets
        }
        showOutcome(ReaderViewModel.SearchOutcome())
    }

    /** Restores a saved query and puts the caret in the field. */
    fun open(saved: String) {
        input.setText(saved)
        input.setSelection(saved.length)
        input.requestFocus()
        post {
            context.getSystemService(InputMethodManager::class.java)?.showSoftInput(input, 0)
        }
    }

    val currentQuery: String get() = query

    fun dismissKeyboard() {
        input.clearFocus()
        context.getSystemService(InputMethodManager::class.java)?.hideSoftInputFromWindow(windowToken, 0)
    }

    override fun onDetachedFromWindow() {
        pending?.cancel()
        super.onDetachedFromWindow()
    }

    /** One job per query: a new keystroke cancels the previous one where it
     *  stands, inside the debounce or mid-flight in the core. */
    private fun onQuery(text: String) {
        query = text
        pending?.cancel()
        showOutcome(ReaderViewModel.SearchOutcome())
        val trimmed = text.trim()
        if (!isSearchable(trimmed)) return
        pending = scope.launch {
            delay(SEARCH_DEBOUNCE_MS)
            showOutcome(search(trimmed))
        }
    }

    private fun showOutcome(outcome: ReaderViewModel.SearchOutcome) {
        val searchable = isSearchable(query)
        hairline.visibility = if (searchable) VISIBLE else GONE
        // The core's total, not the capped list: a reader told "200
        // results" when there are 900 has been misinformed, and when the
        // list is capped, say so ("200 of 900").
        val countLabel = when {
            outcome.unavailable -> context.getString(R.string.reader_search_unavailable)
            outcome.hits.isEmpty() -> context.getString(R.string.a11y_no_results)
            outcome.total > outcome.hits.size ->
                context.getString(R.string.a11y_result_count_capped, outcome.hits.size, outcome.total)
            else -> resources.getQuantityString(R.plurals.a11y_result_count, outcome.total, outcome.total)
        }
        val showEmpty = searchable && outcome.hits.isEmpty()
        empty.visibility = if (showEmpty) VISIBLE else GONE
        empty.text = context.getString(
            if (outcome.unavailable) R.string.reader_search_unavailable else R.string.reader_search_empty
        )
        empty.contentDescription = countLabel
        results.visibility = if (searchable && outcome.hits.isNotEmpty()) VISIBLE else GONE
        results.contentDescription = countLabel
        adapter.submit(outcome.hits)
    }

    private class Holder(val row: ResultRow) : RecyclerView.ViewHolder(row)

    private inner class ResultsAdapter : RecyclerView.Adapter<Holder>() {
        private var hits: List<ReaderViewModel.SearchHit> = emptyList()

        @SuppressLint("NotifyDataSetChanged")
        fun submit(next: List<ReaderViewModel.SearchHit>) {
            if (next === hits) return
            hits = next
            // A new query replaces every row; there is no identity to diff.
            notifyDataSetChanged()
        }

        override fun getItemCount() = hits.size

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) = Holder(ResultRow(parent.context)).apply {
            row.layoutParams = RecyclerView.LayoutParams(MATCH, WRAP)
        }

        override fun onBindViewHolder(holder: Holder, position: Int) {
            val hit = hits[position]
            holder.row.bind(hit, InkThemeController.palette)
            holder.row.setOnClickListener(if (hit.charOffset != null) View.OnClickListener { onSelect(hit) } else null)
            holder.row.isClickable = hit.charOffset != null
        }
    }

    /**
     * One hit: the snippet with the match lit in the accent, and the honest
     * synthetic page it sits on, omitted rather than guessed when unknown.
     */
    private class ResultRow(context: Context) : LinearLayout(context) {
        private val snippet = TextView(context).apply {
            textStyle(snippetStyle)
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
        }
        private val page = TextView(context).apply { textStyle(InkText.caption) }

        init {
            orientation = VERTICAL
            setPadding(dp(4), dp(11), dp(4), dp(11))
            background = context.selectableBackground()
            addView(snippet)
            addView(page, LayoutParams(WRAP, WRAP).apply { topMargin = dp(3) })
        }

        fun bind(hit: ReaderViewModel.SearchHit, ink: InkPalette) {
            val navigable = hit.charOffset != null
            // `snippetPre` / `snippetPost` already carry their own ellipses.
            val text = SpannableStringBuilder(clampedLeadingContext(hit.snippetPre))
            val start = text.length
            text.append(hit.snippetMatch)
            text.setSpan(ForegroundColorSpan(ink.accentText), start, text.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            text.setSpan(StyleSpan(Typeface.BOLD), start, text.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            text.append(hit.snippetPost)
            snippet.text = text
            snippet.setTextColor(if (navigable) ink.textDisplay else ink.textTertiary)
            page.setTextColor(ink.textTertiary)
            alpha = if (navigable) 1f else 0.55f
            val position = hit.position
            page.visibility = if (position != null) VISIBLE else GONE
            if (position != null) page.text = context.getString(R.string.reader_chapter_page, position)
        }
    }
}
