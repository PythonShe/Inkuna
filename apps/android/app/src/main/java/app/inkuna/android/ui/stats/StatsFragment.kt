package app.inkuna.android.ui.stats

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.os.Bundle
import android.text.TextPaint
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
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
import app.inkuna.android.ui.nav.InkFragment
import app.inkuna.android.ui.theme.InkPalette
import app.inkuna.android.ui.theme.InkText
import app.inkuna.android.ui.theme.InkTextStyle
import app.inkuna.android.ui.theme.InkThemeController
import app.inkuna.android.ui.theme.bindPalette
import app.inkuna.android.ui.theme.textStyle
import app.inkuna.android.ui.view.MATCH
import app.inkuna.android.ui.view.WRAP
import app.inkuna.android.ui.view.dp
import app.inkuna.android.ui.view.dpF
import app.inkuna.android.ui.view.inkShadow
import app.inkuna.android.ui.view.roundedFill
import app.inkuna.android.ui.view.roundedOutline
import app.inkuna.android.ui.widget.InkProgressBar
import app.inkuna.android.ui.widget.ScrollScreen
import app.inkuna.android.ui.widget.displayTitle
import app.inkuna.android.ui.widget.emptyState
import app.inkuna.android.ui.widget.inkText
import app.inkuna.android.ui.widget.sectionTitle
import java.text.NumberFormat
import java.time.LocalDate
import java.time.format.TextStyle
import java.time.temporal.WeekFields
import java.util.Locale
import kotlinx.coroutines.launch

/**
 * The Stats tab: reading facts, the month's reading calendar, and the
 * in-progress list, every number from the core's recorded reading
 * sessions. Until the first answer lands the screen shows its title alone,
 * never zeros pretending to be data.
 */
class StatsFragment : InkFragment() {

    private val model: StatsViewModel by viewModels()
    private lateinit var body: LinearLayout

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        val context = requireContext()
        val screen = ScrollScreen(context)
        screen.content.addView(context.displayTitle(getString(R.string.stats_title)))
        body = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        screen.content.addView(body, LinearLayout.LayoutParams(MATCH, WRAP))
        return screen
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                model.state.collect(::render)
            }
        }
    }

    // A reading session may have ended since the numbers were fetched.
    override fun onResume() {
        super.onResume()
        model.reload()
    }

    private fun render(state: StatsViewModel.UiState) {
        body.removeAllViews()
        val overview = state.overview ?: return
        val context = requireContext()
        val locale = resources.configuration.locales[0]
        // LinearLayout levels the three tiles once a caption wraps (most
        // translations, any raised font scale): match_parent children of a
        // wrap_content row are re-measured to the tallest.
        val facts = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            isBaselineAligned = false
            listOf(
                overview.pagesThisWeek.toString() to R.string.stats_pages_this_week,
                hoursText(overview.minutesThisMonth, locale) to R.string.stats_hours_this_month,
                overview.booksFinishedThisYear.toString() to R.string.stats_books_this_year,
            ).forEachIndexed { index, (value, caption) ->
                addView(
                    FactCard(context, value, getString(caption)),
                    LinearLayout.LayoutParams(0, MATCH, 1f).apply { if (index > 0) marginStart = dp(12) },
                )
            }
        }
        body.addView(facts, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(24) })

        // Month and weekday names come from java.time in the reader's locale;
        // spelling them out in English would leave the screen untranslated.
        val today = LocalDate.now()
        val monthName = today.month.getDisplayName(TextStyle.FULL_STANDALONE, locale)
        body.addView(context.sectionTitle(monthName), LinearLayout.LayoutParams(WRAP, WRAP).apply { topMargin = dp(34) })
        body.addView(
            CalendarCard(context, monthName, locale, today, overview.readDays),
            LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(14) },
        )

        body.addView(
            context.sectionTitle(getString(R.string.stats_in_progress)),
            LinearLayout.LayoutParams(WRAP, WRAP).apply { topMargin = dp(34) },
        )
        if (state.inProgress.isEmpty()) {
            body.addView(
                context.emptyState(getString(R.string.stats_in_progress_empty)),
                LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(6) },
            )
        }
        state.inProgress.forEachIndexed { index, book ->
            val progress = book.progress ?: 0
            val row = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, dp(13), 0, dp(13))
                addView(
                    context.inkText(progressTitle, book.title) { it.textDisplay }.apply {
                        maxLines = 1
                        ellipsize = TextUtils.TruncateAt.END
                    },
                    LinearLayout.LayoutParams(0, WRAP, 1f),
                )
                addView(
                    InkProgressBar(context).apply { setProgress(progress, animate = false) },
                    LinearLayout.LayoutParams(dp(92), WRAP).apply { marginStart = dp(14) },
                )
                addView(
                    context.inkText(InkText.caption, getString(R.string.reader_percent, progress)) { it.textTertiary }.apply {
                        gravity = Gravity.END
                        minWidth = dp(34)
                        maxLines = 1
                    },
                    LinearLayout.LayoutParams(WRAP, WRAP).apply { marginStart = dp(14) },
                )
            }
            body.addView(row, LinearLayout.LayoutParams(MATCH, WRAP).apply { if (index == 0) topMargin = dp(6) })
            body.addView(Hairline(context), LinearLayout.LayoutParams(MATCH, 1))
        }
    }

    /**
     * Whole and half hours, the design's "6½" voice: 30+ leftover minutes
     * round to the half, never to a decimal. Digits come from the locale.
     */
    private fun hoursText(minutes: Int, locale: Locale): String {
        val numbers = NumberFormat.getInstance(locale)
        val hours = minutes / 60
        val half = minutes % 60 >= 30
        return when {
            hours == 0 && half -> getString(R.string.stats_hours_half_only)
            half -> getString(R.string.stats_hours_half, numbers.format(hours))
            else -> numbers.format(hours)
        }
    }

    private companion object {
        val progressTitle = InkTextStyle(serif = true, weight = 500, sizeSp = 15f, lineHeightSp = 20f)
    }
}

