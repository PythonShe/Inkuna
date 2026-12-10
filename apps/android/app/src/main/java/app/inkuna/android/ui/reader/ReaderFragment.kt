package app.inkuna.android.ui.reader

import android.animation.Animator
import android.animation.ArgbEvaluator
import android.animation.ValueAnimator
import android.content.Context
import android.os.Bundle
import android.util.Log
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.accessibility.AccessibilityManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.OnBackPressedCallback
import androidx.core.os.bundleOf
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat.AccessibilityActionCompat
import androidx.fragment.app.viewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import app.inkuna.android.R
import app.inkuna.android.model.AppSettings
import app.inkuna.android.ui.nav.InkFragment
import app.inkuna.android.ui.reader.engine.EnginePageCanvas
import app.inkuna.android.ui.reader.engine.EnginePagerSurface
import app.inkuna.android.ui.reader.engine.PagePalette
import app.inkuna.android.ui.reader.engine.ReaderFontStore
import app.inkuna.android.ui.reader.engine.ReaderSelectionController
import app.inkuna.android.ui.theme.InkEasing
import app.inkuna.android.ui.theme.InkMotion
import app.inkuna.android.ui.theme.InkText
import app.inkuna.android.ui.theme.ReadingTheme
import app.inkuna.android.ui.theme.textStyle
import app.inkuna.android.ui.theme.withAlpha
import app.inkuna.android.ui.view.MATCH
import app.inkuna.android.ui.view.WRAP
import app.inkuna.android.ui.view.dp
import app.inkuna.android.ui.widget.InkToast
import app.inkuna.android.ui.widget.inkHaptic
import app.inkuna.core.Chapter
import app.inkuna.core.Coordinate
import app.inkuna.core.InkunaException
import app.inkuna.core.PageLocation
import app.inkuna.core.Viewport
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * The reader: the core engine's page canvas inside the pager, the floating
 * chrome over it, and the jump/layout state machine that keeps the page
 * the reader is on stable across layout generations.
 *
 * The [ReaderViewModel] (and its core session) outlives the view; the
 * engine view stack and everything that only means something to it (the
 * displayed anchor, a parked jump, which chapters already showed their
 * truncation notice) live in a [Stage] that dies with the view.
 */
class ReaderFragment : InkFragment() {

    private val publicationId: String get() = requireArguments().getString(ARG_PUBLICATION).orEmpty()

    internal val viewModel: ReaderViewModel by viewModels {
        ReaderViewModel.factory(publicationId, requireArguments().getString(ARG_CHAPTER))
    }
    internal val settings: AppSettings by lazy { AppSettings.get(requireContext().applicationContext) }

    // Chrome state that survives rotation, like the saveable state it was.
    private var chromeVisible = true
    private var menuOpen = false
    private var searchOpen = false
    private var searchQuery = ""

    private var root: ReaderRoot? = null
    private var stage: Stage? = null
    private var viewport: Viewport? = null
    private var touchExploration = false
    private var readerVisible = false
    private var brightnessPreview: Float? = null
    private var theme: ReadingTheme? = null
    private var background = 0
    private var foreground = 0
    private var themeFade: ValueAnimator? = null

    private val back = object : OnBackPressedCallback(false) {
        override fun handleOnBackPressed() {
            if (searchOpen) closeSearch() else setMenu(false)
        }
    }

