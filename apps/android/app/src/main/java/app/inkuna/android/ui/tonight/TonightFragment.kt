package app.inkuna.android.ui.tonight

import android.content.Context
import android.content.res.ColorStateList
import android.os.Bundle
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.fragment.app.viewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import app.inkuna.android.R
import app.inkuna.android.model.PlaceholderLibrary
import app.inkuna.android.ui.LaunchPerf
import app.inkuna.android.ui.main.MainFragment
import app.inkuna.android.ui.nav.Destination
import app.inkuna.android.ui.nav.InkFragment
import app.inkuna.android.ui.settings.SettingsSheetFragment
import app.inkuna.android.ui.theme.InkText
import app.inkuna.android.ui.theme.bindPalette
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
import app.inkuna.android.ui.widget.InkButtonSize
import app.inkuna.android.ui.widget.InkButtonVariant
import app.inkuna.android.ui.widget.InkChip
import app.inkuna.android.ui.widget.InkProgressBar
import app.inkuna.android.ui.widget.ScrollScreen
import app.inkuna.android.ui.widget.ShelfRow
import app.inkuna.android.ui.widget.displayTitle
import app.inkuna.android.ui.widget.eyebrowText
import app.inkuna.android.ui.widget.inkText
import app.inkuna.android.ui.widget.sectionTitle
import app.inkuna.android.ui.widget.selectableBackground
import kotlinx.coroutines.launch

/**
 * The Tonight tab: the book to continue, collection chips, and the
 * nightstand shelf of the rest of the unfinished pile.
 */
class TonightFragment : InkFragment() {

    private val model: TonightViewModel by viewModels()

    // TODO(core): chips become real collection filters once collections land.
    private var selectedChip = 0
    private var reportedDrawn = false

