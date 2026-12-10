package app.inkuna.android.ui.widget

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.Typeface
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.text.TextUtils
import android.view.View
import app.inkuna.android.ui.theme.bindPalette
import app.inkuna.android.ui.view.dp
import app.inkuna.android.ui.view.dpF
import app.inkuna.android.ui.view.inkShadow
import app.inkuna.android.ui.view.roundedOutline
import kotlinx.coroutines.Job
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * A book cover: the core-extracted art when the book ships with any, faded
 * in over a typographic title/author placeholder on a seeded palette that
 * stands while the art decodes and for books without. Covers stay
 * rectangular (radius xs): books are not app icons.
 *
 * Drawn by hand in one view: a cover appears dozens of times in a
 * scrolling list, and the text layouts are built only when the size or the
 * book changes, never per frame. Height is always 1.5x the width. Silent to
 * accessibility: the row or screen around a cover repeats its title.
 */
class BookCoverView(context: Context) : View(context) {

    private var title = ""
    private var author = ""
    private var seed = 0
    private var coverPath: String? = null

    private var art: Bitmap? = null
    private var artAlpha = 255
    private var loading: Job? = null
    private var fade: ValueAnimator? = null

    private val titlePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.create(Typeface.SERIF, 500, false)
    }
    private val authorPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.create(Typeface.SANS_SERIF, 400, false)
    }
    private val artPaint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val artSource = Rect()
    private val artDest = Rect()

    private var titleLayout: StaticLayout? = null
    private var authorLayout: StaticLayout? = null
    private var pad = 0f
    private var background = 0

    init {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        roundedOutline(dpF(4f))
        bindPalette { inkShadow(4f, it) }
    }

    fun bind(title: String, author: String, seed: Int, coverPath: String?) {
        val bookChanged = title != this.title || author != this.author || seed != this.seed
        val artChanged = coverPath != this.coverPath
        this.title = title
        this.author = author
        this.seed = seed
        this.coverPath = coverPath
        if (bookChanged) {
            val (bg, fg) = PALETTES[seed.mod(PALETTES.size)]
            background = bg
            titlePaint.color = fg
            authorPaint.color = (fg and 0x00FFFFFF) or (0xCC shl 24)
            titleLayout = null
            authorLayout = null
            invalidate()
        }
        if (artChanged || (art == null && loading == null)) loadArt()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val width = MeasureSpec.getSize(widthMeasureSpec)
        setMeasuredDimension(width, (width * 1.5f).roundToInt())
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        titleLayout = null
        authorLayout = null
        if (w != oldw) loadArt()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (art == null && loading == null) loadArt()
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        loading?.cancel()
        loading = null
        fade?.cancel()
    }

    private fun loadArt() {
        loading?.cancel()
        loading = null
        fade?.cancel()
        val path = coverPath
        val width = width
        if (path == null || width == 0) {
            art = null
            invalidate()
            return
        }
        // A cover decoded before is drawn on this very frame, no fade.
        CoverLoader.cached(path, width)?.let {
            art = it
            artAlpha = 255
            invalidate()
            return
        }
        art = null
        invalidate()
        if (!isAttachedToWindow) return
        loading = CoverLoader.load(path, width) { bitmap ->
            loading = null
            if (bitmap == null || path != coverPath) return@load
            art = bitmap
            fade = ValueAnimator.ofInt(0, 255).apply {
                duration = FADE_MS
                addUpdateListener {
                    artAlpha = it.animatedValue as Int
                    invalidate()
                }
                start()
            }
        }
    }

    private fun buildLayouts() {
        val w = width
        if (w < dp(48)) return // below ~48dp the lettering is overflow noise
        val density = resources.displayMetrics.density
        // Cover lettering is artwork inside a fixed-dp tile, not content: it
        // is sized off density, never font scale, so it cannot outgrow the
        // tile, and it is bounded so long titles ellipsize.
        pad = max(dpF(8f), w * 0.1f)
        val inner = (w - 2 * pad).toInt().coerceAtLeast(1)
        val titleSize = max(11f * density, w * 0.13f)
        titlePaint.textSize = titleSize
        val natural = titlePaint.getFontMetricsInt(null)
        titleLayout = StaticLayout.Builder.obtain(title, 0, title.length, titlePaint, inner)
            .setMaxLines(3)
            .setEllipsize(TextUtils.TruncateAt.END)
            .setIncludePad(false)
            .setLineSpacing(titleSize * 1.25f - natural, 1f)
            .setAlignment(Layout.Alignment.ALIGN_NORMAL)
            .build()
        authorPaint.textSize = max(8f * density, w * 0.085f)
        authorLayout = StaticLayout.Builder.obtain(author, 0, author.length, authorPaint, inner)
            .setMaxLines(1)
            .setEllipsize(TextUtils.TruncateAt.END)
            .setIncludePad(false)
            .build()
    }

    override fun onDraw(canvas: Canvas) {
        canvas.drawColor(background)
        val bitmap = art
        if (bitmap == null || artAlpha < 255) {
            if (titleLayout == null) buildLayouts()
            titleLayout?.let {
                canvas.save()
                canvas.translate(pad, pad)
                it.draw(canvas)
                canvas.restore()
            }
            authorLayout?.let {
                canvas.save()
                canvas.translate(pad, height - pad - it.height)
                it.draw(canvas)
                canvas.restore()
            }
        }
        if (bitmap != null) {
            // Center-crop into the 2:3 tile.
            val scale = max(width / bitmap.width.toFloat(), height / bitmap.height.toFloat())
            val sw = (width / scale).roundToInt()
            val sh = (height / scale).roundToInt()
            val sx = (bitmap.width - sw) / 2
            val sy = (bitmap.height - sh) / 2
            artSource.set(sx, sy, sx + sw, sy + sh)
            artDest.set(0, 0, width, height)
            artPaint.alpha = artAlpha
            canvas.drawBitmap(bitmap, artSource, artDest, artPaint)
        }
    }

    private companion object {
        const val FADE_MS = 220L

        /** Placeholder cover palettes from the design system's BookCover. */
        val PALETTES = listOf(
            0xFF2E3440.toInt() to 0xFFD8DEE9.toInt(),
            0xFF4A3B2A.toInt() to 0xFFEFE7D9.toInt(),
            0xFF5C3A38.toInt() to 0xFFF2E4DC.toInt(),
            0xFF33463C.toInt() to 0xFFE4EDE6.toInt(),
            0xFF3A3A55.toInt() to 0xFFE4E4F0.toInt(),
            0xFF6B5537.toInt() to 0xFFF6EDD9.toInt(),
        )
    }
}
