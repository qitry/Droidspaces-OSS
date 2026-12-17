package com.droidspaces.app.ui.terminal

import android.content.Context
import com.droidspaces.app.R
import com.droidspaces.app.ui.terminal.nativebridge.TerminalNative
import java.io.File

object TerminalFonts {
    @Volatile
    private var lastKey: String? = null
    @Volatile
    private var logFileConfigured: Boolean = false

    fun ensureConfigured(context: Context, customFontPath: String?) {
        val custom = customFontPath?.takeIf { it.isNotEmpty() } ?: ""
        val key = "${context.packageCodePath}|$custom"
        if (key == lastKey) return

        val dir = File(context.filesDir, "fonts/_bundled")
        dir.mkdirs()
        val regular = extract(context, R.font.jetbrains_mono_regular, File(dir, "JetBrainsMono-Regular.ttf"))
        val bold = extract(context, R.font.jetbrains_mono_bold, File(dir, "JetBrainsMono-Bold.ttf"))
        val italic = extract(context, R.font.jetbrains_mono_italic, File(dir, "JetBrainsMono-Italic.ttf"))
        val boldItalic = extract(context, R.font.jetbrains_mono_bold_italic, File(dir, "JetBrainsMono-BoldItalic.ttf"))

        TerminalNative.nativeInit()
        TerminalNative.nativeConfigureFonts(regular, bold, italic, boldItalic, custom)
        lastKey = key
    }

    fun logFile(context: Context): File = File(context.filesDir, "logs/terminal.log")

    fun ensureLogFile(context: Context): File {
        val file = logFile(context)
        if (!logFileConfigured) {
            file.parentFile?.mkdirs()
            TerminalNative.nativeInit()
            TerminalNative.nativeSetLogFile(file.absolutePath)
            logFileConfigured = true
        }
        return file
    }

    private fun extract(context: Context, resId: Int, out: File): String {
        if (!out.isFile || out.length() == 0L) {
            runCatching {
                context.resources.openRawResource(resId).use { input ->
                    out.outputStream().use { output -> input.copyTo(output) }
                }
            }
        }
        return out.absolutePath
    }
}
