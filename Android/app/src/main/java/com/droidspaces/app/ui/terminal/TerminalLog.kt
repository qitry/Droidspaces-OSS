package com.droidspaces.app.ui.terminal

import android.content.Context
import android.util.Log
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

/**
 * Writer for the terminal diagnostics log. The Rust engine writes to the same
 * file through TerminalNative.nativeSetLogFile, so a single file carries both
 * renderer and UI-side events for a bug report.
 */
object TerminalLog {
    private val lock = ReentrantLock()
    @Volatile
    private var file: File? = null

    fun ensureFile(context: Context): File {
        file?.let { return it }
        val f = TerminalFonts.logFile(context)
        f.parentFile?.mkdirs()
        file = f
        return f
    }

    fun line(context: Context, message: String) {
        Log.i("DroidTerm", "K $message")
        runCatching {
            val f = ensureFile(context)
            val ts = SimpleDateFormat("MM-dd HH:mm:ss.SSS", Locale.US).format(Date())
            lock.withLock {
                f.appendText("$ts K $message\n")
            }
        }
    }

    fun read(context: Context): String {
        val f = file ?: TerminalFonts.logFile(context)
        return runCatching { if (f.isFile) f.readText() else "" }.getOrDefault("")
    }

    fun clear(context: Context) {
        val f = file ?: TerminalFonts.logFile(context)
        runCatching {
            lock.withLock {
                if (f.isFile) f.writeText("")
            }
        }
    }
}
