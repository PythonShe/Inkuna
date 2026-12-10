package app.inkuna.android.ui.widget

import android.app.Dialog
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.drawable.Drawable
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import app.inkuna.android.R
import app.inkuna.android.ui.theme.InkPalette
import app.inkuna.android.ui.theme.InkThemeController
import app.inkuna.android.ui.theme.bindPalette
import app.inkuna.android.ui.view.MATCH
import app.inkuna.android.ui.view.WRAP
import app.inkuna.android.ui.view.dp
import app.inkuna.android.ui.view.dpF
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.bottomsheet.BottomSheetDialogFragment
import com.google.android.material.bottomsheet.BottomSheetDragHandleView
import com.google.android.material.shape.MaterialShapeDrawable
import com.google.android.material.shape.ShapeAppearanceModel

/**
 * The app's modal sheet: opens fully expanded (no half-height resting
 * state), 16dp top corners on the app ground, the Material drag handle, and
 * content padded clear of the navigation bar. Subclasses supply
 * [createContent]; [dismiss] runs the sheet's own slide-away, so an
 * explicit close glides like a drag-dismiss instead of snapping.
 */
abstract class InkSheetFragment : BottomSheetDialogFragment() {

    /** onStart runs on every return to the foreground; the cap's layout
     *  listener is installed once per dialog. */
    private var heightCapped = false

    protected abstract fun createContent(context: Context, savedInstanceState: Bundle?): View

    /** The sheet's ground; the app ground unless a sheet sits on cards. */
    protected open fun sheetFill(palette: InkPalette): Int = palette.bgApp

    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog =
        (super.onCreateDialog(savedInstanceState) as BottomSheetDialog).apply {
            behavior.skipCollapsed = true
            behavior.state = BottomSheetBehavior.STATE_EXPANDED
            // The window dim stands in for the palette's scrim: both are a
            // near-black wash, 40% by day and 55% by night.
            window?.setDimAmount(if (InkThemeController.isNight) 0.55f else 0.40f)
        }

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        val context = requireContext()
        val content = createContent(context, savedInstanceState)
        val column = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            addView(BottomSheetDragHandleView(context), LinearLayout.LayoutParams(MATCH, WRAP))
            addView(content, LinearLayout.LayoutParams(MATCH, WRAP))
        }
        val bottom = content.paddingBottom
        ViewCompat.setOnApplyWindowInsetsListener(content) { view, insets ->
            val nav = insets.getInsets(WindowInsetsCompat.Type.navigationBars())
            view.setPadding(view.paddingLeft, view.paddingTop, view.paddingRight, bottom + nav.bottom)
            insets
        }
        return column
    }

    override fun onStart() {
        super.onStart()
        val sheet = (dialog as? BottomSheetDialog)
            ?.findViewById<FrameLayout>(com.google.android.material.R.id.design_bottom_sheet) ?: return
        val shape = MaterialShapeDrawable(
            ShapeAppearanceModel.builder()
                .setTopLeftCornerSize(sheet.dpF(16f))
                .setTopRightCornerSize(sheet.dpF(16f))
                .build()
        )
        sheet.background = shape
        // Tinted rather than filled: BottomSheetBehavior may swap in its own
        // shape drawable on layout, and the tint reaches whichever is there.
        sheet.bindPalette { sheet.backgroundTintList = ColorStateList.valueOf(sheetFill(it)) }
        // The sheet's window draws its own system bars; their icons follow
        // the palette like the activity's do.
        val window = dialog?.window
        if (window != null) {
            window.decorView.bindPalette {
                window.setDimAmount(if (it.isNight) 0.55f else 0.40f)
                WindowCompat.getInsetsController(window, window.decorView).apply {
                    isAppearanceLightStatusBars = !it.isNight
                    isAppearanceLightNavigationBars = !it.isNight
                }
            }
        }
        // A tall sheet stops under the status bar, as the platform's modal
        // sheets do, rather than running its rounded top beneath the clock.
        val behavior = BottomSheetBehavior.from(sheet)
        (sheet.parent as? View)?.takeIf { !heightCapped }?.let { parent ->
            heightCapped = true
            fun cap() {
                val status = ViewCompat.getRootWindowInsets(parent)
                    ?.getInsets(WindowInsetsCompat.Type.statusBars() or WindowInsetsCompat.Type.displayCutout())?.top ?: 0
                if (parent.height > 0) behavior.maxHeight = parent.height - status
            }
            cap()
            parent.addOnLayoutChangeListener { _, _, top, _, bottom, _, oldTop, _, oldBottom ->
                if (bottom - top != oldBottom - oldTop) cap()
            }
        }
        // A sheet taller than the screen still opens at its top.
        behavior.state = BottomSheetBehavior.STATE_EXPANDED
    }

    override fun onDestroyView() {
        heightCapped = false
        super.onDestroyView()
    }

    /** Slides the sheet away, then dismisses. */
    fun close() {
        val sheet = (dialog as? BottomSheetDialog) ?: return dismiss()
        sheet.behavior.state = BottomSheetBehavior.STATE_HIDDEN
    }
}

/** A sheet's close control: an 18dp cross on a 32dp recessed disc, 48dp
 *  to the touch. The same disc carries a sheet page's back arrow. */
@android.annotation.SuppressLint("ViewConstructor")
class SheetCloseButton(
    context: Context,
    @DrawableRes iconRes: Int = R.drawable.ic_close,
    @StringRes label: Int = R.string.a11y_close,
) : View(context) {
    private val disc = Paint(Paint.ANTI_ALIAS_FLAG)
    private val icon: Drawable = ContextCompat.getDrawable(context, iconRes)!!.mutate().apply { isAutoMirrored = true }

    init {
        isClickable = true
        isFocusable = true
        contentDescription = context.getString(label)
        foreground = android.graphics.drawable.RippleDrawable(
            ColorStateList.valueOf(0x1F000000), null, null,
        ).apply { radius = dp(16) }
        bindPalette {
            disc.color = it.bgRecessed
            icon.setTint(it.textSecondary)
            invalidate()
        }
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) =
        setMeasuredDimension(dp(48), dp(48))

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        val half = dp(9)
        icon.setBounds(w / 2 - half, h / 2 - half, w / 2 + half, h / 2 + half)
        icon.layoutDirection = layoutDirection
    }

    override fun onDraw(canvas: Canvas) {
        canvas.drawCircle(width / 2f, height / 2f, dpF(16f), disc)
        icon.draw(canvas)
    }

    override fun getAccessibilityClassName(): CharSequence = Button::class.java.name
}
