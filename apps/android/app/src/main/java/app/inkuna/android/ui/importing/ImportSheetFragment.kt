package app.inkuna.android.ui.importing

import android.animation.ValueAnimator
import android.content.Context
import android.content.DialogInterface
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.os.Bundle
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.animation.PathInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.annotation.DrawableRes
import androidx.core.os.bundleOf
import androidx.core.widget.NestedScrollView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import app.inkuna.android.R
import app.inkuna.android.importing.ImportEngine
import app.inkuna.android.importing.ImportFailure
import app.inkuna.android.importing.ImportFailureKind
import app.inkuna.android.importing.ImportPhase
import app.inkuna.android.importing.ImportReport
import app.inkuna.android.importing.ImportState
import app.inkuna.android.importing.ImportedBook
import app.inkuna.android.ui.theme.InkEasing
import app.inkuna.android.ui.theme.InkMotion
import app.inkuna.android.ui.theme.InkPalette
import app.inkuna.android.ui.theme.InkText
import app.inkuna.android.ui.theme.bindPalette
import app.inkuna.android.ui.view.MATCH
import app.inkuna.android.ui.view.WRAP
import app.inkuna.android.ui.view.dp
import app.inkuna.android.ui.widget.InkButton
import app.inkuna.android.ui.widget.InkButtonVariant
import app.inkuna.android.ui.widget.InkSheetFragment
import app.inkuna.android.ui.widget.eyebrowText
import app.inkuna.android.ui.widget.inkText
import kotlinx.coroutines.launch

/**
 * The one surface the import flow speaks through: a sheet that shows
 * progress while a run is live and turns into its report when it ends.
 *
 * It is modal on purpose. An import mutates the shelf the reader is looking
 * at, and the run is short; a sheet that cannot be swiped away mid-copy is
 * both simpler to reason about and impossible to lose behind a scroll.
 *
 * The sheet reads [ImportEngine.state] itself, so a recreated sheet picks
 * the run up where it is. Leaving a report posts [RESULT_DISMISSED] to the
 * parent fragment manager, carrying whether the run changed the library.
 */
class ImportSheetFragment : InkSheetFragment() {

    private lateinit var pane: FrameLayout
    private var progressPane: ProgressPane? = null
    private var shownReport: ImportReport? = null

    override fun sheetFill(palette: InkPalette): Int = palette.bgSurface

