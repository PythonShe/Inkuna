package app.inkuna.android.ui.reader

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.util.TypedValue
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.ComponentDialog
import androidx.activity.OnBackPressedCallback
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import app.inkuna.android.R
import app.inkuna.android.model.AppSettings
import app.inkuna.android.ui.theme.InkEasing
import app.inkuna.android.ui.theme.InkMotion
import app.inkuna.android.ui.theme.InkPalette
import app.inkuna.android.ui.theme.InkText
import app.inkuna.android.ui.theme.InkThemeController
import app.inkuna.android.ui.theme.ReadingTheme
import app.inkuna.android.ui.theme.bindPalette
import app.inkuna.android.ui.theme.textStyle
import app.inkuna.android.ui.theme.withAlpha
import app.inkuna.android.ui.view.MATCH
import app.inkuna.android.ui.view.PILL_RADIUS
import app.inkuna.android.ui.view.WRAP
import app.inkuna.android.ui.view.dp
import app.inkuna.android.ui.view.dpF
import app.inkuna.android.ui.view.inkShadow
import app.inkuna.android.ui.view.roundedFill
import app.inkuna.android.ui.view.roundedOutline
import app.inkuna.android.ui.widget.BookCoverView
import app.inkuna.android.ui.widget.InkButton
import app.inkuna.android.ui.widget.InkButtonVariant
import app.inkuna.android.ui.widget.InkSheetFragment
import app.inkuna.android.ui.widget.SheetCloseButton
import app.inkuna.android.ui.widget.inkHaptic
import app.inkuna.android.ui.widget.inkText
import app.inkuna.android.ui.widget.selectableBackground
import app.inkuna.core.Chapter
import com.google.android.material.slider.LabelFormatter
import com.google.android.material.slider.Slider
import kotlin.math.abs
import kotlinx.coroutines.launch

/** The reader that hosts a sheet as a child fragment. */
internal val androidx.fragment.app.Fragment.reader: ReaderFragment?
    get() = parentFragment as? ReaderFragment

/** A sheet's title row: optional leading back disc, heading, close disc. */
internal fun sheetTitleRow(
    context: Context,
    title: String,
    onClose: () -> Unit,
    onBack: (() -> Unit)? = null,
): LinearLayout = LinearLayout(context).apply {
    orientation = LinearLayout.HORIZONTAL
    gravity = Gravity.CENTER_VERTICAL
    if (onBack != null) {
        addView(SheetCloseButton(context, R.drawable.ic_arrow_back, R.string.a11y_back_to_theme_type).apply {
            setOnClickListener { onBack() }
        }, LinearLayout.LayoutParams(WRAP, WRAP).apply { marginStart = -dp(8) })
    }
    addView(
        context.inkText(InkText.heading, title) { it.textDisplay }.apply { isAccessibilityHeading = true },
        LinearLayout.LayoutParams(0, WRAP, 1f),
    )
    addView(SheetCloseButton(context).apply { setOnClickListener { onClose() } },
        LinearLayout.LayoutParams(WRAP, WRAP).apply { marginEnd = -dp(8) })
}

/** How far the drawn track sits inside the slider's bounds: the side
 *  padding less the rounded cap, which reaches half the track height past
 *  it. A negative margin of this much puts the track ends on the layout's
 *  shared edges. */
internal val Slider.visualInset: Int
    get() = trackSidePadding - trackHeight / 2

/** The palette's slider colors: amber thumb and active track on a
 *  recessed rail; the platform slider otherwise untouched. */
internal fun Slider.inkColors() {
    labelBehavior = LabelFormatter.LABEL_GONE
    bindPalette {
        val accent = ColorStateList.valueOf(it.accent)
        thumbTintList = accent
        trackActiveTintList = accent
        trackInactiveTintList = ColorStateList.valueOf(it.bgRecessed)
        haloTintList = ColorStateList.valueOf(withAlpha(it.accent, 0.2f))
        tickActiveTintList = ColorStateList.valueOf(it.accentInk)
        tickInactiveTintList = ColorStateList.valueOf(it.textTertiary)
    }
}

/**
 * Theme & type: one modal sheet with two pages. Stacking a second sheet
 * would paint a second scrim and elevation, so the Customize page slides
 * in over the first, and back pops to it before the sheet dismisses.
 */
class ThemeTypeSheetFragment : InkSheetFragment() {

