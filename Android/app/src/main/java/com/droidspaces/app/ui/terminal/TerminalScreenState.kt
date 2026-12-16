package com.droidspaces.app.ui.terminal

import com.droidspaces.app.ui.terminal.virtualkeys.VirtualKeysView
import java.lang.ref.WeakReference

object TerminalScreenState {
    var terminalView: WeakReference<TerminalView?> = WeakReference(null)
    var virtualKeysView: WeakReference<VirtualKeysView?> = WeakReference(null)
    var currentSession: TerminalSession? = null
}
