package app.inkuna.android.ui.reader

import android.annotation.SuppressLint
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ListPopupWindow
import android.widget.TextView
import androidx.core.widget.NestedScrollView
import app.inkuna.android.R
import app.inkuna.android.model.AppSettings
import app.inkuna.android.ui.theme.InkText
import app.inkuna.android.ui.theme.InkThemeController
import app.inkuna.android.ui.theme.ReadingFont
import app.inkuna.android.ui.theme.bindPalette
import app.inkuna.android.ui.theme.textStyle
import app.inkuna.android.ui.theme.typeface
import app.inkuna.android.ui.view.MATCH
import app.inkuna.android.ui.view.WRAP
import app.inkuna.android.ui.view.dp
import app.inkuna.android.ui.view.dpF
import app.inkuna.android.ui.view.inkShadow
import app.inkuna.android.ui.view.roundedFill
import app.inkuna.android.ui.view.roundedOutline
import app.inkuna.android.ui.widget.GroupCard
import app.inkuna.android.ui.widget.GroupHairline
import app.inkuna.android.ui.widget.InkButton
import app.inkuna.android.ui.widget.InkButtonVariant
import app.inkuna.android.ui.widget.eyebrowText
import app.inkuna.android.ui.widget.inkColors
import app.inkuna.android.ui.widget.inkHaptic
import app.inkuna.android.ui.widget.inkText
import app.inkuna.android.ui.widget.selectableBackground
import com.google.android.material.materialswitch.MaterialSwitch
import com.google.android.material.slider.Slider
import java.util.Locale
import kotlin.math.roundToInt

/**
 * The Customize page of the Theme & type sheet: a live preview on the
 * reading surface, the font roster with own-typeface specimens, the bold
 * toggle and the four layout sliders. Every committed change reflows the
 * open book through the engine.
 *
 * The draft is what the preview and the controls render; committed values
 * land in the store and flow back through the snapshot.
 */
