package app.inkuna.android.ui.importing

import android.content.Context
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import androidx.activity.result.contract.ActivityResultContracts
import androidx.fragment.app.Fragment
import androidx.fragment.app.FragmentManager
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import app.inkuna.android.R
import app.inkuna.android.importing.ImportEngine
import app.inkuna.android.importing.ImportState
import app.inkuna.android.ui.theme.InkText
import app.inkuna.android.ui.theme.bindPalette
import app.inkuna.android.ui.view.WRAP
import app.inkuna.android.ui.view.dp
import app.inkuna.android.ui.widget.InkButton
import app.inkuna.android.ui.widget.InkButtonSize
import app.inkuna.android.ui.widget.InkIconButton
import app.inkuna.android.ui.widget.inkText
import kotlinx.coroutines.launch

/**
 * MIME types offered to the Storage Access Framework.
 *
 * `application/epub+zip` alone would grey out most real libraries: Downloads
 * and many cloud providers label an EPUB `application/octet-stream`, and
 * some label it `application/zip`. MOBI/AZW3 carry three MIME spellings in
 * the wild, and TXT is plain `text/plain`. Offering the wider set keeps
 * books selectable; anything the core cannot read is rejected with its
 * format named, which is a far better outcome than a file the reader can
 * see but not tap.
 */
val BookMimeTypes = arrayOf(
    "application/epub+zip",
    "application/x-epub+zip",
    "application/zip",
    "application/octet-stream",
    "application/x-mobipocket-ebook",
    "application/vnd.amazon.ebook",
    "application/vnd.amazon.mobi8-ebook",
    "text/plain",
)

/**
 * The whole in-app import experience, attached to a library fragment.
 *
 * Owns the document picker, hands the selection to [ImportEngine] (which
 * owns the `content://` to cache bridge and the core call), and shows the
 * progress/report sheet whenever a run is live. The host decides where the
 * affordance lives and calls [pick].
 *
 * Construct it as a fragment field: the picker launcher must register
 * before the fragment is created.
 *
 * @param onLibraryChanged called once per run that actually added a book.
 *   The core is the source of truth; reload the shelf from it.
 */
class BookImportHost(private val fragment: Fragment, private val onLibraryChanged: () -> Unit) {

    // Cancelling the picker returns an empty list and does nothing: no cache
    // file is created before a document actually arrives.
    private val launcher = fragment.registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) ImportEngine.start(fragment.requireContext(), uris)
    }

    fun pick() = launcher.launch(BookMimeTypes)

    /** Call from `onViewCreated`. */
    fun attach() {
        val sheets = fragment.childFragmentManager
        sheets.setFragmentResultListener(ImportSheetFragment.RESULT_DISMISSED, fragment.viewLifecycleOwner) { _, result ->
            if (result.getBoolean(ImportSheetFragment.KEY_CHANGED_LIBRARY)) onLibraryChanged()
        }
        val owner = fragment.viewLifecycleOwner
        owner.lifecycleScope.launch {
            owner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                ImportEngine.state.collect { state -> if (state !is ImportState.Idle) showSheet(sheets) }
            }
        }
    }

    private fun showSheet(sheets: FragmentManager) {
        if (sheets.isStateSaved || sheets.findFragmentByTag(ImportSheetFragment.TAG) != null) return
        ImportSheetFragment().show(sheets, ImportSheetFragment.TAG)
    }
}

/**
 * The "+" that starts an import, matching the iOS shell's placement beside
 * the screen title rather than sitting in the content as a filled button.
 */
fun addBooksButton(context: Context, onAdd: () -> Unit): View =
    InkIconButton(context, R.drawable.ic_add).apply {
        bindPalette { tint = it.textDisplay }
        contentDescription = context.getString(R.string.a11y_import_add_books)
        setOnClickListener { onAdd() }
    }

/**
 * The empty shelf: an invitation, not an error. Quiet serif line, one
 * sentence of what will happen, one button: the same restraint the rest of
 * the app's empty states use, with the difference that this one can be
 * acted on.
 */
fun emptyLibraryInvite(context: Context, onAdd: () -> Unit): View = LinearLayout(context).apply {
    orientation = LinearLayout.VERTICAL
    gravity = Gravity.CENTER_HORIZONTAL
    setPadding(0, dp(48), 0, dp(48))
    addView(context.inkText(InkText.sectionTitle, context.getString(R.string.import_empty_title)) { it.textDisplay }
        .apply { gravity = Gravity.CENTER_HORIZONTAL })
    addView(
        context.inkText(InkText.reading, context.getString(R.string.import_empty_body)) { it.textTertiary }
            .apply { gravity = Gravity.CENTER_HORIZONTAL },
        LinearLayout.LayoutParams(WRAP, WRAP).apply {
            topMargin = dp(8)
            marginStart = dp(16)
            marginEnd = dp(16)
        },
    )
    addView(InkButton(context, size = InkButtonSize.Large).apply {
        text = context.getString(R.string.import_empty_action)
        setOnClickListener { onAdd() }
    }, LinearLayout.LayoutParams(WRAP, WRAP).apply { topMargin = dp(24) - dp(4) })
}
