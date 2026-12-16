package com.droidspaces.app.ui.terminal.virtualkeys

import android.content.ClipboardManager
import android.content.Context
import android.view.KeyEvent
import android.view.View
import android.widget.Button
import com.droidspaces.app.ui.terminal.TerminalScreenState
import com.droidspaces.app.ui.terminal.TerminalSession

class VirtualKeysListener(val session: TerminalSession) : VirtualKeysView.IVirtualKeysView {

    override fun onVirtualKeyButtonClick(
        view: View?,
        buttonInfo: VirtualKeyButton?,
        button: Button?,
    ) {
        val key = buttonInfo?.key ?: return

        if (key == "PASTE") {
            pasteClipboard(view)
            return
        }
        if (key == "MORE" || key == "BACK") return

        VirtualKeysConstants.PRIMARY_KEY_CODES_FOR_STRINGS[key]?.let { keyCode ->
            TerminalScreenState.terminalView.get()?.let { terminalView ->
                terminalView.requestFocus()
                terminalView.onKeyDown(keyCode, KeyEvent(KeyEvent.ACTION_DOWN, keyCode))
            }
            return
        }

        session.write(key)
    }

    private fun pasteClipboard(view: View?) {
        val context = view?.context ?: return
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            ?: return
        val text = clipboard.primaryClip
            ?.takeIf { it.itemCount > 0 }
            ?.getItemAt(0)
            ?.coerceToText(context)
            ?.toString()
            ?.takeIf { it.isNotEmpty() }
            ?: return
        TerminalScreenState.terminalView.get()?.requestFocus()
        session.paste(text)
    }

    override fun performVirtualKeyButtonHapticFeedback(
        view: View?,
        buttonInfo: VirtualKeyButton?,
        button: Button?,
    ): Boolean = false
}