@SuppressLint("ViewConstructor")
internal class CustomizePanel(
    context: Context,
    private val settings: AppSettings,
    saved: Bundle?,
    private val liveFamily: () -> Typeface?,
    onBack: () -> Unit,
    onClose: () -> Unit,
) : LinearLayout(context) {

    private var draft = ReaderTypeDraft.from(settings.snapshot.value)
    private var theme = settings.snapshot.value.readingTheme
    private var textStep = settings.snapshot.value.textSizeStep
    private var face: Typeface? = null

    private val previewGround = GradientDrawable().apply { cornerRadius = dpF(12f) }
    private val preview = TextView(context).apply {
        text = context.getString(R.string.reader_preview_fallback)
        maxLines = 3
        ellipsize = TextUtils.TruncateAt.END
        includeFontPadding = false
    }
    private val fontValue = context.inkText(InkText.caption) { it.textTertiary }
    private val fontChevron = ImageView(context)
    private val bold = MaterialSwitch(context)
    // Declared before init, which wires it into the switch.
    private val boldListener = android.widget.CompoundButton.OnCheckedChangeListener { view, on ->
        view.inkHaptic(HapticFeedbackConstants.SEGMENT_TICK)
        update(draft.copy(bold = on))
        settings.setReadingBold(on)
    }
    private val line: SteppedSlider
    private val letter: SteppedSlider
    private val word: SteppedSlider
    private val margins: SteppedSlider

    init {
        orientation = VERTICAL
        setPadding(dp(20), 0, dp(20), dp(24))
        accessibilityPaneTitle = context.getString(R.string.reader_customize)
        addView(sheetTitleRow(context, context.getString(R.string.reader_customize), onClose, onBack))

        val column = LinearLayout(context).apply {
            orientation = VERTICAL
            clipChildren = false
        }
        addView(NestedScrollView(context).apply {
            isVerticalScrollBarEnabled = false
            addView(column, LayoutParams(MATCH, WRAP))
        }, LayoutParams(MATCH, WRAP))

        // A minimum, not a height: the card keeps its designed slice but
        // grows when large type or wide line spacing needs the room, so the
        // third line is never cut mid-glyph. Margins are deliberately not
        // applied; the card is about type.
        column.addView(android.widget.FrameLayout(context).apply {
            background = previewGround
            roundedOutline(dpF(12f))
            minimumHeight = dp(118)
            setPadding(dp(18), dp(16), dp(18), dp(16))
            importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_YES
            contentDescription = context.getString(
                R.string.a11y_label_value,
                context.getString(R.string.a11y_preview_sample),
                preview.text,
            )
            preview.importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
            addView(preview, LayoutParams(MATCH, WRAP))
            bindPalette { inkShadow(2f, it) }
        }, LayoutParams(MATCH, WRAP).apply { topMargin = dp(16) })

        column.addView(context.eyebrowText(context.getString(R.string.reader_type_section)),
            LayoutParams(WRAP, WRAP).apply { topMargin = dp(20) })
        val fontRow = fontRow(context)
        column.addView(GroupCard(context).apply {
            addView(fontRow, LayoutParams(MATCH, WRAP))
            addView(GroupHairline(context), LayoutParams(MATCH, WRAP))
            addView(boldRow(context), LayoutParams(MATCH, WRAP))
        }, LayoutParams(MATCH, WRAP).apply { topMargin = dp(12) })

        column.addView(context.eyebrowText(context.getString(R.string.reader_layout_section)),
            LayoutParams(WRAP, WRAP).apply { topMargin = dp(20) })
        line = SteppedSlider(
            context, R.string.reader_line_spacing, R.string.a11y_line_spacing,
            AppSettings.MIN_LINE_SPACING, AppSettings.MAX_LINE_SPACING, 0.05f,
            format = { String.format(Locale.getDefault(), "%.2f", it) },
            onPreview = { update(draft.copy(lineSpacing = it)) },
            onCommit = {
                update(draft.copy(lineSpacing = it))
                settings.setLineSpacing(it)
            },
        )
        letter = SteppedSlider(
            context, R.string.reader_letter_spacing, R.string.a11y_letter_spacing,
            0f, AppSettings.MAX_LETTER_SPACING, 0.005f,
            format = ::percentText,
            onPreview = { update(draft.copy(letterSpacing = it)) },
            onCommit = {
                update(draft.copy(letterSpacing = it))
                settings.setLetterSpacing(it)
            },
        )
        word = SteppedSlider(
            context, R.string.reader_word_spacing, R.string.a11y_word_spacing,
            0f, AppSettings.MAX_WORD_SPACING, 0.025f,
            format = ::percentText,
            onPreview = { update(draft.copy(wordSpacing = it)) },
            onCommit = {
                update(draft.copy(wordSpacing = it))
                settings.setWordSpacing(it)
            },
        )
        margins = SteppedSlider(
            context, R.string.reader_margins, R.string.a11y_margins,
            AppSettings.MIN_READING_MARGINS.toFloat(), AppSettings.MAX_READING_MARGINS.toFloat(), 2f,
            format = { context.getString(R.string.reader_value_px, it.roundToInt().toString()) },
            onPreview = { update(draft.copy(margins = it.roundToInt())) },
            onCommit = {
                update(draft.copy(margins = it.roundToInt()))
                settings.setReadingMargins(it.roundToInt())
            },
        )
        listOf(line, letter, word, margins).forEachIndexed { index, slider ->
            column.addView(slider, LayoutParams(MATCH, WRAP).apply { topMargin = dp(if (index == 0) 12 else 16) })
        }

        column.addView(InkButton(context, InkButtonVariant.Recessed).apply {
            text = context.getString(R.string.reader_reset_defaults)
            contentDescription = context.getString(R.string.a11y_reset_defaults)
            setIcon(R.drawable.ic_restart_alt)
            fillWidth()
            setOnClickListener {
                inkHaptic(HapticFeedbackConstants.SEGMENT_TICK)
                update(DEFAULTS)
                settings.setReadingAppearanceDefaults()
            }
        }, LayoutParams(MATCH, WRAP).apply { topMargin = dp(24) - dp(4) })

        saved?.getBundle(KEY_DRAFT)?.let { draft = restoreDraft(it, draft) }
        update(draft)
    }

    /** Follows the theme and text size, which the first page changes. */
    fun onSnapshot(snapshot: AppSettings.Snapshot) {
        if (snapshot.readingTheme != theme || snapshot.textSizeStep != textStep) {
            theme = snapshot.readingTheme
            textStep = snapshot.textSizeStep
            paintPreview()
        }
        refreshFace()
    }

    /**
     * The sampled live face is the honest specimen for every roster entry:
     * a pick reflows immediately, and the stand-ins cannot reach the
     * engine's faces (a CJK page reads in Noto CJK, not in a Latin family's
     * system fallback). The stand-in covers the frames before the reflow's
     * sample lands.
     */
    fun refreshFace() {
        val live = liveFamily()
        if (live == face && live != null) return
        face = live
        paintPreview()
    }

    fun save(out: Bundle) {
        out.putBundle(KEY_DRAFT, Bundle().apply {
            putString("font", draft.font.id)
            putBoolean("bold", draft.bold)
            putFloat("line", draft.lineSpacing)
            putFloat("letter", draft.letterSpacing)
            putFloat("word", draft.wordSpacing)
            putInt("margins", draft.margins)
        })
    }

    private fun update(next: ReaderTypeDraft) {
        draft = next
        fontValue.text = context.getString(next.font.nameRes)
        fontValue.parent?.let { (it as View).contentDescription = fontRowLabel() }
        setBold(next.bold)
        line.setValue(next.lineSpacing)
        letter.setValue(next.letterSpacing)
        word.setValue(next.wordSpacing)
        margins.setValue(next.margins.toFloat())
        paintPreview()
    }

    private fun paintPreview() {
        val sizeSp = AppSettings.TEXT_SIZE_STEPS[textStep]
        val base = face ?: draft.font.typeface(context)
        // The engine lays the bold toggle out at weight 700; the specimen
        // matches. A sampled live face is a single font with no bold
        // sibling, so the weight is synthesized when the family has none.
        val styled = Typeface.create(base, if (draft.bold) 700 else 400, false)
        preview.typeface = styled
        preview.paint.isFakeBoldText = draft.bold && styled.weight < 600
        preview.setTextSize(TypedValue.COMPLEX_UNIT_SP, sizeSp)
        // The unit overload is API 34; minSdk is 33.
        preview.lineHeight = TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_SP, sizeSp * draft.lineSpacing, resources.displayMetrics,
        ).roundToInt()
        preview.letterSpacing = draft.letterSpacing
        preview.setTextColor(theme.foregroundArgb)
        previewGround.setColor(theme.backgroundArgb)
    }

    private fun fontRowLabel() = context.getString(
        R.string.a11y_label_value,
        context.getString(R.string.reader_font),
        context.getString(draft.font.nameRes),
    )

    /**
     * The Font selector: a value row that opens a list popup anchored to
     * the whole row at its width, so the menu drops straight down the
     * selector. Each item renders in its own typeface, so the roster reads
     * as a specimen sheet.
     */
    private fun fontRow(context: Context): View = LinearLayout(context).apply {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(16), dp(14), dp(16), dp(14))
        background = context.selectableBackground()
        isClickable = true
        isFocusable = true
        accessibilityDelegate = ButtonRole
        addView(rowGlyph(context, R.drawable.ic_text_fields), LayoutParams(dp(20), dp(20)))
        addView(context.inkText(InkText.ui, context.getString(R.string.reader_font)) { it.textDisplay }.apply {
            importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        }, LayoutParams(0, WRAP, 1f).apply { marginStart = dp(16) })
        fontValue.importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        addView(fontValue, LayoutParams(WRAP, WRAP).apply { marginStart = dp(16) })
        fontChevron.setImageResource(R.drawable.ic_expand_more)
        fontChevron.bindPalette { fontChevron.imageTintList = ColorStateList.valueOf(it.textTertiary) }
        addView(fontChevron, LayoutParams(dp(18), dp(18)).apply { marginStart = dp(16) })
        setOnClickListener { openFontMenu(this) }
    }

    private fun openFontMenu(anchor: View) {
        val fonts = ReadingFont.entries
        val publisher = if (draft.font == ReadingFont.Publisher) face else null
        val popup = ListPopupWindow(context)
        popup.anchorView = anchor
        popup.width = anchor.width
        popup.isModal = true
        popup.setBackgroundDrawable(roundedFill(InkThemeController.palette.bgRaised, dpF(12f)))
        popup.setAdapter(object : BaseAdapter() {
            override fun getCount() = fonts.size
            override fun getItem(position: Int) = fonts[position]
            override fun getItemId(position: Int) = position.toLong()
            override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
                val font = fonts[position]
                val chosen = font == draft.font
                return LinearLayout(context).apply {
                    orientation = HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    minimumHeight = dp(48)
                    setPadding(dp(16), 0, dp(12), 0)
                    isSelected = chosen
                    val ink = InkThemeController.palette
                    addView(TextView(context).apply {
                        textStyle(InkText.ui)
                        text = context.getString(font.nameRes)
                        typeface = Typeface.create(font.typeface(context, publisher), if (chosen) 500 else 400, false)
                        setTextColor(ink.textDisplay)
                    }, LayoutParams(0, WRAP, 1f))
                    // The check's space is always reserved: selection never
                    // shifts the item's text.
                    addView(ImageView(context).apply {
                        setImageResource(R.drawable.ic_check)
                        imageTintList = ColorStateList.valueOf(ink.accent)
                        visibility = if (chosen) VISIBLE else INVISIBLE
                    }, LayoutParams(dp(18), dp(18)).apply { marginStart = dp(12) })
                }
            }
        })
        popup.setOnItemClickListener { _, _, position, _ ->
            popup.dismiss()
            val font = fonts[position]
            inkHaptic(HapticFeedbackConstants.SEGMENT_TICK)
            update(draft.copy(font = font))
            settings.setReadingFont(font)
        }
        popup.setOnDismissListener { fontChevron.setImageResource(R.drawable.ic_expand_more) }
        fontChevron.setImageResource(R.drawable.ic_expand_less)
        popup.show()
        popup.listView?.let { list ->
            list.selector = context.selectableBackground()
            list.setSelection(fonts.indexOf(draft.font))
        }
    }

    private fun boldRow(context: Context): View = LinearLayout(context).apply {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(16), dp(6), dp(16), dp(6))
        addView(rowGlyph(context, R.drawable.ic_format_bold), LayoutParams(dp(20), dp(20)))
        addView(context.inkText(InkText.ui, context.getString(R.string.reader_bold_text)) { it.textDisplay },
            LayoutParams(0, WRAP, 1f).apply { marginStart = dp(16) })
        bold.contentDescription = context.getString(R.string.a11y_bold_text)
        bold.inkColors()
        bold.setOnCheckedChangeListener(boldListener)
        addView(bold, LayoutParams(WRAP, WRAP).apply { marginStart = dp(16) })
        // The whole row toggles; the switch alone speaks to accessibility.
        background = context.selectableBackground()
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        setOnClickListener { bold.toggle() }
    }

    private fun setBold(on: Boolean) {
        if (bold.isChecked == on) return
        bold.setOnCheckedChangeListener(null)
        bold.isChecked = on
        bold.setOnCheckedChangeListener(boldListener)
    }

    private fun rowGlyph(context: Context, res: Int) = ImageView(context).apply {
        setImageResource(res)
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        bindPalette { imageTintList = ColorStateList.valueOf(it.textSecondary) }
    }

    private companion object {
        const val KEY_DRAFT = "customize.draft"
        val DEFAULTS = ReaderTypeDraft(
            font = ReadingFont.DEFAULT,
            bold = false,
            lineSpacing = AppSettings.DEFAULT_LINE_SPACING,
            letterSpacing = 0f,
            wordSpacing = 0f,
            margins = AppSettings.DEFAULT_READING_MARGINS,
        )

        fun restoreDraft(bundle: Bundle, fallback: ReaderTypeDraft) = ReaderTypeDraft(
            font = bundle.getString("font")?.let(ReadingFont::from) ?: fallback.font,
            bold = bundle.getBoolean("bold", fallback.bold),
            lineSpacing = bundle.getFloat("line", fallback.lineSpacing),
            letterSpacing = bundle.getFloat("letter", fallback.letterSpacing),
            wordSpacing = bundle.getFloat("word", fallback.wordSpacing),
            margins = bundle.getInt("margins", fallback.margins),
        )
    }
}