    private val settings by lazy { AppSettings.get(requireContext().applicationContext) }
    private var customizing = false
    private var themePage: View? = null
    private var customize: CustomizePanel? = null
    private var stepper: TextSizeStepper? = null
    private var brightness: Slider? = null
    private var tiles: List<ThemeTile> = emptyList()
    private var pages: FrameLayout? = null

    private val back = object : OnBackPressedCallback(false) {
        override fun handleOnBackPressed() = showPage(customize = false)
    }

    override fun sheetFill(palette: InkPalette) = palette.bgSurface

    override fun createContent(context: Context, savedInstanceState: Bundle?): View {
        customizing = savedInstanceState?.getBoolean(KEY_CUSTOMIZE) ?: false
        val snapshot = settings.snapshot.value
        val page = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), 0, dp(20), dp(24))
            accessibilityPaneTitle = getString(R.string.reader_menu_theme_type)
        }
        page.addView(sheetTitleRow(context, getString(R.string.reader_menu_theme_type), ::close))
        stepper = TextSizeStepper(context) { step ->
            page.inkHaptic(HapticFeedbackConstants.SEGMENT_TICK)
            settings.setTextSizeStep(step)
        }.also {
            it.setStep(snapshot.textSizeStep)
            page.addView(it, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(16) })
        }
        page.addView(brightnessRow(context, snapshot.brightness), LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(14) })
        // Unclipped down to the page, whose margin gives the tiles' shadows
        // room; a row cut at the tile edges would square them off.
        page.clipChildren = false
        val grid = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            clipChildren = false
        }
        tiles = ReadingTheme.entries.map { theme ->
            ThemeTile(context, theme) {
                page.inkHaptic(HapticFeedbackConstants.SEGMENT_TICK)
                settings.setReadingTheme(theme)
            }
        }
        tiles.chunked(2).forEachIndexed { index, row ->
            grid.addView(LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                clipChildren = false
                row.forEachIndexed { i, tile ->
                    addView(tile, LinearLayout.LayoutParams(0, WRAP, 1f).apply { if (i > 0) marginStart = dp(10) })
                }
            }, LinearLayout.LayoutParams(MATCH, WRAP).apply { if (index > 0) topMargin = dp(10) })
        }
        tiles.forEach { it.chosen = it.theme == snapshot.readingTheme }
        page.addView(grid, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(16) })
        page.addView(InkButton(context, InkButtonVariant.Recessed).apply {
            text = getString(R.string.reader_customize)
            contentDescription = getString(R.string.a11y_customize_appearance)
            setIcon(R.drawable.ic_tune)
            fillWidth()
            setOnClickListener {
                inkHaptic(HapticFeedbackConstants.SEGMENT_TICK)
                showPage(customize = true)
            }
        }, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(14) - dp(4) })
        themePage = page

        val panel = CustomizePanel(
            context,
            settings,
            savedInstanceState,
            liveFamily = { reader?.liveFamily() },
            onBack = { showPage(customize = false) },
            onClose = ::close,
        )
        customize = panel
        return FrameLayout(context).also { frame ->
            pages = frame
            frame.addView(page, FrameLayout.LayoutParams(MATCH, WRAP))
            frame.addView(panel, FrameLayout.LayoutParams(MATCH, WRAP))
            page.visibility = if (customizing) View.GONE else View.VISIBLE
            panel.visibility = if (customizing) View.VISIBLE else View.GONE
        }
    }

    private fun brightnessRow(context: Context, initial: Float): View = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        fun glyph(res: Int) = ImageView(context).apply {
            setImageResource(res)
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            bindPalette { imageTintList = ColorStateList.valueOf(it.textTertiary) }
        }
        addView(glyph(R.drawable.ic_brightness_low), LinearLayout.LayoutParams(dp(18), dp(18)))
        // The veil follows the thumb through an in-memory preview; only the
        // released value reaches DataStore, which would otherwise take a
        // whole-file read-modify-write per pointer sample.
        val slider = Slider(context).apply {
            valueFrom = 0f
            valueTo = 1f
            value = initial.coerceIn(0f, 1f)
            contentDescription = getString(R.string.a11y_page_brightness)
            inkColors()
            var tracking = false
            addOnSliderTouchListener(object : Slider.OnSliderTouchListener {
                override fun onStartTrackingTouch(slider: Slider) {
                    tracking = true
                }

                override fun onStopTrackingTouch(slider: Slider) {
                    tracking = false
                    settings.setBrightness(slider.value)
                }
            })
            addOnChangeListener { _, value, fromUser ->
                if (!fromUser) return@addOnChangeListener
                reader?.previewBrightness(value)
                // Keyboard and accessibility steps arrive without a touch
                // session; each one is its own committed change.
                if (!tracking) settings.setBrightness(value)
            }
        }
        brightness = slider
        addView(slider, LinearLayout.LayoutParams(0, WRAP, 1f).apply {
            marginStart = dp(12) - slider.visualInset
            marginEnd = dp(12) - slider.visualInset
        })
        addView(glyph(R.drawable.ic_brightness_high), LinearLayout.LayoutParams(dp(18), dp(18)))
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        (dialog as? ComponentDialog)?.onBackPressedDispatcher?.addCallback(viewLifecycleOwner, back)
        back.isEnabled = customizing
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                settings.snapshot.collect { snapshot ->
                    stepper?.setStep(snapshot.textSizeStep)
                    tiles.forEach { it.chosen = it.theme == snapshot.readingTheme }
                    customize?.onSnapshot(snapshot)
                }
            }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean(KEY_CUSTOMIZE, customizing)
        customize?.save(outState)
    }

    override fun onDestroyView() {
        themePage = null
        customize = null
        stepper = null
        brightness = null
        tiles = emptyList()
        pages = null
        super.onDestroyView()
    }

    /** The page the reader just drew may read in a new face; the preview
     *  follows it. */
    internal fun refreshLiveFace() {
        customize?.refreshFace()
    }

    private fun showPage(customize: Boolean) {
        if (customize == customizing) return
        customizing = customize
        back.isEnabled = customize
        val incoming = (if (customize) this.customize else themePage) ?: return
        val outgoing = (if (customize) themePage else this.customize) ?: return
        val shift = (pages?.width ?: 0) / 3f * (if (customize) 1 else -1)
        if (customize) this.customize?.refreshFace()
        outgoing.animate().cancel()
        incoming.animate().cancel()
        incoming.visibility = View.VISIBLE
        incoming.alpha = 0f
        incoming.translationX = shift
        val quiet = InkEasing.quiet
        val duration = InkMotion.durFast.toLong()
        outgoing.animate().alpha(0f).translationX(-shift).setDuration(duration).setInterpolator(quiet)
            .withEndAction {
                outgoing.visibility = View.GONE
                outgoing.alpha = 1f
                outgoing.translationX = 0f
            }.start()
        incoming.animate().alpha(1f).translationX(0f).setDuration(duration).setInterpolator(quiet).start()
        incoming.sendAccessibilityEvent(android.view.accessibility.AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED)
    }

    companion object {
        const val TAG = "reader.themeType"
        private const val KEY_CUSTOMIZE = "customize"
    }
}