/** One fact, one stop: "214" and "pages this week" are meaningless as
 *  separate announcements. */
private class FactCard(context: Context, value: String, caption: String) : LinearLayout(context) {
    private val fill = roundedFill(0, dpF(12f))

    init {
        orientation = VERTICAL
        background = fill
        roundedOutline(dpF(12f))
        setPadding(dp(14), dp(16), dp(14), dp(16))
        addView(context.inkText(InkText.displaySmall, value) { it.textDisplay })
        addView(
            context.inkText(InkText.caption, caption) { it.textSecondary }.apply { maxLines = 2 },
            LayoutParams(WRAP, WRAP).apply { topMargin = dp(6) },
        )
        contentDescription = context.getString(R.string.a11y_fact, value, caption)
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_YES
        for (i in 0 until childCount) getChildAt(i).importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        bindPalette {
            fill.setColor(it.bgSurface)
            inkShadow(2f, it)
        }
    }
}

/**
 * The month on the locale's own week: the grid starts on its first day of
 * the week with its narrow weekday initials, and leading blanks put the 1st
 * in its true column.
 */
private class CalendarCard(
    context: Context,
    monthName: String,
    locale: Locale,
    today: LocalDate,
    readDays: Set<Int>,
) : LinearLayout(context) {
    private val fill = roundedFill(0, dpF(16f))

    init {
        orientation = VERTICAL
        background = fill
        roundedOutline(dpF(16f))
        setPadding(dp(14), dp(16), dp(14), dp(16))
        val firstDay = WeekFields.of(locale).firstDayOfWeek
        val header = LinearLayout(context).apply { orientation = HORIZONTAL }
        (0L..6L).forEach { offset ->
            header.addView(
                context.inkText(InkText.caption, firstDay.plus(offset).getDisplayName(TextStyle.NARROW_STANDALONE, locale)) {
                    it.textTertiary
                }.apply {
                    gravity = Gravity.CENTER_HORIZONTAL
                    setPadding(0, 0, 0, dp(4))
                    // Column headers add nothing once each cell says its date.
                    importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
                },
                LayoutParams(0, WRAP, 1f).apply { if (offset > 0) marginStart = dp(4) },
            )
        }
        addView(header)
        val leadingBlanks = (today.withDayOfMonth(1).dayOfWeek.value - firstDay.value + 7) % 7
        val cells = buildList {
            repeat(leadingBlanks) { add(null) }
            (1..today.lengthOfMonth()).forEach { add(it) }
            while (size % 7 != 0) add(null)
        }
        cells.chunked(7).forEach { week ->
            val row = LinearLayout(context).apply { orientation = HORIZONTAL }
            week.forEachIndexed { index, day ->
                row.addView(
                    DayCell(context, day, monthName, today.dayOfMonth, day != null && day in readDays),
                    LayoutParams(0, WRAP, 1f).apply { if (index > 0) marginStart = dp(4) },
                )
            }
            addView(row, LayoutParams(MATCH, WRAP).apply { topMargin = dp(4) })
        }
        addView(
            context.inkText(
                InkText.caption,
                resources.getQuantityString(R.plurals.stats_evenings, readDays.size, readDays.size),
            ) { it.textTertiary },
            LayoutParams(WRAP, WRAP).apply { topMargin = dp(10) },
        )
        bindPalette {
            fill.setColor(it.bgSurface)
            inkShadow(2f, it)
        }
    }
}

