package com.droidspaces.app.ui.terminal

interface TerminalSessionClient {
    fun onTextChanged(changedSession: TerminalSession) {}
    fun onTitleChanged(changedSession: TerminalSession) {}
    fun onSessionFinished(finishedSession: TerminalSession) {}
    fun onCopyTextToClipboard(session: TerminalSession, text: String) {}
    fun onPasteTextFromClipboard(session: TerminalSession) {}
    fun onBell(session: TerminalSession) {}
    fun onColorsChanged(session: TerminalSession) {}
    fun onTerminalCursorStateChange(state: Boolean) {}
    fun getTerminalCursorStyle(): Int = 0
}