/** "0%" ... "6%" readout for the em-valued spacing sliders. */
private fun percentText(em: Float): String {
    val percent = em * 100f
    val text = if (percent == percent.roundToInt().toFloat()) {
        percent.roundToInt().toString()
    } else {
        String.format(Locale.getDefault(), "%.1f", percent)
    }
    return "$text%"
}

/**
 * A labeled, discretely stepped slider: title left, live readout right,
 * the platform slider below. Previews per step with a haptic tick and
 * commits once on release, the brightness discipline. The slider runs on
 * integer ticks so float step sizes never trip its divisibility check.
 */
@SuppressLint("ViewConstructor")
private class SteppedSlider(
    context: Context,
    label: Int,
    a11yLabel: Int,
    private val from: Float,
    to: Float,
    private val step: Float,
    private val format: (Float) -> String,
    private val onPreview: (Float) -> Unit,
    private val onCommit: (Float) -> Unit,
) : LinearLayout(context) {
    private val readout = context.inkText(InkText.caption) { it.textTertiary }
    private val slider = Slider(context)
    private var tracking = false
    private var moved = false

    init {
        orientation = VERTICAL
        addView(LinearLayout(context).apply {
            orientation = HORIZONTAL
            addView(context.inkText(InkText.ui, context.getString(label)) { it.textDisplay }.apply {
                importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
            }, LayoutParams(0, WRAP, 1f))
            readout.importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
            addView(readout)
        }, LayoutParams(MATCH, WRAP))
        slider.valueFrom = 0f
        slider.valueTo = ((to - from) / step).roundToInt().coerceAtLeast(1).toFloat()
        slider.stepSize = 1f
        slider.contentDescription = context.getString(a11yLabel)
        slider.setLabelFormatter { format(valueAt(it)) }
        slider.inkColors()
        slider.addOnSliderTouchListener(object : Slider.OnSliderTouchListener {
            override fun onStartTrackingTouch(slider: Slider) {
                tracking = true
                moved = false
            }

            override fun onStopTrackingTouch(slider: Slider) {
                tracking = false
                // A tap that lands on the current tick moves nothing;
                // committing there would write a value the user never chose.
                if (moved) onCommit(valueAt(slider.value))
            }
        })
        slider.addOnChangeListener { view, tick, fromUser ->
            readout.text = format(valueAt(tick))
            view.stateDescription = readout.text
            if (!fromUser) return@addOnChangeListener
            view.inkHaptic(HapticFeedbackConstants.SEGMENT_TICK)
            if (tracking) {
                moved = true
                onPreview(valueAt(tick))
            } else {
                // Keyboard and accessibility steps arrive without a touch
                // session; each one is its own committed change.
                onCommit(valueAt(tick))
            }
        }
        // The track's ends, not the slider's touch padding, align with the
        // label and readout edges.
        clipChildren = false
        addView(slider, LayoutParams(MATCH, WRAP).apply {
            marginStart = -slider.visualInset
            marginEnd = -slider.visualInset
        })
    }

    fun setValue(value: Float) {
        val tick = ((value - from) / step).roundToInt().toFloat().coerceIn(slider.valueFrom, slider.valueTo)
        if (slider.value != tick) slider.value = tick
        readout.text = format(valueAt(tick))
        slider.stateDescription = readout.text
    }

    private fun valueAt(tick: Float) = from + tick.roundToInt() * step
}
