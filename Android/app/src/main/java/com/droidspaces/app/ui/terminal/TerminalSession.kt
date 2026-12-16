package com.droidspaces.app.ui.terminal

import android.os.Handler
import android.os.Looper
import com.droidspaces.app.ui.terminal.nativebridge.TerminalNative
import java.util.concurrent.atomic.AtomicBoolean

class TerminalSession(
    val id: Long,
    initialClient: TerminalSessionClient,
) {
    @Volatile
    var client: TerminalSessionClient = initialClient

    private val mainHandler = Handler(Looper.getMainLooper())
    private val started = AtomicBoolean(false)
    private val destroyed = AtomicBoolean(false)

    val isRunning: Boolean
        get() = TerminalNative.nativeIsRunning(id)

    val isFinished: Boolean
        get() = TerminalNative.nativeIsFinished(id)

    val exitCode: Int
        get() = TerminalNative.nativeExitCode(id)

    val title: String
        get() = TerminalNative.nativeGetTitle(id)

    val isMouseTracking: Boolean
        get() = TerminalNative.nativeIsMouseTracking(id)

    val isAltScreen: Boolean
        get() = TerminalNative.nativeIsAltScreen(id)

    fun updateTerminalSessionClient(newClient: TerminalSessionClient) {
        client = newClient
    }

    fun write(data: ByteArray) {
        TerminalNative.nativeWrite(id, data)
    }

    fun write(text: String) {
        TerminalNative.nativeWriteString(id, text)
    }

    fun paste(text: String) {
        TerminalNative.nativePaste(id, text)
    }

    fun finishIfRunning() {
        TerminalNative.nativeFinishIfRunning(id)
    }

    fun destroy() {
        if (destroyed.compareAndSet(false, true)) {
            TerminalNative.nativeDestroySession(id)
        }
    }

    internal fun startEventLoop() {
        if (!started.compareAndSet(false, true)) return
        Thread({
            while (!destroyed.get()) {
                val events = try {
                    TerminalNative.nativeWaitForEvent(id, 250)
                } catch (_: Throwable) {
                    0
                }
                if (events == 0) continue
                mainHandler.post { dispatchEvents(events) }
                if (events and TerminalNative.EV_FINISHED != 0) {
                    break
                }
            }
        }, "ds-session-events-$id").apply {
            isDaemon = true
            start()
        }
    }

    private fun dispatchEvents(events: Int) {
        if (destroyed.get()) return
        if (events and TerminalNative.EV_TEXT != 0) {
            client.onTextChanged(this)
        }
        if (events and TerminalNative.EV_TITLE != 0) {
            client.onTitleChanged(this)
        }
        if (events and TerminalNative.EV_CLIPBOARD != 0) {
            val text = TerminalNative.nativeTakeClipboard(id)
            if (text != null) {
                client.onCopyTextToClipboard(this, text)
            }
        }
        if (events and TerminalNative.EV_BELL != 0) {
            client.onBell(this)
        }
        if (events and TerminalNative.EV_FINISHED != 0) {
            client.onSessionFinished(this)
        }
    }
}