/** Split A- / A+ stepper over the seven-step reading scale. */
private class TextSizeStepper(context: Context, private val onStep: (Int) -> Unit) : LinearLayout(context) {
    private var step = 0
    private val smaller = half(13.5f, R.string.a11y_smaller_text) { if (step > 0) onStep(step - 1) }
    private val larger = half(19f, R.string.a11y_larger_text) {
        if (step < AppSettings.TEXT_SIZE_STEPS.lastIndex) onStep(step + 1)
    }
    private val fill = roundedFill(0, PILL_RADIUS)

    init {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        // A minimum, not a height: the specimens are sp-sized, so a hard
        // 48dp beheads them on the sheet an accessibility reader opens first.
        minimumHeight = dp(48)
        background = fill
        roundedOutline(PILL_RADIUS)
        addView(smaller, LayoutParams(0, WRAP, 1f))
        addView(object : View(context) {
            init {
                bindPalette { setBackgroundColor(it.borderHairline) }
            }
        }, LayoutParams(1, dp(24)))
        addView(larger, LayoutParams(0, WRAP, 1f))
        bindPalette {
            fill.setColor(it.bgRecessed)
            paint(it)
        }
    }

    fun setStep(value: Int) {
        step = value
        paint(InkThemeController.palette)
    }

    private fun paint(ink: InkPalette) {
        smaller.setTextColor(if (step > 0) ink.textDisplay else ink.textTertiary)
        larger.setTextColor(if (step < AppSettings.TEXT_SIZE_STEPS.lastIndex) ink.textDisplay else ink.textTertiary)
    }