/**
 * One calendar day, drawn by hand: the numeral, a 4dp accent dot for an
 * evening with reading, a soft fill for today. The dot is the only visual
 * signal, so the spoken label carries it too.
 */
private class DayCell(
    context: Context,
    private val day: Int?,
    monthName: String,
    private val today: Int,
    private val didRead: Boolean,
) : View(context) {
    private val text = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.create(Typeface.SANS_SERIF, 400, false)
        textSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 13f, resources.displayMetrics)
        textAlign = Paint.Align.CENTER
    }
    private val dot = Paint(Paint.ANTI_ALIAS_FLAG)
    private val todayFill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rect = RectF()
    private val label = day?.toString().orEmpty()
    private var palette: InkPalette = InkThemeController.palette

    init {
        if (day == null) {
            importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        } else {
            contentDescription = context.getString(
                if (didRead) R.string.a11y_calendar_day_read else R.string.a11y_calendar_day,
                monthName,
                day,
            )
        }
        bindPalette {
            palette = it
            invalidate()
        }
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        // The label's 18sp line, the 3dp gap and the 4dp dot.
        val content = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 18f, resources.displayMetrics).toInt() +
            dp(3) + dp(4)
        setMeasuredDimension(MeasureSpec.getSize(widthMeasureSpec), maxOf(dp(36), content))
    }

    override fun onDraw(canvas: Canvas) {
        if (day == null) return
        if (day == today) {
            todayFill.color = palette.accentSoft
            rect.set(0f, 0f, width.toFloat(), height.toFloat())
            canvas.drawRoundRect(rect, dpF(8f), dpF(8f), todayFill)
        }
        // Numeral and dot as one block, centered in the cell.
        val lineHeight = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 18f, resources.displayMetrics)
        val block = lineHeight + dpF(3f) + dpF(4f)
        val top = (height - block) / 2f
        val metrics = text.fontMetrics
        val baseline = top + (lineHeight - (metrics.descent - metrics.ascent)) / 2f - metrics.ascent
        text.color = if (day > today) palette.textTertiary else palette.textDisplay
        canvas.drawText(label, width / 2f, baseline, text)
        if (didRead) {
            dot.color = palette.accent
            canvas.drawCircle(width / 2f, top + lineHeight + dpF(3f) + dpF(2f), dpF(2f), dot)
        }
    }
}

/** A true one-pixel hairline, like iOS's 1/displayScale separators. */
private class Hairline(context: Context) : View(context) {
    init {
        bindPalette { setBackgroundColor(it.borderHairline) }
    }
}
