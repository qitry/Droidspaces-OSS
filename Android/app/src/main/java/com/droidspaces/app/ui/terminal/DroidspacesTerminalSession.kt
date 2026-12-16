package com.droidspaces.app.ui.terminal

import com.droidspaces.app.ui.terminal.nativebridge.TerminalNative
import com.droidspaces.app.util.Constants

object DroidspacesTerminalSession {

    private val SAFE_NAME = Regex("^[a-zA-Z0-9_\\s.-]+$")
    private val SAFE_USER = Regex("^[A-Za-z0-9_.@:+-]+$")

    fun create(
        sessionClient: TerminalSessionClient,
        containerName: String?,
        containerUser: String? = null,
        cols: Int = 80,
        rows: Int = 24,
        cellW: Int = 8,
        cellH: Int = 16,
        dark: Boolean = true,
        fg: Int = 0xFFFFFFFF.toInt(),
        bg: Int = 0xFF000000.toInt(),
        cursor: Int = 0xFFFFFFFF.toInt(),
    ): TerminalSession {
        TerminalNative.nativeInit()
        val safeName = containerName?.takeIf { SAFE_NAME.matches(it) }
        val shArg = if (safeName == null) "su" else {
            val user = containerUser?.takeIf { SAFE_USER.matches(it) } ?: "root"
            "su -c 'droidspaces -n \"${safeName.replace("\"", "\\\"")}\" enter $user'"
        }
        val id = TerminalNative.nativeCreateSession(
            "/system/bin/sh",
            "/sdcard",
            arrayOf("/system/bin/sh", "-c", shArg),
            buildEnv().toTypedArray(),
            cols,
            rows,
            cellW,
            cellH,
            dark,
            fg,
            bg,
            cursor,
        )
        val session = TerminalSession(id, sessionClient)
        session.startEventLoop()
        return session
    }

    private fun buildEnv(): List<String> {
        val systemPath = System.getenv("PATH") ?: "/sbin:/system/bin:/system/xbin"
        val env = mutableListOf(
            "TERM=xterm-256color",
            "COLORTERM=truecolor",
            "LANG=C.UTF-8",
            "HOME=/root",
            "PATH=${Constants.INSTALL_PATH}:$systemPath",
            "EXTERNAL_STORAGE=${System.getenv("EXTERNAL_STORAGE") ?: "/sdcard"}",
        )
        listOf(
            "ANDROID_ART_ROOT", "ANDROID_DATA", "ANDROID_I18N_ROOT",
            "ANDROID_ROOT", "ANDROID_RUNTIME_ROOT", "ANDROID_TZDATA_ROOT",
        ).forEach { key ->
            System.getenv(key)?.let { env.add("$key=$it") }
        }
        return env
    }
}
