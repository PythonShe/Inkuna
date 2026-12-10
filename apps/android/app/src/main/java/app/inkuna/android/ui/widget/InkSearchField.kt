package app.inkuna.android.ui.widget

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.InputType
import android.view.Gravity
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import androidx.core.widget.doAfterTextChanged
import app.inkuna.android.R
import app.inkuna.android.ui.theme.InkText
import app.inkuna.android.ui.theme.bindPalette
import app.inkuna.android.ui.theme.textStyle
import app.inkuna.android.ui.view.PILL_RADIUS
import app.inkuna.android.ui.view.WRAP
import app.inkuna.android.ui.view.dp
import app.inkuna.android.ui.view.roundedFill

/** Recessed pill search field. Filtering is live; see [onQuery]. */
class InkSearchField(context: Context) : LinearLayout(context) {

    var onQuery: ((String) -> Unit)? = null

    private val cursor = GradientDrawable().apply { setSize(dp(2), 0) }
    private val fill = roundedFill(0, PILL_RADIUS)
    private val icon = ImageView(context).apply {
        setImageResource(R.drawable.ic_search)
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    val input: EditText = EditText(context).apply {
        textStyle(InkText.ui)
        typeface = Typeface.create(Typeface.SANS_SERIF, 400, false)
        background = null
        setPadding(0, 0, 0, 0)
        isSingleLine = true
        maxLines = 1
        inputType = InputType.TYPE_CLASS_TEXT
        // Filtering is live, so the Search key has nothing to submit, but it
        // must still put the keyboard away rather than sit inert.
        imeOptions = EditorInfo.IME_ACTION_SEARCH
        setOnEditorActionListener { _, action, _ ->
            if (action == EditorInfo.IME_ACTION_SEARCH) {
                dismissKeyboard()
                true
            } else {
                false
            }
        }
        textCursorDrawable = cursor
        doAfterTextChanged { onQuery?.invoke(it?.toString().orEmpty()) }
    }

    init {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        background = fill
        setPadding(dp(16), dp(12), dp(16), dp(12))
        addView(icon, LayoutParams(dp(19), dp(19)).apply { marginEnd = dp(10) })
        addView(input, LayoutParams(0, WRAP, 1f))
        bindPalette { ink ->
            fill.setColor(ink.bgRecessed)
            icon.imageTintList = ColorStateList.valueOf(ink.textTertiary)
            input.setTextColor(ink.textBody)
            input.setHintTextColor(ink.textTertiary)
            cursor.setColor(ink.accentText)
            input.highlightColor = ink.accentSoft
        }
    }

    var placeholder: CharSequence?
        get() = input.hint
        set(value) {
            // The hint doubles as the field's spoken name once text is typed.
            input.hint = value
        }

    /** Sets the text without echoing it back through [onQuery]. */
    fun setQuery(query: String) {
        if (input.text.toString() == query) return
        val listener = onQuery
        onQuery = null
        input.setText(query)
        input.setSelection(query.length)
        onQuery = listener
    }

    fun dismissKeyboard() {
        input.clearFocus()
        context.getSystemService(InputMethodManager::class.java)
            ?.hideSoftInputFromWindow(input.windowToken, 0)
    }
}