    private lateinit var hero: HeroCard
    private lateinit var chips: List<InkChip>
    private lateinit var nightstandTitle: TextView
    private lateinit var nightstand: ShelfRow

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        selectedChip = savedInstanceState?.getInt(KEY_CHIP) ?: 0
    }

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        val context = requireContext()
        val screen = ScrollScreen(context)
        val content = screen.content

        // The account affordance lives beside the header; this screen has no
        // top app bar to put it in. The sheet hosts the design's Account page.
        content.addView(LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            addView(LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                addView(context.eyebrowText(getString(R.string.tonight_eyebrow)))
                addView(
                    context.displayTitle(getString(R.string.tonight_title)),
                    LinearLayout.LayoutParams(WRAP, WRAP).apply { topMargin = dp(6) },
                )
            }, LinearLayout.LayoutParams(0, WRAP, 1f))
            addView(AccountAvatarButton(context).apply { setOnClickListener { openSettings() } })
        }, LinearLayout.LayoutParams(MATCH, WRAP))

        hero = HeroCard(context)
        content.addView(hero, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(28) })

        val chipRow = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
        chips = PlaceholderLibrary.tonightChips.mapIndexed { index, labelRes ->
            InkChip(context).apply {
                text = getString(labelRes)
                isSelected = index == selectedChip
                setOnClickListener { selectChip(index) }
                chipRow.addView(this, LinearLayout.LayoutParams(WRAP, WRAP).apply {
                    if (index > 0) marginStart = dp(8)
                })
            }
        }
        // The chips' 48dp hit areas carry 8dp of air above and below the
        // drawn pill; the margin makes up the rest of the design's 32dp.
        content.addView(chipRow, LinearLayout.LayoutParams(WRAP, WRAP).apply { topMargin = dp(32) - dp(8) })

        // The nightstand shows only when there is something on it; an empty
        // core shelf removes the section instead of rendering stand-ins.
        nightstandTitle = context.sectionTitle(getString(R.string.tonight_nightstand)).apply { visibility = View.GONE }
        content.addView(nightstandTitle, LinearLayout.LayoutParams(WRAP, WRAP).apply { topMargin = dp(16) - dp(8) })
        nightstand = ShelfRow(context).apply {
            visibility = View.GONE
            onOpenBook = { id -> navigator.push(Destination.Detail(id)) }
        }
        content.addView(nightstand, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(16) })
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
    // tabs; coming back must not show last week's hero.
    override fun onResume() {
        super.onResume()
        model.reload()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt(KEY_CHIP, selectedChip)
    }

    private fun render(state: TonightViewModel.UiState) {
        hero.bind(state)
        val hasShelf = state.nightstand.isNotEmpty()
        nightstandTitle.visibility = if (hasShelf) View.VISIBLE else View.GONE
        nightstand.visibility = if (hasShelf) View.VISIBLE else View.GONE
        nightstand.bind(state.nightstand)
        if (state.loaded && !reportedDrawn) {
            reportedDrawn = true
            // Time to content for startup benchmarks and Android vitals: the
            // first frame after the shelf answered, not the first frame.
            view?.post { activity?.reportFullyDrawn() }
            LaunchPerf.contentReady()
            (parentFragment as? MainFragment)?.prebuildTabs()
        }
    }

    private fun selectChip(index: Int) {
        selectedChip = index
        chips.forEachIndexed { i, chip -> chip.isSelected = i == index }
    }

    private fun openSettings() {
        if (childFragmentManager.findFragmentByTag(SettingsSheetFragment.TAG) != null) return
        SettingsSheetFragment().show(childFragmentManager, SettingsSheetFragment.TAG)
    }

    /**
     * The card shows the book it opens: whatever the core hands back as the
     * most recently read publication, down to its cover. With nothing to
     * continue it renders the design's stand-in book: inert scenery, never
     * a destination.
     */
    private inner class HeroCard(context: Context) : LinearLayout(context) {
        private val cover = BookCoverView(context)
        private val title = context.inkText(InkText.heading) { it.textDisplay }
        private val author = context.inkText(InkText.label.copy(weight = 400)) { it.textSecondary }
        private val progress = InkProgressBar(context)
        private val caption = context.inkText(InkText.caption) { it.textTertiary }
        private val keepReading = InkButton(context, InkButtonVariant.Primary, InkButtonSize.Small).apply {
            text = getString(R.string.tonight_keep_reading)
            setIcon(R.drawable.ic_auto_stories)
        }

        init {
            orientation = HORIZONTAL
            gravity = Gravity.BOTTOM
            setPadding(dp(20), dp(20), dp(20), dp(20))
            val fill = roundedFill(0, dpF(22f))
            background = fill
            // Unclipped: the cover casts its own shadow onto the card.
            roundedOutline(dpF(22f), clip = false)
            bindPalette {
                fill.setColor(it.bgSurface)
                inkShadow(6f, it)
            }
            addView(cover, LayoutParams(dp(96), WRAP))
            addView(LinearLayout(context).apply {
                orientation = VERTICAL
                // The card is deliberately not one accessibility element: the
                // inner button must stay reachable; the title carries the
                // detail affordance instead.
                addView(title)
                addView(author, LayoutParams(WRAP, WRAP).apply { topMargin = dp(3) })
                addView(progress, LayoutParams(MATCH, WRAP).apply { topMargin = dp(14) })
                addView(caption, LayoutParams(WRAP, WRAP).apply { topMargin = dp(8) })
                // The Small pill sits centered in a 48dp touch box; pull it
                // back so the drawn pill keeps the design's spacing and edge.
                addView(keepReading, LayoutParams(WRAP, WRAP).apply {
                    topMargin = dp(14) - (dp(48) - dp(32)) / 2
                    bottomMargin = -(dp(48) - dp(32)) / 2
                })
            }, LayoutParams(0, WRAP, 1f).apply {
                marginStart = dp(18)
                bottomMargin = dp(4)
            })
        }

        fun bind(state: TonightViewModel.UiState) {
            val book = state.continueReading
            val placeholder = PlaceholderLibrary.heroBook
            val titleText = book?.title ?: placeholder.title
            val authorText = book?.author ?: placeholder.author
            val percent = book?.let { it.progress ?: 0 } ?: placeholder.progress
            cover.bind(titleText, authorText, book?.seed ?: placeholder.coverSeed, book?.coverPath)
            title.text = titleText
            author.text = authorText
            progress.setProgress(percent)
            // The chapter's remaining synthetic positions when the core knows
            // them (it learns a book's chapter ranges the first time the
            // reader opens it), and the honest book-wide fraction until then.
            val pagesLeft = state.pagesLeftInChapter
            caption.text = when {
                book == null -> getString(R.string.tonight_pages_left)
                pagesLeft != null -> resources.getQuantityString(R.plurals.tonight_pages_left_chapter, pagesLeft, pagesLeft)
                else -> getString(R.string.tonight_percent_read, percent)
            }
            title.contentDescription = getString(R.string.a11y_book_row, titleText, authorText)
            val open = book?.let { View.OnClickListener { navigator.openReader(book.id) } }
            title.setOnClickListener(open)
            title.isClickable = open != null
            title.background = if (open != null) context.selectableBackground() else null
            cover.setOnClickListener(open)
            cover.isClickable = open != null
            keepReading.setOnClickListener(open)
            // Reading needs a real book, and the library can still be empty:
            // a fresh install, or every book removed again.
            keepReading.isEnabled = open != null
        }
    }

    private companion object {
        const val KEY_CHIP = "tonight.chip"
    }
}

/**
 * The header's account affordance: a 40dp avatar disc top-aligned with the
 * eyebrow/title block, sized identically on iOS, on the recessed tone with
 * a soft shadow. The tap target is a 48dp box per the platform minimum,
 * translated so the disc sits exactly where a bare 40dp box would: flush
 * right and top-aligned with the eyebrow.
 */
private class AccountAvatarButton(context: Context) : FrameLayout(context) {
    init {
        layoutParams = LinearLayout.LayoutParams(dp(48), dp(48))
        translationX = dpF(4f)
        translationY = -dpF(4f)
        isClickable = true
        isFocusable = true
        contentDescription = context.getString(R.string.settings_title)
        foreground = context.selectableBackground()
        roundedOutline(PILL_RADIUS, clip = false)
        val fill = roundedFill(0, PILL_RADIUS)
        val disc = FrameLayout(context).apply {
            background = fill
            roundedOutline(PILL_RADIUS)
            addView(ImageView(context).apply {
                setImageResource(R.drawable.ic_person)
                importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
                bindPalette { imageTintList = ColorStateList.valueOf(it.textSecondary) }
            }, LayoutParams(dp(20), dp(20), Gravity.CENTER))
        }
        disc.bindPalette {
            fill.setColor(it.bgRecessed)
            disc.inkShadow(2f, it)
        }
        addView(disc, LayoutParams(dp(40), dp(40), Gravity.CENTER))
    }

    override fun getAccessibilityClassName(): CharSequence = Button::class.java.name
}