    private fun half(sizeSp: Float, label: Int, onClick: () -> Unit) = TextView(context).apply {
        text = "A"
        typeface = Typeface.create(Typeface.SERIF, 500, false)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, sizeSp)
        gravity = Gravity.CENTER
        minHeight = dp(48)
        contentDescription = context.getString(label)
        accessibilityDelegate = ButtonRole
        background = context.selectableBackground()
        setOnClickListener { onClick() }
    }
}

/** One reading theme: its own ground, an "Aa" specimen and its name;
 *  the chosen tile carries the amber ring. */
private class ThemeTile(context: Context, val theme: ReadingTheme, onPick: () -> Unit) : LinearLayout(context) {
    private val ground = GradientDrawable().apply {
        cornerRadius = dpF(12f)
        setColor(theme.backgroundArgb)
    }

    var chosen = false
        set(value) {
            field = value
            isSelected = value
            ring(InkThemeController.palette)
        }

    init {
        orientation = HORIZONTAL
        gravity = Gravity.BOTTOM
        setPadding(dp(16), dp(14), dp(16), dp(14))
        background = ground
        foreground = context.selectableBackground()
        roundedOutline(dpF(12f))
        isClickable = true
        isFocusable = true
        val name = context.getString(theme.nameRes)
        contentDescription = context.getString(R.string.a11y_theme_tile, name, context.getString(theme.subtitleRes))
        accessibilityDelegate = ButtonRole
        addView(TextView(context).apply {
            text = "Aa"
            typeface = Typeface.create(Typeface.SERIF, 500, false)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 21.5f)
            includeFontPadding = false
            setTextColor(theme.foregroundArgb)
        }, LayoutParams(0, WRAP, 1f))
        addView(TextView(context).apply {
            textStyle(InkText.caption)
            text = name
            setTextColor(withAlpha(theme.foregroundArgb, 0.75f))
        })
        setOnClickListener { onPick() }
        bindPalette {
            ring(it)
            inkShadow(2f, it)
        }
    }

    private fun ring(ink: InkPalette) {
        ground.setStroke(dp(2), if (chosen) ink.accent else 0)
    }
}

/**
 * The core's flattened TOC. Rows are numbered by TOC order and indented by
 * depth; the trailing "p. N" is the chapter resource's first synthetic
 * position (honest numbers, never invented pages) and is absent until
 * positions are known.
 */
class ContentsSheetFragment : InkSheetFragment() {

    override fun sheetFill(palette: InkPalette) = palette.bgSurface

