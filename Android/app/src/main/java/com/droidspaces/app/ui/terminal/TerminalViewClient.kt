package com.droidspaces.app.ui.terminal

import android.view.KeyEvent
import android.view.MotionEvent

interface TerminalViewClient {
    fun onScale(scale: Float): Float = 1.0f
    fun onSingleTapUp(e: MotionEvent) {}
    fun onLongPress(event: MotionEvent): Boolean = false
    fun onKeyDown(keyCode: Int, e: KeyEvent, session: TerminalSession): Boolean = false
    fun onKeyUp(keyCode: Int, e: KeyEvent): Boolean = false
    fun readControlKey(): Boolean = false
    fun readAltKey(): Boolean = false
    fun readShiftKey(): Boolean = false
    fun readFnKey(): Boolean = false
    fun onCodePoint(codePoint: Int, ctrlDown: Boolean, session: TerminalSession): Boolean = false
    fun shouldBackButtonBeMappedToEscape(): Boolean = false
    fun shouldEnforceCharBasedInput(): Boolean = true
    fun shouldUseCtrlSpaceWorkaround(): Boolean = true
    fun isTerminalViewSelected(): Boolean = true
    fun copyModeChanged(copyMode: Boolean) {}
}
