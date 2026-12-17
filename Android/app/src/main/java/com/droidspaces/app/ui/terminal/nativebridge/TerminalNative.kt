package com.droidspaces.app.ui.terminal.nativebridge

import android.view.Surface

object TerminalNative {
    init {
        System.loadLibrary("droidspaces_terminal")
    }

    @JvmStatic external fun nativeInit()
    @JvmStatic external fun nativeConfigureFonts(
        regular: String,
        bold: String,
        italic: String,
        boldItalic: String,
        custom: String,
    )
    @JvmStatic external fun nativeMeasureCell(fontSize: Float): Long
    @JvmStatic external fun nativeCreateSession(
        shell: String,
        cwd: String,
        args: Array<String>,
        env: Array<String>,
        cols: Int,
        rows: Int,
        cellW: Int,
        cellH: Int,
        dark: Boolean,
        fg: Int,
        bg: Int,
        cursor: Int,
    ): Long
    @JvmStatic external fun nativeDestroySession(id: Long)
    @JvmStatic external fun nativeWrite(id: Long, data: ByteArray)
    @JvmStatic external fun nativeWriteString(id: Long, text: String)
    @JvmStatic external fun nativePaste(id: Long, text: String)
    @JvmStatic external fun nativeSendKey(
        id: Long,
        keyCode: Int,
        action: Int,
        mods: Int,
        text: String,
        unshifted: Int,
    )
    @JvmStatic external fun nativeSendMouse(
        id: Long,
        action: Int,
        button: Int,
        mods: Int,
        x: Float,
        y: Float,
        screenW: Int,
        screenH: Int,
        cellW: Int,
        cellH: Int,
    )
    @JvmStatic external fun nativeFocus(id: Long, focused: Boolean)
    @JvmStatic external fun nativeResize(
        id: Long,
        cols: Int,
        rows: Int,
        cellW: Int,
        cellH: Int,
        fontSize: Float,
    )
    @JvmStatic external fun nativeScroll(id: Long, delta: Int)
    @JvmStatic external fun nativeSelectStart(id: Long, x: Int, y: Int, kind: Int)
    @JvmStatic external fun nativeSelectUpdate(id: Long, x: Int, y: Int)
    @JvmStatic external fun nativeSelectClear(id: Long)
    @JvmStatic external fun nativeSelectAll(id: Long)
    @JvmStatic external fun nativeCopySelection(id: Long): String?
    @JvmStatic external fun nativeSetTheme(id: Long, dark: Boolean, fg: Int, bg: Int, cursor: Int)
    @JvmStatic external fun nativeAttachSurface(id: Long, surface: Surface, width: Int, height: Int): Boolean
    @JvmStatic external fun nativeDetachSurface(id: Long)
    @JvmStatic external fun nativeResizeSurface(id: Long, width: Int, height: Int): Boolean
    @JvmStatic external fun nativeSurfaceInvalidated(id: Long): Boolean
    @JvmStatic external fun nativeRenderFrame(
        id: Long,
        width: Int,
        height: Int,
        blinkOn: Boolean,
        force: Boolean,
    ): Boolean
    @JvmStatic external fun nativeWaitForFrame(id: Long, lastGen: Long, timeoutMs: Int): Long
    @JvmStatic external fun nativeWaitForEvent(id: Long, timeoutMs: Int): Int
    @JvmStatic external fun nativePollEvent(id: Long): Int
    @JvmStatic external fun nativeGetTitle(id: Long): String
    @JvmStatic external fun nativeTakeClipboard(id: Long): String?
    @JvmStatic external fun nativeIsRunning(id: Long): Boolean
    @JvmStatic external fun nativeIsFinished(id: Long): Boolean
    @JvmStatic external fun nativeExitCode(id: Long): Int
    @JvmStatic external fun nativeFinishIfRunning(id: Long)
    @JvmStatic external fun nativeIsMouseTracking(id: Long): Boolean
    @JvmStatic external fun nativeIsAltScreen(id: Long): Boolean
    @JvmStatic external fun nativeSetLogFile(path: String)

    const val EV_TEXT = 1
    const val EV_TITLE = 2
    const val EV_CLIPBOARD = 4
    const val EV_BELL = 8
    const val EV_FINISHED = 16
}