    override fun createContent(context: Context, savedInstanceState: Bundle?): View {
        pane = FrameLayout(context).apply {
            setPadding(dp(20), 0, dp(20), dp(24))
            // Progress and the report announce themselves as they change.
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        }
        return pane
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                ImportEngine.state.collect(::render)
            }
        }
    }

    private fun render(state: ImportState) {
        // Not dismissible mid-import; BottomSheetDialog also stops the drag
        // from hiding the sheet while this is off.
        isCancelable = state !is ImportState.Running
        when (state) {
            is ImportState.Running -> {
                val progress = progressPane ?: ProgressPane(requireContext()).also {
                    progressPane = it
                    swapTo(it)
                }
                progress.bind(state)
            }
            is ImportState.Finished -> if (state.report !== shownReport) {
                shownReport = state.report
                progressPane = null
                swapTo(reportPane(requireContext(), state.report))
            }
            // Another surface (the inbound-import window) dismissed the run.
            ImportState.Idle -> dismissAllowingStateLoss()
        }
    }

    /** Only the phase flip is a transition; progress ticks update the same
     *  pane in place. */
    private fun swapTo(next: View) {
        val outgoing = (0 until pane.childCount).map { pane.getChildAt(it) }
        pane.addView(next, FrameLayout.LayoutParams(MATCH, WRAP))
        if (outgoing.isEmpty()) return
        next.alpha = 0f
        next.animate().alpha(1f).setDuration(InkMotion.durMed.toLong()).setInterpolator(InkEasing.quiet)
        outgoing.forEach { old ->
            old.animate().alpha(0f).setDuration(InkMotion.durFast.toLong()).setInterpolator(InkEasing.quiet)
                .withEndAction { pane.removeView(old) }
        }
    }

    override fun onDismiss(dialog: DialogInterface) {
        super.onDismiss(dialog)
        val report = shownReport ?: return
        // A recreation tears the sheet down too; the report outlives it and
        // the recreated sheet shows it again.
        if (isStateSaved || activity?.isChangingConfigurations == true) return
        // The result before freeing the engine: a delivery waiting for Idle
        // starts synchronously inside dismiss(), and the listener must still
        // see which run this report belonged to.
        parentFragmentManager.setFragmentResult(
            RESULT_DISMISSED,
            bundleOf(KEY_CHANGED_LIBRARY to report.changedLibrary),
        )
        if (ImportEngine.state.value is ImportState.Finished) ImportEngine.dismiss()
    }

    private inner class ProgressPane(context: Context) : LinearLayout(context) {
        private val name = context.inkText(InkText.heading) { it.textDisplay }.apply {
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
        }
        private val track = ImportProgressTrack(context)
        private val phase = context.inkText(InkText.caption) { it.textTertiary }
        private val count = context.inkText(InkText.caption) { it.textTertiary }

        init {
            orientation = VERTICAL
            addView(context.eyebrowText(getString(R.string.import_progress_eyebrow)))
            addView(name, LayoutParams(MATCH, WRAP).apply { topMargin = dp(12) })
            addView(track, LayoutParams(MATCH, dp(3)).apply { topMargin = dp(16) })
            addView(LinearLayout(context).apply {
                orientation = HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                addView(phase, LayoutParams(0, WRAP, 1f))
                addView(count)
            }, LayoutParams(MATCH, WRAP).apply { topMargin = dp(12) })
            addView(InkButton(context, InkButtonVariant.Ghost).apply {
                text = getString(R.string.import_cancel)
                setOnClickListener { ImportEngine.cancel() }
            }, LayoutParams(WRAP, WRAP).apply { topMargin = dp(20) - dp(4) })
        }

        fun bind(state: ImportState.Running) {
            name.text = state.currentName
            name.contentDescription = getString(R.string.a11y_import_progress, state.completed + 1, state.total)
            phase.text = getString(
                when (state.phase) {
                    ImportPhase.Copying -> R.string.import_phase_copying
                    ImportPhase.Reading -> R.string.import_phase_reading
                }
            )
            count.visibility = if (state.total > 1) VISIBLE else GONE
            count.text = getString(R.string.import_progress_count, state.completed + 1, state.total)
            track.setFraction(state.fraction)
        }
    }

    private fun reportPane(context: Context, report: ImportReport): View {
        // A restored book is on the shelf like any other, so it counts toward
        // the headline; what makes it different is said in its own section.
        val entered = report.enteredLibrary
        val title = when {
            report.cancelled && entered == 0 -> getString(R.string.import_result_cancelled)
            entered > 0 -> resources.getQuantityString(R.plurals.import_result_added, entered, entered)
            report.duplicates.isNotEmpty() && report.failures.isEmpty() -> getString(R.string.import_result_already)
            else -> getString(R.string.import_result_nothing)
        }
        val column = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            addView(context.inkText(InkText.title, title) { it.textDisplay })
        }
        fun section(label: Int, rows: List<View>) {
            if (rows.isEmpty()) return
            column.addView(
                context.eyebrowText(getString(label)),
                LinearLayout.LayoutParams(WRAP, WRAP).apply { topMargin = dp(16) },
            )
            rows.forEachIndexed { index, row ->
                column.addView(row, LinearLayout.LayoutParams(MATCH, WRAP).apply {
                    topMargin = if (index == 0) dp(16) - dp(8) else 0
                })
            }
        }
        section(R.string.import_section_added, report.added.map { book ->
            reportRow(context, R.drawable.ic_check, { it.positive }, book.title, authorsOf(book))
        })
        // The other half of what the removal sheet promised. Named as its own
        // section, because a reader who was told their progress would survive
        // is owed the moment it does. The caption says what came back rather
        // than the authors: whether they land on their page is the news.
        section(R.string.import_section_restored, report.restored.map { restored ->
            // Said plainly. Promising someone their place and opening the
            // book somewhere else is worse than saying so up front.
            val detail = if (restored.coordinatesRestored) {
                R.string.import_status_restored
            } else {
                R.string.import_status_restored_partial
            }
            reportRow(context, R.drawable.ic_bookmark, { it.accentText }, restored.book.title, getString(detail))
        })
        // Duplicates are named, never swallowed: the reader picked that file
        // on purpose and is owed an answer about it.
        section(R.string.import_section_duplicates, report.duplicates.map { book ->
            reportRow(context, R.drawable.ic_content_copy, { it.textTertiary }, book.title, authorsOf(book))
        })
        section(R.string.import_section_failures, report.failures.map { failure ->
            reportRow(context, R.drawable.ic_error_outline, { it.danger }, failure.name, reasonOf(failure))
        })
        column.addView(InkButton(context).apply {
            text = getString(R.string.import_done)
            setOnClickListener { close() }
        }, LinearLayout.LayoutParams(WRAP, WRAP).apply { topMargin = dp(36) - dp(8) })
        // Long reports scroll inside the sheet rather than pushing the Done
        // button past the bottom edge.
        return NestedScrollView(context).apply { addView(column) }
    }

    private fun authorsOf(book: ImportedBook): String =
        book.authors.filter { it.isNotBlank() }.takeIf { it.isNotEmpty() }?.joinToString(", ")
            ?: getString(R.string.import_unknown_author)

    private fun reasonOf(failure: ImportFailure): String = when (failure.kind) {
        ImportFailureKind.UnsupportedFormat -> getString(R.string.import_fail_unsupported, failure.format.orEmpty())
        ImportFailureKind.UnknownFormat -> getString(R.string.import_fail_unknown_format)
        ImportFailureKind.BrokenBook -> getString(R.string.import_fail_broken)
        ImportFailureKind.DamagedArchive -> getString(R.string.import_fail_archive)
        ImportFailureKind.TooLarge -> getString(R.string.import_fail_too_large)
        ImportFailureKind.Unreadable -> getString(R.string.import_fail_unreadable)
        ImportFailureKind.LibraryError -> getString(R.string.import_fail_library)
    }

    private fun reportRow(
        context: Context,
        @DrawableRes icon: Int,
        tint: (InkPalette) -> Int,
        title: String,
        caption: String,
    ) = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        setPadding(0, dp(8), 0, dp(8))
        addView(ImageView(context).apply {
            setImageResource(icon)
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            bindPalette { imageTintList = ColorStateList.valueOf(tint(it)) }
        }, LinearLayout.LayoutParams(dp(18), dp(18)).apply { topMargin = dp(2) })
        addView(LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            // Titles wrap rather than truncate: a CJK title carries its
            // meaning in every character, and clipping one is a
            // mistranslation.
            addView(context.inkText(InkText.ui, title) { it.textBody })
            addView(context.inkText(InkText.caption, caption) { it.textTertiary })
        }, LinearLayout.LayoutParams(0, WRAP, 1f).apply { marginStart = dp(12) })
    }

    companion object {
        const val TAG = "import"
        const val RESULT_DISMISSED = "import.dismissed"
        const val KEY_CHANGED_LIBRARY = "changedLibrary"
    }
}

