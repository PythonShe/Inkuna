package app.inkuna.android.ui.widget

import android.app.Dialog
import android.content.DialogInterface
import android.os.Bundle
import androidx.core.os.bundleOf
import androidx.fragment.app.DialogFragment
import androidx.fragment.app.FragmentManager
import app.inkuna.android.R
import com.google.android.material.dialog.MaterialAlertDialogBuilder

/**
 * The one gate in front of an irreversible delete: it names the book so a
 * mis-tap on the wrong shelf row is caught here rather than regretted.
 *
 * A dialog fragment so a rotation keeps the confirmation up. Confirming
 * posts [RESULT_CONFIRMED] with the book id to the fragment manager it was
 * shown in. The host resolves the id against its live rows and dismisses
 * the dialog if the book has left, so a reload underneath can only close
 * the dialog, never retarget it at a different book.
 */
class RemoveBookDialogFragment : DialogFragment() {

    val publicationId: String get() = requireArguments().getString(ARG_ID)!!

    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
        val title = requireArguments().getString(ARG_TITLE).orEmpty()
        return MaterialAlertDialogBuilder(requireContext())
            .setTitle(getString(R.string.remove_confirm_title, title))
            .setMessage(R.string.remove_confirm_body)
            .setPositiveButton(R.string.remove_confirm_button) { _, _ ->
                parentFragmentManager.setFragmentResult(RESULT_CONFIRMED, bundleOf(ARG_ID to publicationId))
            }
            .setNegativeButton(R.string.remove_cancel, null)
            .create()
            .also { dialog ->
                // The destructive action reads as one.
                dialog.setOnShowListener {
                    dialog.getButton(DialogInterface.BUTTON_POSITIVE)
                        ?.setTextColor(requireContext().getColor(R.color.ink_danger))
                }
            }
    }

    companion object {
        const val TAG = "removeBook"
        const val RESULT_CONFIRMED = "removeBook.confirmed"
        const val ARG_ID = "id"
        private const val ARG_TITLE = "title"

        fun show(manager: FragmentManager, publicationId: String, title: String) {
            if (manager.isStateSaved || manager.findFragmentByTag(TAG) != null) return
            RemoveBookDialogFragment().apply {
                arguments = bundleOf(ARG_ID to publicationId, ARG_TITLE to title)
            }.show(manager, TAG)
        }

        /** Closes a confirmation whose book is no longer in [ids]. */
        fun dismissUnless(manager: FragmentManager, ids: Collection<String>) {
            val dialog = manager.findFragmentByTag(TAG) as? RemoveBookDialogFragment ?: return
            if (dialog.publicationId !in ids) dialog.dismissAllowingStateLoss()
        }
    }
}

/**
 * A removal the core refused. There is nothing to retry automatically (the
 * book is still on the shelf), so this only explains and dismisses; leaving
 * it posts [RESULT_DISMISSED] so the host can clear the failure.
 */
class RemoveFailedDialogFragment : DialogFragment() {

    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog =
        MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.remove_failed)
            .setPositiveButton(R.string.remove_dismiss, null)
            .create()

    override fun onDismiss(dialog: DialogInterface) {
        super.onDismiss(dialog)
        if (!isStateSaved) parentFragmentManager.setFragmentResult(RESULT_DISMISSED, Bundle.EMPTY)
    }

    companion object {
        const val TAG = "removeFailed"
        const val RESULT_DISMISSED = "removeFailed.dismissed"

        fun show(manager: FragmentManager) {
            if (manager.isStateSaved || manager.findFragmentByTag(TAG) != null) return
            RemoveFailedDialogFragment().show(manager, TAG)
        }
    }
}