    override fun createContent(context: Context, savedInstanceState: Bundle?): View {
        val reader = reader
        val book = reader?.readyBook
        if (reader == null || book == null) {
            // A restored sheet over a reader that has not reopened its book
            // yet has nothing to list.
            dismissAllowingStateLoss()
            return View(context)
        }
        // One position/count snapshot feeds both the highlight and the
        // header line: two FFI crossings for the whole sheet.
        val (position, count) = reader.currentPositionSnapshot()
        val currentChapter = position?.let { ReaderPositions.chapterRange(book.positionRanges, it)?.chapterIdx }
        val publication = book.publication

        val column = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        column.addView(LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), 0, dp(8), dp(12))
            addView(BookCoverView(context).apply {
                bind(publication.title, publication.authors.joinToString(", "), abs(publication.id.hashCode()), null)
            }, LinearLayout.LayoutParams(dp(34), dp(51)))
            addView(LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                addView(context.inkText(HEADER_TITLE, publication.title) { it.textDisplay }.apply {
                    maxLines = 1
                    ellipsize = android.text.TextUtils.TruncateAt.END
                })
                addView(
                    context.inkText(InkText.caption, readerPageInfo(context, book, position, count)) { it.textTertiary },
                    LinearLayout.LayoutParams(WRAP, WRAP).apply { topMargin = dp(2) },
                )
            }, LinearLayout.LayoutParams(0, WRAP, 1f).apply { marginStart = dp(13) })
            addView(SheetCloseButton(context).apply { setOnClickListener { close() } })
        })
        column.addView(object : View(context) {
            init {
                bindPalette { setBackgroundColor(it.borderHairline) }
            }
        }, LinearLayout.LayoutParams(MATCH, 1))

        val list = RecyclerView(context).apply {
            layoutManager = LinearLayoutManager(context)
            setPadding(dp(16), dp(6), dp(16), dp(14))
            clipToPadding = false
            itemAnimator = null
            adapter = ChapterAdapter(book, currentChapter) { chapter ->
                reader.jumpToChapter(chapter)
                close()
            }
        }
        column.addView(list, LinearLayout.LayoutParams(MATCH, WRAP))
        val index = book.chapters.indexOfFirst { it.idx == currentChapter }
        if (index > 2) (list.layoutManager as LinearLayoutManager).scrollToPositionWithOffset(index, dp(96))
        return column
    }

    private class ChapterAdapter(
        private val book: ReaderViewModel.ReaderBook,
        private val current: UInt?,
        private val onSelect: (Chapter) -> Unit,
    ) : RecyclerView.Adapter<ChapterAdapter.Holder>() {

        private val startPositions = book.positionRanges.associate { it.chapterIdx to it.startPosition }

        init {
            setHasStableIds(true)
        }

        override fun getItemCount() = book.chapters.size

        // The list is fixed for the sheet's lifetime; ids are UUID strings.
        override fun getItemId(position: Int) = position.toLong()

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) =
            Holder(ChapterRow(parent.context)).also { holder ->
                holder.row.setOnClickListener {
                    val at = holder.bindingAdapterPosition
                    if (at != RecyclerView.NO_POSITION) onSelect(book.chapters[at])
                }
            }

        override fun onBindViewHolder(holder: Holder, position: Int) {
            val chapter = book.chapters[position]
            holder.row.bind(chapter, startPositions[chapter.idx], chapter.idx == current)
        }

        class Holder(val row: ChapterRow) : RecyclerView.ViewHolder(row)
    }

    private class ChapterRow(context: Context) : LinearLayout(context) {
        private val numeral = TextView(context).apply {
            textStyle(InkText.caption)
            minWidth = dp(22)
        }
        private val title = TextView(context).apply { textStyle(ROW_TITLE) }
        private val page = TextView(context).apply { textStyle(InkText.caption) }
        private val fill = roundedFill(0, dpF(8f))
        private var current = false

        init {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(10), dp(13), dp(10), dp(13))
            background = fill
            foreground = context.selectableBackground()
            roundedOutline(dpF(8f))
            layoutParams = RecyclerView.LayoutParams(MATCH, WRAP)
            accessibilityDelegate = ButtonRole
            addView(numeral, LayoutParams(WRAP, WRAP))
            addView(title, LayoutParams(0, WRAP, 1f).apply { marginStart = dp(12) })
            addView(page, LayoutParams(WRAP, WRAP).apply { marginStart = dp(12) })
            bindPalette { paint(it) }
        }

        fun bind(chapter: Chapter, position: UInt?, current: Boolean) {
            this.current = current
            val numeralText = (chapter.idx + 1u).toString()
            numeral.text = numeralText
            (numeral.layoutParams as LayoutParams).marginStart = dp(chapter.depth.toInt() * 12)
            title.text = chapter.title
            title.typeface = if (current) ROW_TITLE_CURRENT.typeface else ROW_TITLE.typeface
            page.visibility = if (position != null) VISIBLE else GONE
            if (position != null) page.text = context.getString(R.string.reader_chapter_page, position.toInt())
            contentDescription = if (position != null) {
                context.getString(R.string.a11y_chapter_row, numeralText, chapter.title, position.toInt())
            } else {
                context.getString(R.string.a11y_chapter_row_no_page, numeralText, chapter.title)
            }
            isSelected = current
            paint(InkThemeController.palette)
        }

        private fun paint(ink: InkPalette) {
            fill.setColor(if (current) ink.accentSoft else 0)
            numeral.setTextColor(if (current) ink.accentText else ink.textTertiary)
            title.setTextColor(if (current) ink.accentText else ink.textDisplay)
            page.setTextColor(ink.textTertiary)
        }
    }

    companion object {
        const val TAG = "reader.contents"
        private val HEADER_TITLE = InkText.heading.let {
            app.inkuna.android.ui.theme.InkTextStyle(it.serif, it.weight, 15f, 19f)
        }
        private val ROW_TITLE = app.inkuna.android.ui.theme.InkTextStyle(serif = true, weight = 400, sizeSp = 16f, lineHeightSp = 21f)
        private val ROW_TITLE_CURRENT = ROW_TITLE.copy(weight = 600)
    }
}

/** Announces a plain view as a button, the role the Compose rows set. */
internal object ButtonRole : View.AccessibilityDelegate() {
    override fun onInitializeAccessibilityNodeInfo(host: View, info: android.view.accessibility.AccessibilityNodeInfo) {
        super.onInitializeAccessibilityNodeInfo(host, info)
        info.className = Button::class.java.name
    }
}