/**
 * A 3dp track that settles toward a fraction, or sweeps a band across
 * itself when the core is working and reports nothing. The sweep is the
 * honest signal: it says "still going", not "this far along".
 */
private class ImportProgressTrack(context: Context) : View(context) {
    private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rect = RectF()
    private var shown = 0f
    private var indeterminate = false
    private var sweep = 0f
    private var settle: ValueAnimator? = null
    private val sweeper = ValueAnimator.ofFloat(0f, 1f).apply {
        duration = 1_400
        repeatCount = ValueAnimator.INFINITE
        interpolator = PathInterpolator(0.5f, 0f, 0.5f, 1f)
        addUpdateListener {
            sweep = it.animatedValue as Float
            invalidate()
        }
    }

    init {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        bindPalette {
            trackPaint.color = it.bgRecessed
            fillPaint.color = it.accent
            invalidate()
        }
    }

    fun setFraction(fraction: Float?) {
        indeterminate = fraction == null
        if (fraction == null) {
            settle?.cancel()
            if (isAttachedToWindow && !sweeper.isStarted) sweeper.start()
            return
        }
        sweeper.cancel()
        settle?.cancel()
        settle = ValueAnimator.ofFloat(shown, fraction).apply {
            duration = InkMotion.durMed.toLong()
            interpolator = InkEasing.page
            addUpdateListener {
                shown = it.animatedValue as Float
                invalidate()
            }
            start()
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (indeterminate) sweeper.start()
    }

    override fun onDetachedFromWindow() {
        sweeper.cancel()
        settle?.cancel()
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        val h = height.toFloat()
        val r = h / 2
        rect.set(0f, 0f, width.toFloat(), h)
        canvas.drawRoundRect(rect, r, r, trackPaint)
        canvas.save()
        canvas.clipRect(rect)
        if (indeterminate) {
            val band = width * 0.34f
            val start = -band + sweep * (width + band)
            rect.set(start, 0f, start + band, h)
        } else {
            val end = width * shown
            rect.set(if (layoutDirection == LAYOUT_DIRECTION_RTL) width - end else 0f, 0f, 0f, h)
            rect.right = rect.left + end
        }
        canvas.drawRoundRect(rect, r, r, fillPaint)
        canvas.restore()
    }
}

