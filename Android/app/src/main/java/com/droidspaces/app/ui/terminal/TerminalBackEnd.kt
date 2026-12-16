package com.droidspaces.app.ui.terminal

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.res.Configuration
import android.util.Log
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.inputmethod.InputMethodManager
import com.droidspaces.app.ui.terminal.virtualkeys.SpecialButton
import com.droidspaces.app.util.PreferencesManager

class TerminalBackEnd(
    val terminal: TerminalView,
    val activity: android.app.Activity,
    initialFontSizePx: Int,
    private val onSessionFinished: () -> Unit = {},
    private val onFontSizeChanged: (Int) -> Unit = {},
) : TerminalViewClient, TerminalSessionClient {

    private var currentFontSizePx: Float = initialFontSizePx.toFloat()

    override fun onTextChanged(changedSession: TerminalSession) { terminal.onScreenUpdated() }
    override fun onTitleChanged(changedSession: TerminalSession) {}

    override fun onSessionFinished(finishedSession: TerminalSession) {
        terminal.onScreenUpdated()
    }

    override fun onCopyTextToClipboard(session: TerminalSession, text: String) {
        val cb = activity.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cb.setPrimaryClip(ClipData.newPlainText(activity.getString(com.droidspaces.app.R.string.terminal_label), text))
    }

    override fun onPasteTextFromClipboard(session: TerminalSession) {
        val cb = activity.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val clip = cb.primaryClip?.takeIf { it.itemCount > 0 } ?: return
        val text = clip.getItemAt(0).coerceToText(activity)?.toString() ?: return
        if (text.isNotBlank()) session.paste(text)
    }

    override fun onBell(session: TerminalSession) {}
    override fun onColorsChanged(session: TerminalSession) {}
    override fun onTerminalCursorStateChange(state: Boolean) {}
    override fun getTerminalCursorStyle(): Int = 0

    override fun onScale(scale: Float): Float {
        when {
            scale > 1.08f -> {
                currentFontSizePx = (currentFontSizePx + 1f).coerceAtMost(72f)
                terminal.setTextSize(currentFontSizePx.toInt())
                onFontSizeChanged(currentFontSizePx.toInt())
                return 1.0f
            }
            scale < 0.92f -> {
                currentFontSizePx = (currentFontSizePx - 1f).coerceAtLeast(6f)
                terminal.setTextSize(currentFontSizePx.toInt())
                onFontSizeChanged(currentFontSizePx.toInt())
                return 1.0f
            }
        }
        return scale
    }

    override fun onSingleTapUp(e: MotionEvent) {
        if (!PreferencesManager.getInstance(activity).terminalTapKeyboard) return
        if (e.isFromSource(InputDevice.SOURCE_MOUSE)) return
        val session = terminalSession() ?: return
        if (session.isMouseTracking) return
        val keyboard = terminal.resources.configuration.keyboard
        if (keyboard == Configuration.KEYBOARD_NOKEYS ||
            keyboard == Configuration.KEYBOARD_12KEY) {
            showSoftInput()
        }
    }

    private fun terminalSession(): TerminalSession? = terminal.currentSession()

    fun activate12KeyInputMethodIfNeeded() {
        if (terminal.resources.configuration.keyboard == Configuration.KEYBOARD_12KEY) {
            showSoftInput()
        }
    }

    override fun shouldBackButtonBeMappedToEscape(): Boolean = false
    override fun shouldEnforceCharBasedInput(): Boolean = true
    override fun shouldUseCtrlSpaceWorkaround(): Boolean = true
    override fun isTerminalViewSelected(): Boolean = true
    override fun copyModeChanged(copyMode: Boolean) {}

    override fun onKeyDown(keyCode: Int, e: KeyEvent, session: TerminalSession): Boolean {
        if (keyCode == KeyEvent.KEYCODE_ENTER && !session.isRunning) {
            onSessionFinished.invoke()
            return true
        }
        return false
    }

    override fun onKeyUp(keyCode: Int, e: KeyEvent): Boolean = false
    override fun onLongPress(event: MotionEvent): Boolean = false

    override fun readControlKey(): Boolean =
        TerminalScreenState.virtualKeysView.get()?.readSpecialButton(SpecialButton.CTRL, true) == true

    override fun readAltKey(): Boolean =
        TerminalScreenState.virtualKeysView.get()?.readSpecialButton(SpecialButton.ALT, true) == true

    override fun readShiftKey(): Boolean =
        TerminalScreenState.virtualKeysView.get()?.readSpecialButton(SpecialButton.SHIFT, true) == true

    override fun readFnKey(): Boolean =
        TerminalScreenState.virtualKeysView.get()?.readSpecialButton(SpecialButton.FN, true) == true

    override fun onCodePoint(codePoint: Int, ctrlDown: Boolean, session: TerminalSession): Boolean = false

    internal fun showSoftInput() {
        terminal.requestFocus()
        val imm = activity.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
        imm.showSoftInput(terminal, InputMethodManager.SHOW_IMPLICIT)
    }
}