    private val touchListener = AccessibilityManager.TouchExplorationStateChangeListener { touchExploration = it }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        savedInstanceState?.let {
            chromeVisible = it.getBoolean(KEY_CHROME, true)
            menuOpen = it.getBoolean(KEY_MENU, false)
            searchOpen = it.getBoolean(KEY_SEARCH, false)
            searchQuery = it.getString(KEY_QUERY).orEmpty()
        }
    }

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        val context = requireContext()
        val initial = settings.snapshot.value.readingTheme
        theme = initial
        background = initial.backgroundArgb
        foreground = initial.foregroundArgb
        return ReaderRoot(context).also {
            root = it
            it.setBackgroundColor(background)
        }
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        val manager = requireContext().getSystemService(AccessibilityManager::class.java)
        touchExploration = manager?.isTouchExplorationEnabled == true
        manager?.addTouchExplorationStateChangeListener(touchListener)
        requireActivity().onBackPressedDispatcher.addCallback(viewLifecycleOwner, back)

        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                viewModel.state.collect(::render)
            }
        }
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                settings.snapshot.collect { snapshot ->
                    // A released drag's commit has landed; the stored value
                    // takes over from the preview.
                    if (brightnessPreview == snapshot.brightness) brightnessPreview = null
                    applyTheme(snapshot.readingTheme)
                    stage?.updateVeil()
                }
            }
        }
        // A setting that changes the layout reflows the open book; the first
        // value is the one the session opened with.
        viewLifecycleOwner.lifecycleScope.launch {
            settings.snapshot
                .map { listOf(it.textSizeStep, it.rawReadingFont, it.readingBold, it.lineSpacing, it.letterSpacing, it.wordSpacing, it.readingMargins) }
                .distinctUntilChanged()
                .drop(1)
                .collect { stage?.requestRelayout() }
        }
        // The faces are built off the main thread; a page that drew before
        // they landed is repainted here rather than staying blank.
        viewLifecycleOwner.lifecycleScope.launch {
            ReaderFontStore.revision.collect { if (it > 0) stage?.host?.canvas?.redrawPages() }
        }
    }

    override fun onStart() {
        super.onStart()
        if (stage != null) setReaderVisible(true)
    }

    override fun onStop() {
        setReaderVisible(false)
        super.onStop()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        stage?.search?.let { searchQuery = it.currentQuery }
        outState.putBoolean(KEY_CHROME, chromeVisible)
        outState.putBoolean(KEY_MENU, menuOpen)
        outState.putBoolean(KEY_SEARCH, searchOpen)
        outState.putString(KEY_QUERY, searchQuery)
    }

    override fun onDestroyView() {
        requireContext().getSystemService(AccessibilityManager::class.java)
            ?.removeTouchExplorationStateChangeListener(touchListener)
        themeFade?.cancel()
        stage?.dispose()
        stage = null
        root = null
        viewport = null
        super.onDestroyView()
    }

    /**
     * Fading the reader would composite the whole page through an animated
     * alpha layer every frame, so its push and pop slide without the fade.
     * The pop rides the system back gesture, which commits mid-slide; the
     * sharp page curve would play the remainder in a blink, so leaving a
     * book takes the slow duration on the quiet curve instead.
     */
    override fun navAnimator(key: Int, view: View): Animator? {
        val width = view.resources.displayMetrics.widthPixels.toFloat()
        return when (key) {
            R.id.nav_push_enter -> slide(view, width, 0f, fadeIn = null)
            R.id.nav_pop_exit -> slide(
                view, 0f, width, fadeIn = null,
                duration = InkMotion.durSlow.toLong(),
                easing = InkEasing.quiet,
            )
            else -> null
        }
    }

    // region state

    private fun render(state: ReaderViewModel.UiState) {
        val root = root ?: return
        val book = (state as? ReaderViewModel.UiState.Ready)?.book
        if (book != null && stage?.book === book) return
        stage?.dispose()
        stage = null
        root.content.removeAllViews()
        when (state) {
            ReaderViewModel.UiState.Opening -> Unit
            ReaderViewModel.UiState.Failed -> showFailure(getString(R.string.reader_open_failed)) {
                viewport?.let { viewModel.open(it, userRetry = true) }
            }
            ReaderViewModel.UiState.FixedLayoutUnsupported -> showFailure(getString(R.string.reader_fixed_layout_unsupported), null)
            ReaderViewModel.UiState.NoReadableContent -> showFailure(getString(R.string.reader_book_empty), null)
            is ReaderViewModel.UiState.Ready -> {
                stage = Stage(requireContext(), state.book).also { root.content.addView(it.view, FrameLayout.LayoutParams(MATCH, MATCH)) }
                if (lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) setReaderVisible(true)
            }
        }
        if (state !is ReaderViewModel.UiState.Ready) {
            setReaderVisible(false)
            root.content.addView(ReaderGlassButton(root.context, R.drawable.ic_arrow_back, getString(R.string.a11y_back)).apply {
                setOnClickListener { navigator.pop() }
            }, FrameLayout.LayoutParams(WRAP, WRAP, Gravity.TOP or Gravity.START).apply {
                marginStart = dp(16)
                topMargin = root.insets.statusTop + dp(6)
            })
        }
        updateBackCallback()
    }

    private fun showFailure(message: String, onRetry: (() -> Unit)?) {
        val root = root ?: return
        root.content.addView(
            readerOpenFailed(root.context, message, foreground, onRetry),
            FrameLayout.LayoutParams(MATCH, WRAP, Gravity.CENTER),
        )
    }

    private fun setReaderVisible(visible: Boolean) {
        if (visible == readerVisible) return
        readerVisible = visible
        if (visible) viewModel.onReaderVisible() else viewModel.onReaderHidden()
    }

    private fun applyTheme(next: ReadingTheme) {
        if (next == theme) return
        theme = next
        stage?.host?.canvas?.palette = PagePalette.from(next)
        val fromBg = background
        val fromFg = foreground
        themeFade?.cancel()
        themeFade = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = InkMotion.durMed.toLong()
            interpolator = InkEasing.quiet
            val argb = ArgbEvaluator()
            addUpdateListener {
                val f = it.animatedFraction
                background = argb.evaluate(f, fromBg, next.backgroundArgb) as Int
                foreground = argb.evaluate(f, fromFg, next.foregroundArgb) as Int
                root?.setBackgroundColor(background)
                stage?.paintForeground()
            }
            start()
        }
    }

    /** The surface's measured size, not any WindowManager metric: the
     *  activity can be a split-screen or freeform pane much smaller than the
     *  display. */
    private fun onViewport(next: Viewport) {
        if (next == viewport) return
        viewport = next
        viewModel.open(next)
        // The session outlives the view, so compare against the viewport it
        // actually laid out for; this also catches split-screen divider
        // drags that resize the pane without recreating the activity.
        if (stage != null && viewModel.needsViewportRelayout(next)) stage?.requestRelayout()
    }

    private fun updateBackCallback() {
        back.isEnabled = stage != null && (searchOpen || menuOpen)
    }

    private val keysSuppressed: Boolean
        get() = searchOpen ||
            childFragmentManager.findFragmentByTag(ThemeTypeSheetFragment.TAG) != null ||
            childFragmentManager.findFragmentByTag(ContentsSheetFragment.TAG) != null

    // endregion

    // region chrome

    internal fun setChrome(visible: Boolean) {
        chromeVisible = visible
        stage?.syncChrome()
    }

    private fun setMenu(open: Boolean) {
        menuOpen = open
        stage?.syncChrome()
        updateBackCallback()
    }

    private fun openSearch() {
        menuOpen = false
        searchOpen = true
        stage?.syncChrome()
        stage?.showSearch(searchQuery)
        updateBackCallback()
    }

    private fun closeSearch() {
        stage?.search?.let {
            searchQuery = it.currentQuery
            it.dismissKeyboard()
        }
        searchOpen = false
        chromeVisible = true
        stage?.hideSearch()
        stage?.syncChrome()
        updateBackCallback()
    }

    // endregion

    // region sheets' hooks

    internal val readyBook: ReaderViewModel.ReaderBook? get() = stage?.book

    /** The face the page is actually read in right now; see [liveReadingFamily]. */
    internal fun liveFamily(): android.graphics.Typeface? {
        val stage = stage ?: return null
        return liveReadingFamily(stage.book.session, stage.host)
    }

    internal fun previewBrightness(value: Float?) {
        brightnessPreview = value
        stage?.updateVeil()
    }

    internal fun currentPositionSnapshot(): Pair<UInt?, UInt?> {
        val stage = stage ?: return null to null
        return readerPositionSnapshot(stage.book, stage.anchor)
    }

    internal fun jumpToChapter(chapter: Chapter) {
        val stage = stage ?: return
        runCatching { stage.book.session.resolveJump(chapter.href, linkToast = true) }
            .onSuccess { stage.attemptJump(it) }
            .onFailure { stage.notifyLinkFailed() }
    }

    // endregion

    /**
     * The reader's root: hands hardware page turns to the pager after its
     * children had their turn, and tracks the insets the bands derive from.
     */
    private inner class ReaderRoot(context: Context) : FrameLayout(context) {
        val content = FrameLayout(context)
        val insets = Insets()

        init {
            isFocusable = true
            isFocusableInTouchMode = true
            addView(content, LayoutParams(MATCH, MATCH))
            ViewCompat.setOnApplyWindowInsetsListener(this) { _, windowInsets ->
                val status = windowInsets.getInsets(WindowInsetsCompat.Type.statusBars()).top
                val cutout = windowInsets.getInsets(WindowInsetsCompat.Type.displayCutout()).top
                val nav = windowInsets.getInsets(WindowInsetsCompat.Type.navigationBars()).bottom
                if (insets.update(status, cutout, nav)) {
                    stage?.relayoutBands()
                    measureViewport()
                }
                windowInsets
            }
        }

        override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
            super.onSizeChanged(w, h, oldw, oldh)
            measureViewport()
        }

        fun measureViewport() {
            if (width == 0 || height == 0) return
            val density = resources.displayMetrics.density
            val bandsDp = insets.contentTopDp + insets.contentBottomDp
            onViewport(
                Viewport(
                    width = (width / density).toDouble(),
                    height = (height / density - bandsDp).toDouble().coerceAtLeast(0.0),
                )
            )
        }

        override fun dispatchKeyEvent(event: KeyEvent): Boolean {
            if (super.dispatchKeyEvent(event)) return true
            val host = stage?.host ?: return false
            return !keysSuppressed && handleReaderKey(event, host)
        }

        inner class Insets {
            var statusTop = 0
                private set
            var navBottom = 0
                private set
            var contentTopDp = 0f
                private set
            var contentBottomDp = 0f
                private set

            fun update(status: Int, cutout: Int, nav: Int): Boolean {
                val density = resources.displayMetrics.density
                val tablet = resources.configuration.smallestScreenWidthDp >= 600
                val top = ReaderMetrics.contentTop(maxOf(status, cutout) / density, tablet)
                val bottom = ReaderMetrics.contentBottom(nav / density, tablet)
                val changed = status != statusTop || nav != navBottom || top != contentTopDp || bottom != contentBottomDp
                statusTop = status
                navBottom = nav
                contentTopDp = top
                contentBottomDp = bottom
                return changed
            }

            init {
                update(0, 0, 0)
            }
        }
    }

    /**
     * One book's engine view stack and chrome, plus the state that only
     * means something to this view: the displayed anchor, a parked jump,
     * and which chapters already showed their truncation notice.
     */
    private inner class Stage(context: Context, val book: ReaderViewModel.ReaderBook) {
        val view = FrameLayout(context)
        var host: EngineHost? = null
            private set
        var search: ReaderSearchPanel? = null
            private set
        var anchor: Coordinate? = null
            private set

        private var pendingJump: PendingJump? = null
        private val notedTruncated = HashSet<UInt>()
        private var events: Job? = null
        private var toastJob: Job? = null

        /** Set when the view goes; callbacks from work that outlives it
         *  (a queued bookmark write) must not touch it. */
        private var disposed = false

        private val pager: ReaderPagerLayout
        private val veil = View(context)
        private val footer = TextView(context).apply { textStyle(InkText.caption) }
        private val backButton = ReaderGlassButton(context, R.drawable.ic_arrow_back, getString(R.string.a11y_back))
        private val moreButton = ReaderGlassButton(context, R.drawable.ic_more_horiz, getString(R.string.a11y_reading_menu))
        private val contentsPill = ReaderMenuPill(context, R.drawable.ic_list)
        // The column carries a shadow-sized inset of its own: the pills'
        // shadows spill past their bounds, and a column cut at the pill
        // edges would clip them to hard rectangles.
        private val menu = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.END
            clipChildren = false
            clipToPadding = false
            dp(MENU_INSET).let { setPadding(it, it, it, it) }
        }
        private val toast = InkToast(context)

        init {
            val snapshot = settings.snapshot.value
            val canvas = EnginePageCanvas(context).apply { palette = PagePalette.from(snapshot.readingTheme) }
            val surface = EnginePagerSurface(book.session, canvas).apply { spineCount = book.spineCount }
            val selection = ReaderSelectionController(book.session, canvas, surface) { settings.snapshot.value.haptics }
            pager = ReaderPagerLayout(context).apply {
                addView(canvas, ViewGroup.LayoutParams(MATCH, MATCH))
                bind(surface)
            }
            val engine = EngineHost(pager, canvas, surface, selection)
            surface.onPageSettled = { spineIdx, pageIdx ->
                selection.clear()
                // A settled page supersedes any parked navigation; a
                // presenting jump re-parks itself right after this.
                pendingJump = null
                viewModel.onPageSettled(spineIdx, pageIdx)
                anchor = runCatching { Coordinate(spineIdx, book.session.pageCharRange(spineIdx, pageIdx).start) }.getOrNull()
                if (!touchExploration) {
                    chromeVisible = false
                    menuOpen = false
                }
                syncChrome()
                updateBackCallback()
            }
            canvas.onPageDrawn = { spineIdx, pageIdx ->
                if (surface.spineIdx == spineIdx && surface.pageIdx == pageIdx) {
                    viewModel.onCurrentPageDrawn()
                    // An open Customize preview follows the face the page
                    // now reads in.
                    (childFragmentManager.findFragmentByTag(ThemeTypeSheetFragment.TAG) as? ThemeTypeSheetFragment)
                        ?.refreshLiveFace()
                }
            }
            canvas.onLinkActivated = { spineIdx, pageIdx, x, y ->
                handleLinkActivation(book, engine, spineIdx, pageIdx, x, y, ::notifyLinkFailed, ::attemptJump)
            }
            canvas.onPageTap = { _, _, x, y ->
                handleCanvasPoint(book, engine, x, y, ::notifyLinkFailed, ::attemptJump) {
                    menuOpen = false
                    chromeVisible = !chromeVisible
                    syncChrome()
                    updateBackCallback()
                }
            }
            pager.onTurnGesture = {
                if (!touchExploration) {
                    chromeVisible = false
                    menuOpen = false
                    syncChrome()
                    updateBackCallback()
                }
            }
            pager.onBoundaryTurnPending = { sign ->
                // A programmatic turn met a chapter still laying out: park it
                // as a jump and finish it on that chapter's layout event
                // (backward waits for complete geometry).
                val forward = (sign > 0) != surface.isRightToLeft
                val target = surface.spineIdx.toLong() + if (forward) 1 else -1
                if (target in 0 until book.spineCount.toLong()) {
                    attemptJump(
                        PendingJump(
                            coordinate = Coordinate(target.toUInt(), if (forward) 0uL else ULong.MAX_VALUE),
                            toChapterEnd = !forward,
                            showChrome = false,
                        )
                    )
                }
            }
            ViewCompat.replaceAccessibilityAction(
                pager, AccessibilityActionCompat.ACTION_CLICK, getString(R.string.a11y_toggle_reader_controls),
            ) { _, _ ->
                setChrome(!chromeVisible)
                true
            }
            ViewCompat.addAccessibilityAction(pager, getString(R.string.a11y_next_page)) { _, _ -> pager.turnForward() }
            ViewCompat.addAccessibilityAction(pager, getString(R.string.a11y_previous_page)) { _, _ -> pager.turnBackward() }
            host = engine

            view.addView(pager, FrameLayout.LayoutParams(MATCH, MATCH))
            view.addView(veil, FrameLayout.LayoutParams(MATCH, MATCH))
            buildChrome(context)
            relayoutBands()
            updateVeil()
            paintForeground()
            syncChrome(animate = false)
            if (searchOpen) showSearch(searchQuery)
            start(engine)
        }

        private fun buildChrome(context: Context) {
            view.addView(footer, FrameLayout.LayoutParams(WRAP, WRAP, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL))
            backButton.setOnClickListener {
                host?.selection?.clear()
                navigator.pop()
            }
            view.addView(backButton, FrameLayout.LayoutParams(WRAP, WRAP, Gravity.TOP or Gravity.START))

            contentsPill.setOnClickListener {
                setMenu(false)
                ContentsSheetFragment().show(childFragmentManager, ContentsSheetFragment.TAG)
            }
            val themePill = ReaderMenuPill(context, R.drawable.ic_format_size).apply {
                label.text = getString(R.string.reader_menu_theme_type)
                setOnClickListener {
                    setMenu(false)
                    ThemeTypeSheetFragment().show(childFragmentManager, ThemeTypeSheetFragment.TAG)
                }
            }
            menu.addView(contentsPill, LinearLayout.LayoutParams(WRAP, WRAP))
            menu.addView(themePill, LinearLayout.LayoutParams(WRAP, WRAP).apply { topMargin = dp(10) })
            menu.addView(LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                clipChildren = false
                addView(ReaderGlassButton(context, R.drawable.ic_search, getString(R.string.a11y_search_book)).apply {
                    setOnClickListener { openSearch() }
                })
                addView(
                    ReaderGlassButton(context, R.drawable.ic_bookmark, getString(R.string.a11y_place_bookmark)).apply {
                        setOnClickListener { placeBookmark() }
                    },
                    LinearLayout.LayoutParams(WRAP, WRAP).apply { marginStart = dp(10) },
                )
            }, LinearLayout.LayoutParams(WRAP, WRAP).apply { topMargin = dp(10) })
            view.addView(menu, FrameLayout.LayoutParams(WRAP, WRAP, Gravity.BOTTOM or Gravity.END))

            moreButton.setOnClickListener { setMenu(!menuOpen) }
            view.addView(moreButton, FrameLayout.LayoutParams(WRAP, WRAP, Gravity.BOTTOM or Gravity.END))
            toast.visibility = View.GONE
            view.addView(toast, FrameLayout.LayoutParams(WRAP, WRAP, Gravity.TOP or Gravity.CENTER_HORIZONTAL))
        }

        /** Places the page band and the chrome from the current insets. */
        fun relayoutBands() {
            val insets = root?.insets ?: return
            val density = view.resources.displayMetrics.density
            val top = (insets.contentTopDp * density).toInt()
            val bottom = (insets.contentBottomDp * density).toInt()
            (pager.layoutParams as FrameLayout.LayoutParams).apply {
                topMargin = top
                bottomMargin = bottom
            }
            (footer.layoutParams as FrameLayout.LayoutParams).bottomMargin =
                insets.navBottom + (ReaderMetrics.FOOTER_LIFT * density).toInt()
            (backButton.layoutParams as FrameLayout.LayoutParams).apply {
                marginStart = view.dp(16)
                topMargin = insets.statusTop + view.dp(6)
            }
            (menu.layoutParams as FrameLayout.LayoutParams).apply {
                marginEnd = view.dp(16 - MENU_INSET)
                bottomMargin = bottom + view.dp(58 - MENU_INSET)
            }
            (moreButton.layoutParams as FrameLayout.LayoutParams).apply {
                marginEnd = view.dp(16)
                bottomMargin = bottom
            }
            (toast.layoutParams as FrameLayout.LayoutParams).topMargin = insets.statusTop + view.dp(56)
            view.requestLayout()
        }

        fun paintForeground() {
            footer.setTextColor(withAlpha(foreground, 0.55f))
        }

        fun updateVeil() {
            val brightness = brightnessPreview ?: settings.snapshot.value.brightness
            val alpha = (AppSettings.DEFAULT_BRIGHTNESS - brightness).coerceAtLeast(0f) / 1.7f
            veil.setBackgroundColor(withAlpha(0xFF0A0907.toInt(), alpha))
            veil.visibility = if (alpha > 0f) View.VISIBLE else View.GONE
        }

        /**
         * Shows or hides the chrome to match the fragment's state. The
         * position reads (one positionOf, one positionCount) happen only for
         * a visible consumer, so a page turn with the chrome away crosses
         * the FFI zero times here.
         */
        fun syncChrome(animate: Boolean = true) {
            val showFooter = chromeVisible
            val showButtons = chromeVisible && !searchOpen
            if (showFooter || menuOpen) {
                val (position, count) = readerPositionSnapshot(book, anchor)
                if (showFooter) footer.text = readerPageInfo(footer.context, book, position, count)
                if (menuOpen) {
                    contentsPill.label.text = getString(R.string.reader_menu_contents, readerPercent(book, position, count))
                }
            }
            moreButton.setIcon(
                if (menuOpen) R.drawable.ic_close else R.drawable.ic_more_horiz,
                getString(if (menuOpen) R.string.a11y_close_reading_menu else R.string.a11y_reading_menu),
            )
            footer.fade(showFooter, animate)
            backButton.fade(showButtons, animate)
            moreButton.fade(showButtons, animate)
            menu.fade(menuOpen, animate, slide = true)
            // The reader itself takes the keys whenever nothing else holds
            // them.
            if (!searchOpen) root?.requestFocus()
        }

        fun showSearch(query: String) {
            if (search != null) return
            val panel = ReaderSearchPanel(
                view.context,
                viewLifecycleOwner.lifecycleScope,
                search = { viewModel.search(it) },
                onSelect = { hit ->
                    hit.charOffset?.let { offset ->
                        attemptJump(PendingJump(Coordinate(hit.spineIdx, offset), matchLength = hit.matchLength))
                    }
                    closeSearch()
                },
                onClose = { closeSearch() },
            )
            search = panel
            view.addView(panel, FrameLayout.LayoutParams(MATCH, MATCH))
            ViewCompat.requestApplyInsets(panel)
            panel.open(query)
        }

        fun hideSearch() {
            search?.let { view.removeView(it) }
            search = null
        }

        private fun placeBookmark() {
            val coordinate = anchor ?: viewModel.currentCoordinate()
            if (coordinate == null) {
                showToast(ReaderToast.LinkFailed)
                return
            }
            val count = book.session.positionCount().coerceAtLeast(1u)
            val progression = book.session.positionOf(coordinate).toDouble() / count.toDouble()
            // The write is queued behind other core writes and may land after
            // the view is gone; the bookmark still saves, the feedback skips.
            viewModel.addBookmark(coordinate, progression) {
                if (disposed) return@addBookmark
                view.inkHaptic(HapticFeedbackConstants.CONFIRM)
                showToast(ReaderToast.BookmarkPlaced)
            }
        }

        fun notifyLinkFailed() = showToast(ReaderToast.LinkFailed)

        private fun showToast(message: ReaderToast) {
            if (disposed) return
            val placed = message == ReaderToast.BookmarkPlaced
            toast.show(
                getString(if (placed) R.string.reader_bookmark_placed else R.string.reader_link_failed),
                if (placed) R.drawable.ic_bookmark_filled else R.drawable.ic_link_off,
            )
            toastJob?.cancel()
            toast.fade(true, animate = true)
            toastJob = viewLifecycleOwner.lifecycleScope.launch {
                delay(1800)
                toast.fade(false, animate = true)
            }
        }

        fun requestRelayout() {
            val live = host ?: return
            val size = viewport ?: return
            live.selection.clear()
            live.layout.cancelInteraction()
            viewModel.requestAppearanceUpdate(viewModel.settingsFor(settings.snapshot.value), size)
        }

        private fun start(engine: EngineHost) {
            events = viewLifecycleOwner.lifecycleScope.launch {
                if (viewModel.consumeInitialHrefFailure()) notifyLinkFailed()
                // The canvas must be measured before anything is displayed:
                // a zero-width strip would anchor every page at slot 0 and
                // pin the pager unengageable (iOS guarantees this with
                // layoutIfNeeded before installing its canvas).
                engine.canvas.awaitSized()
                viewport?.let { if (viewModel.needsViewportRelayout(it)) requestRelayout() }
                viewModel.takeInitialLocation()?.let { display(it) }
                    ?: run {
                        if (anchor == null) {
                            // A rebuilt view over the retained session:
                            // restore the current place without stealing
                            // focus from the saved chrome state.
                            viewModel.currentCoordinate()?.let { attemptJump(PendingJump(it, showChrome = false)) }
                        }
                    }
                // An open-time fragment link lands on the chapter start above
                // and refines to its anchor when that chapter finishes laying
                // out.
                viewModel.takeInitialJump()?.let { attemptJump(it) }
                viewModel.layoutEvents.collect(::handleEvent)
            }
        }

        fun dispose() {
            disposed = true
            events?.cancel()
            toastJob?.cancel()
            host?.selection?.clear()
            host?.layout?.cancelInteraction()
            host = null
        }

        private fun display(location: PageLocation, showChrome: Boolean = true, searchMatch: PendingJump? = null) {
            val engine = host ?: return
            engine.selection.clear()
            engine.layout.cancelInteraction()
            val chromeWas = chromeVisible
            engine.surface.display(location.spineIdx, location.pageIdx)
            searchMatch?.matchLength?.let { length ->
                val rects = runCatching {
                    val pageRange = book.session.pageCharRange(location.spineIdx, location.pageIdx)
                    val matchEnd = if (ULong.MAX_VALUE - searchMatch.coordinate.charOffset < length) {
                        ULong.MAX_VALUE
                    } else {
                        searchMatch.coordinate.charOffset + length
                    }
                    val start = maxOf(searchMatch.coordinate.charOffset, pageRange.start)
                    val end = minOf(matchEnd, pageRange.end)
                    if (start < end) book.session.matchRects(location.spineIdx, start, end - start) else emptyList()
                }.getOrDefault(emptyList())
                engine.canvas.showSearchHighlight(rects)
            }
            anchor = runCatching {
                Coordinate(location.spineIdx, book.session.pageCharRange(location.spineIdx, location.pageIdx).start)
            }.getOrNull()
            pendingJump = null
            chromeVisible = if (showChrome) true else chromeWas
            syncChrome()
        }

        fun attemptJump(pending: PendingJump) {
            val engine = host ?: return
            engine.selection.clear()
            engine.layout.cancelInteraction()
            var jump = pending
            val spineIdx = jump.coordinate.spineIdx
            val target = jump.anchor
            if (target != null) {
                // The anchor map arrives with the complete chapter. `NotReady`
                // means "not yet", so park and let the chapter's readiness
                // event retry; only `AnchorNotFound` means the anchor is
                // missing.
                try {
                    jump = jump.copy(coordinate = book.session.locateHref(target.href, target.fragment), anchor = null)
                } catch (_: InkunaException.NotReady) {
                    pendingJump = jump
                    runCatching { book.session.chapter(spineIdx) }
                    return
                } catch (_: InkunaException) {
                    pendingJump = null
                    if (jump.linkToast) notifyLinkFailed()
                    return
                }
            }
            if (jump.toChapterEnd && !book.session.isReady(spineIdx)) {
                // A deferred backward turn lands on the last page, which only
                // complete geometry knows; `locate` would clamp to the
                // published prefix. Park it and schedule the chapter.
                pendingJump = jump
                runCatching { book.session.chapter(spineIdx) }
                return
            }
            try {
                // Read readiness BEFORE locating: a partially laid chapter
                // clamps `locate` to its published prefix, and readiness is
                // monotonic within a generation, so a pre-read decides
                // race-free whether the result can be a clamped page.
                // Checking after `locate` loses the jump when the chapter
                // completes in between: the clamped page shows, yet nothing
                // re-presents.
                val wasReady = runCatching { book.session.isReady(spineIdx) }.getOrDefault(false)
                display(book.session.locate(jump.coordinate), jump.showChrome, jump)
                // Keep a possibly-clamped jump parked so chapter completion
                // re-presents it exactly (a user page turn supersedes it via
                // onPageSettled).
                if (!wasReady) pendingJump = jump
                // The presentation's settle just re-derived the anchor from
                // the landed page's first character, a coordinate at or
                // before the jump's. Re-assert the jump's own coordinate:
                // re-deriving from page starts loses up to a page per layout
                // round trip, so each appearance-toggle pair would otherwise
                // ratchet the reader one page back until the chapter start.
                // Only a user page turn may re-derive the anchor.
                viewModel.restoreAnchor(jump.coordinate)
            } catch (_: InkunaException.NotReady) {
                pendingJump = jump
                runCatching { book.session.chapter(spineIdx) }
            } catch (_: InkunaException.AnchorNotFound) {
                pendingJump = null
                if (jump.linkToast) notifyLinkFailed()
            } catch (failure: InkunaException) {
                Log.w("InkunaReader", "jump to ${jump.coordinate} failed", failure)
                pendingJump = null
                if (jump.linkToast) notifyLinkFailed()
            }
        }

        private fun presentPending(spineIdx: UInt) {
            // Only an event for the parked spine may retry: anything else
            // would re-jump to the current page on every background chapter.
            val jump = pendingJump ?: return
            if (jump.coordinate.spineIdx != spineIdx) return
            attemptJump(jump)
        }

        private fun handleEvent(event: ReaderViewModel.LayoutEvent) {
            val engine = host ?: return
            when (event) {
                ReaderViewModel.LayoutEvent.Invalidated -> {
                    engine.selection.clear()
                    engine.layout.cancelInteraction()
                    // A jump still parked from the previous generation (a
                    // restore whose chapter never finished re-laying, a link
                    // waiting on layout) holds the reader's true destination;
                    // a live coordinate read here could be a page clamped to
                    // the old published prefix, and adopting it walks
                    // repeated appearance toggles back to the chapter start.
                    pendingJump = pendingJump?.copy(showChrome = false)
                        ?: viewModel.currentCoordinate()?.let { PendingJump(it, showChrome = false) }
                    engine.surface.layoutInvalidated(0uL)
                }
                is ReaderViewModel.LayoutEvent.FirstPage -> {
                    engine.surface.firstPageBecameReady(event.generation, event.spineIdx)
                    viewModel.onFirstPageReady(event.spineIdx)
                    presentPending(event.spineIdx)
                }
                is ReaderViewModel.LayoutEvent.Chapter -> {
                    engine.surface.chapterBecameReady(event.generation, event.spineIdx)
                    if (event.spineIdx !in notedTruncated &&
                        runCatching { book.session.chapter(event.spineIdx).truncated }.getOrDefault(false)
                    ) {
                        notedTruncated += event.spineIdx
                        engine.canvas.showTruncationNotice()
                    }
                    viewModel.onChapterReady(event.spineIdx)
                    presentPending(event.spineIdx)
                }
                is ReaderViewModel.LayoutEvent.Failed -> {
                    engine.surface.chapterFailed(event.generation, event.spineIdx)
                    val parked = pendingJump
                    val jumpSpine = parked?.coordinate?.spineIdx
                    val targetSpine = viewModel.currentCoordinate()?.spineIdx
                    if (jumpSpine == event.spineIdx) {
                        pendingJump = null
                        // Terminal for this jump: the chapter it waited on
                        // will never lay out, so say so once instead of
                        // parking forever.
                        if (parked.linkToast) notifyLinkFailed()
                    }
                    if (jumpSpine == event.spineIdx || targetSpine == event.spineIdx || anchor?.spineIdx == event.spineIdx) {
                        // The placeholder presentation is a hard re-position;
                        // a page turn still in flight would keep writing
                        // strip offsets over it.
                        engine.selection.clear()
                        engine.layout.cancelInteraction()
                        engine.surface.display(event.spineIdx, 0u)
                    }
                }
            }
        }
    }

    companion object {
        private const val ARG_PUBLICATION = "publicationId"
        private const val ARG_CHAPTER = "chapter"
        private const val KEY_CHROME = "reader.chrome"
        private const val KEY_MENU = "reader.menu"
        private const val KEY_SEARCH = "reader.search"
        private const val KEY_QUERY = "reader.query"
        private const val MENU_INSET = 16

        fun newInstance(publicationId: String, chapterHref: String?) = ReaderFragment().apply {
            arguments = bundleOf(ARG_PUBLICATION to publicationId, ARG_CHAPTER to chapterHref)
        }
    }
}

/** Fades a chrome element in or out; hidden chrome leaves the
 *  accessibility tree and stops taking touches. */
private fun View.fade(visible: Boolean, animate: Boolean, slide: Boolean = false) {
    val shown = visibility == View.VISIBLE && alpha > 0f && tag != FADING_OUT
    if (visible == shown && !(visible && tag == FADING_OUT)) return
    animate().cancel()
    if (!animate) {
        alpha = if (visible) 1f else 0f
        translationY = 0f
        visibility = if (visible) View.VISIBLE else View.GONE
        tag = null
        return
    }
    val offset = if (slide) (if (height > 0) height else dp(120)) / 10f else 0f
    if (visible) {
        tag = null
        if (visibility != View.VISIBLE) {
            alpha = 0f
            translationY = offset
            visibility = View.VISIBLE
        }
        animate().alpha(1f).translationY(0f).setDuration(240).setInterpolator(InkEasing.quiet).withEndAction(null).start()
    } else {
        tag = FADING_OUT
        animate().alpha(0f).translationY(offset).setDuration(240).setInterpolator(InkEasing.quiet).withEndAction {
            visibility = View.GONE
            tag = null
        }.start()
    }
}

private const val FADING_OUT = "fadingOut"
