package app.inkuna.android.ui.reader

import android.view.KeyEvent

/**
 * Hardware page turns for keyboard cases, DeX and ChromeOS, routed through
 * [ReaderPagerLayout] so a keyed turn runs the same springs as a dragged one.
 * The mapping mirrors the iOS key commands
 * (`ReaderViewController+Chrome.swift`): the arrows are geometric like the
 * edge taps and the drags, space and the down arrow read on, the up arrow
 * steps back.
 *
 * The reader's root view calls this from `dispatchKeyEvent` after its
 * children had their turn, so a focused text field still consumes its own
 * typing first. The caller suppresses it while a modal sheet or the search
 * panel owns the keyboard; a live text selection suppresses it too, since
 * while a selection is up the keys belong to it, not to the pager.
 *
 * Returns whether the key was a page turn; a turn key is consumed even when
 * the pager declines it, so a declined turn never leaks into focus
 * traversal.
 */
internal fun handleReaderKey(event: KeyEvent, host: EngineHost): Boolean {
    if (host.selection.isActive) return false
    val turn: (() -> Unit) = when (event.keyCode) {
        KeyEvent.KEYCODE_DPAD_LEFT -> { { host.layout.turnGeometric(-1) } }
        KeyEvent.KEYCODE_DPAD_RIGHT -> { { host.layout.turnGeometric(1) } }
        KeyEvent.KEYCODE_SPACE, KeyEvent.KEYCODE_DPAD_DOWN -> { { host.layout.turnForward() } }
        KeyEvent.KEYCODE_DPAD_UP -> { { host.layout.turnBackward() } }
        else -> return false
    }
    if (event.action == KeyEvent.ACTION_DOWN) turn()
    return true
}
