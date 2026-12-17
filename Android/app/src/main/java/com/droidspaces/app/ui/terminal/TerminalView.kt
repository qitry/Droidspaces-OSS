package com.droidspaces.app.ui.terminal

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Typeface
import android.os.SystemClock
import android.text.InputType
import android.util.AttributeSet
import android.view.ActionMode
import android.view.GestureDetector
import android.view.InputDevice
import android.view.KeyEvent
import android.view.Menu
import android.view.MenuItem
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.Surface
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.View
import android.view.ViewConfiguration
import android.view.inputmethod.BaseInputConnection
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import com.droidspaces.app.ui.terminal.nativebridge.TerminalNative
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.roundToInt

class TerminalView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : SurfaceView(context, attrs), SurfaceHolder.Callback {

    private var session: TerminalSession? = null
    private var viewClient: TerminalViewClient? = null
    var onSurfaceInvalidated: (() -> Unit)? = null
    @Volatile
    private var surfaceInvalidReported = false
    @Volatile
    private var skipExitDetach = false
    private var fontSizePx: Float = 16f
    private var cellW: Int = 8
    private var cellH: Int = 16
    private var lastResizeSession: Long = -1
    private var lastCols: Int = -1
    private var lastRows: Int = -1
    private var lastCellW: Int = -1
    private var lastCellH: Int = -1
    private var lastFontPx: Float = -1f

    private val lock = ReentrantLock()
    private val changed = lock.newCondition()

    @Volatile
    private var renderRunning = true

    @Volatile
    private var pendingSurface: Surface? = null
    @Volatile
    private var pendingWidth: Int = 0
    @Volatile
    private var pendingHeight: Int = 0
    @Volatile
    private var surfaceGone: Boolean = false
    @Volatile
    private var attachedSurface: Surface? = null
    @Volatile
    private var forceRedraw: Boolean = false
    @Volatile
    private var sessionId: Long = -1
    private var lastGen: Long = 0
    private var lastBlink: Boolean = false

    private var renderThread: Thread? = null

    private val scaleDetector: ScaleGestureDetector
    private var scaleAccum = 1.0f

    private var selecting = false
    private var actionMode: ActionMode? = null
    private var downX = 0f
    private var downY = 0f
    private var lastTouchX = 0f
    private var lastTouchY = 0f
    private var scrollAccum = 0f
    private var dragging = false
    private var downTime = 0L
    private var pressedMouseButton = -1
    private var mouseTapPending = false
    private var touchWheelScrolling = false
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop

    private val gestureDetector: GestureDetector

    init {
        holder.addCallback(this)
        holder.setFormat(android.graphics.PixelFormat.RGBA_8888)
        isFocusable = true
        isFocusableInTouchMode = true
        keepScreenOn = true
        TerminalFonts.ensureLogFile(context)
        TerminalLog.line(context, "TerminalView init ${width}x${height}")

        scaleDetector = ScaleGestureDetector(context, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
            override fun onScale(detector: ScaleGestureDetector): Boolean {
                val client = viewClient ?: return false
                scaleAccum *= detector.scaleFactor
                val ret = client.onScale(scaleAccum)
                scaleAccum = if (ret == 1.0f) 1.0f else ret
                return true
            }
        })

        gestureDetector = GestureDetector(context, object : GestureDetector.SimpleOnGestureListener() {
            override fun onDown(e: MotionEvent): Boolean = true

            override fun onSingleTapUp(e: MotionEvent): Boolean {
                if (e.isFromSource(InputDevice.SOURCE_MOUSE)) return false
                val s = session ?: return false
                if (s.isMouseTracking) return false
                if (selecting) {
                    finishSelection()
                    return true
                }
                viewClient?.onSingleTapUp(e)
                return true
            }

            override fun onSingleTapConfirmed(e: MotionEvent): Boolean = false

            override fun onDoubleTap(e: MotionEvent): Boolean {
                val s = session ?: return false
                if (s.isMouseTracking) return false
                startSelection(e.x, e.y, 1)
                return true
            }

            override fun onLongPress(e: MotionEvent) {
                val s = session ?: return
                if (s.isMouseTracking) return
                val client = viewClient
                if (client?.onLongPress(e) == true) return
                startSelection(e.x, e.y, 1)
                performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS)
            }
        })
    }

    fun currentSession(): TerminalSession? = session

    fun attachSession(newSession: TerminalSession) {
        lock.withLock {
            session = newSession
            sessionId = newSession.id
            lastGen = 0
            forceRedraw = true
            surfaceInvalidReported = false
        }
        wakeRender()
        ensureRenderThread()
        updateSessionGeometry()
    }

    private fun reportSurfaceInvalidated() {
        if (surfaceInvalidReported) return
        val callback = onSurfaceInvalidated ?: return
        surfaceInvalidReported = true
        // Leave the dead surface in place for the replacement view to replace;
        // detaching from this thread later could tear down the new surface.
        skipExitDetach = true
        renderRunning = false
        wakeRender()
        post { callback() }
    }

    fun setTerminalViewClient(client: TerminalViewClient) {
        viewClient = client
    }

    fun setTextSize(px: Int) {
        fontSizePx = px.toFloat().coerceAtLeast(1f)
        updateSessionGeometry()
        forceRedraw = true
        wakeRender()
    }

    fun setTextSize(px: Float) {
        fontSizePx = px.coerceAtLeast(1f)
        updateSessionGeometry()
        forceRedraw = true
        wakeRender()
    }

    fun setTypeface(typeface: Typeface?) {
        // Fonts are selected natively; kept for API compatibility.
    }

    fun onScreenUpdated() {
        forceRedraw = true
        wakeRender()
    }

    private fun wakeRender() {
        lock.withLock { changed.signalAll() }
    }

    private fun ensureRenderThread() {
        if (renderThread != null) return
        renderRunning = true
        skipExitDetach = false
        renderThread = Thread({
            renderLoop()
        }, "ds-terminal-render").apply {
            isDaemon = true
            start()
        }
    }

    private fun unpackCellMetrics(packed: Long): Pair<Int, Int> {
        val w = java.lang.Float.intBitsToFloat((packed ushr 32).toInt())
        val h = java.lang.Float.intBitsToFloat(packed.toInt())
        return Pair(max(1, w.roundToInt()), max(1, h.roundToInt()))
    }

    private fun updateSessionGeometry() {
        val packed = TerminalNative.nativeMeasureCell(fontSizePx)
        val (cw, ch) = unpackCellMetrics(packed)
        cellW = cw
        cellH = ch
        val s = session ?: return
        val w = pendingWidth
        val h = pendingHeight
        if (w <= 0 || h <= 0) return
        val cols = max(1, floor(w.toFloat() / cw).toInt())
        val rows = max(1, floor(h.toFloat() / ch).toInt())
        if (s.id == lastResizeSession && cols == lastCols && rows == lastRows &&
            cw == lastCellW && ch == lastCellH && fontSizePx == lastFontPx
        ) {
            return
        }
        lastResizeSession = s.id
        lastCols = cols
        lastRows = rows
        lastCellW = cw
        lastCellH = ch
        lastFontPx = fontSizePx
        TerminalNative.nativeResize(s.id, cols, rows, cw, ch, fontSizePx)
    }

    private fun renderLoop() {
        var attached: Surface? = null
        var attachedId = -1L
        var attachedW = 0
        var attachedH = 0
        var renderFailures = 0
        var attachFailures = 0
        var loggedRender = false
        while (renderRunning) {
            var doAttach: Surface? = null
            var doAttachW = 0
            var doAttachH = 0
            var doDetach = false
            var id = -1L
            var force = false
            lock.withLock {
                id = sessionId
                if (surfaceGone) {
                    if (attached != null) {
                        doDetach = true
                    }
                    surfaceGone = false
                } else if (pendingSurface != null && id >= 0) {
                    doAttach = pendingSurface
                    doAttachW = pendingWidth
                    doAttachH = pendingHeight
                    pendingSurface = null
                    force = true
                }
                force = force || forceRedraw
                if (force) forceRedraw = false
            }

            if (doDetach) {
                TerminalLog.line(context, "detach session=$attachedId reason=surfaceDestroyed")
                if (attachedId >= 0) TerminalNative.nativeDetachSurface(attachedId)
                attached = null
                attachedId = -1L
                attachedSurface = null
                lastGen = 0
            }

            if (doAttach != null) {
                val sameSurface = attached != null && attachedId == id &&
                    attached === doAttach && doAttach.isValid
                if (sameSurface) {
                    // A size change on the same Android Surface only needs the
                    // existing wgpu swapchain reconfigured. Recreating the Vulkan
                    // surface here races SurfaceFlinger during IME animations and
                    // can fail with InvalidSurface / ERROR_SURFACE_LOST_KHR.
                    if (TerminalNative.nativeResizeSurface(id, doAttachW, doAttachH)) {
                        attachedW = doAttachW
                        attachedH = doAttachH
                        lastGen = 0
                        lastBlink = false
                        force = true
                        updateSessionGeometry()
                    } else {
                        TerminalLog.line(
                            context,
                            "resize failed session=$id ${doAttachW}x${doAttachH}; reattaching"
                        )
                        TerminalNative.nativeDetachSurface(id)
                        attached = null
                        attachedId = -1L
                        attachedSurface = null
                        lock.withLock {
                            pendingSurface = doAttach
                            pendingWidth = doAttachW
                            pendingHeight = doAttachH
                            changed.signalAll()
                        }
                    }
                } else {
                    if (attached != null && attachedId >= 0) {
                        TerminalNative.nativeDetachSurface(attachedId)
                    }
                    attached = null
                    attachedId = -1L
                    attachedSurface = null
                    val ok = TerminalNative.nativeAttachSurface(id, doAttach, doAttachW, doAttachH)
                    TerminalLog.line(context, "attach session=$id ${doAttachW}x${doAttachH} ok=$ok")
                    if (ok) {
                        attached = doAttach
                        attachedId = id
                        attachedSurface = doAttach
                        attachedW = doAttachW
                        attachedH = doAttachH
                        lastGen = 0
                        lastBlink = false
                        renderFailures = 0
                        attachFailures = 0
                        loggedRender = false
                        updateSessionGeometry()
                        if (doAttachW != pendingWidth || doAttachH != pendingHeight) {
                            // Size changed while attaching; resize on the next tick.
                            lock.withLock {
                                pendingSurface = doAttach
                                changed.signalAll()
                            }
                        }
                    } else {
                        attachFailures++
                        if (attachFailures >= 3) {
                            TerminalLog.line(
                                context,
                                "attach failed $attachFailures times; requesting a fresh surface"
                            )
                            reportSurfaceInvalidated()
                        }
                        // Keep the pending surface so the next pass retries attach
                        // instead of going dark forever.
                        lock.withLock {
                            if (pendingSurface == null && attachedSurface == null) {
                                pendingSurface = doAttach
                                pendingWidth = doAttachW
                                pendingHeight = doAttachH
                            }
                            changed.signalAll()
                        }
                        lock.withLock {
                            if (renderRunning) changed.awaitNanos(200_000_000L)
                        }
                    }
                }
            } else if (attached != null && id >= 0 && attachedId != id) {
                TerminalLog.line(context, "session switched $attachedId -> $id, reattach")
                TerminalNative.nativeDetachSurface(attachedId)
                attached = null
                attachedId = -1L
                lock.withLock {
                    if (pendingSurface == null && attachedSurface != null) {
                        pendingSurface = attachedSurface
                        changed.signalAll()
                    }
                }
            }

            if (attached != null && id >= 0) {
                if (attachedW != pendingWidth || attachedH != pendingHeight) {
                    // Surface resized: reattach with the new dimensions.
                    lock.withLock {
                        pendingSurface = attached
                        changed.signalAll()
                    }
                }
                val gen = TerminalNative.nativeWaitForFrame(id, lastGen, 50)
                val blinkOn = computeBlinkOn()
                if (gen != lastGen || blinkOn != lastBlink || force) {
                    val rendered = TerminalNative.nativeRenderFrame(id, attachedW, attachedH, blinkOn, force)
                    if (rendered) {
                        lastGen = gen
                        lastBlink = blinkOn
                        renderFailures = 0
                        if (!loggedRender) {
                            TerminalLog.line(
                                context,
                                "render ok session=$id gen=$gen ${attachedW}x${attachedH}"
                            )
                            loggedRender = true
                        }
                    } else {
                        renderFailures++
                        if (renderFailures == 1 || renderFailures % 120 == 0) {
                            TerminalLog.line(
                                context,
                                "render not ready session=$id gen=$gen blink=$blinkOn force=$force failures=$renderFailures"
                            )
                        }
                        if (renderFailures >= 2 && TerminalNative.nativeSurfaceInvalidated(id)) {
                            TerminalLog.line(context, "surface invalidated session=$id; requesting a fresh surface")
                            reportSurfaceInvalidated()
                        }
                        // Surface not ready yet (timeout, occluded, lost): retry shortly.
                        lock.withLock {
                            forceRedraw = true
                            changed.awaitNanos(if (renderFailures > 3) 50_000_000L else 16_000_000L)
                        }
                    }
                }
            } else {
                lock.withLock {
                    if (renderRunning && !force) {
                        changed.awaitNanos(50_000_000L)
                    }
                }
            }
        }
        if (!skipExitDetach && attachedSurface != null && attachedId >= 0) {
            TerminalNative.nativeDetachSurface(attachedId)
        }
    }

    private fun computeBlinkOn(): Boolean {
        return (SystemClock.uptimeMillis() / 530L) % 2L == 0L
    }

    override fun surfaceCreated(holder: SurfaceHolder) {
        // surfaceChanged carries the size; nothing to do here.
    }

    override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
        if (width <= 0 || height <= 0) return
        lock.withLock {
            pendingSurface = holder.surface
            pendingWidth = width
            pendingHeight = height
            changed.signalAll()
        }
        ensureRenderThread()
    }

    override fun surfaceDestroyed(holder: SurfaceHolder) {
        lock.withLock {
            pendingSurface = null
            surfaceGone = true
            changed.signalAll()
        }
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        renderRunning = false
        wakeRender()
        renderThread?.let {
            runCatching { it.join(500) }
        }
        renderThread = null
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        ensureRenderThread()
    }

    // ---------------------------------------------------------------- input

    private fun metaMods(event: KeyEvent, client: TerminalViewClient?): Int {
        var mods = 0
        val meta = event.metaState
        if (client?.readShiftKey() == true || (meta and KeyEvent.META_SHIFT_ON) != 0) mods = mods or 1
        if (client?.readControlKey() == true || (meta and KeyEvent.META_CTRL_ON) != 0) mods = mods or 2
        if (client?.readAltKey() == true || (meta and KeyEvent.META_ALT_ON) != 0) mods = mods or 4
        if ((meta and KeyEvent.META_META_ON) != 0) mods = mods or 8
        if ((meta and KeyEvent.META_CAPS_LOCK_ON) != 0) mods = mods or 16
        if ((meta and KeyEvent.META_NUM_LOCK_ON) != 0) mods = mods or 32
        if ((meta and KeyEvent.META_SHIFT_RIGHT_ON) != 0) mods = mods or 64
        if ((meta and KeyEvent.META_CTRL_RIGHT_ON) != 0) mods = mods or 128
        if ((meta and KeyEvent.META_ALT_RIGHT_ON) != 0) mods = mods or 256
        if ((meta and KeyEvent.META_META_RIGHT_ON) != 0) mods = mods or 512
        return mods
    }

    private fun keyText(event: KeyEvent, client: TerminalViewClient?): Pair<String, Int> {
        val meta = event.metaState
        var textMeta = meta and (KeyEvent.META_SHIFT_ON or KeyEvent.META_CAPS_LOCK_ON or KeyEvent.META_NUM_LOCK_ON)
        if (client?.readShiftKey() == true) textMeta = textMeta or KeyEvent.META_SHIFT_ON
        val unicode = event.getUnicodeChar(textMeta)
        val unshifted = event.getUnicodeChar(0)
        val text = if (unicode >= 32 && unicode != 127 && Character.isValidCodePoint(unicode)) {
            String(Character.toChars(unicode))
        } else {
            ""
        }
        return Pair(text, if (unshifted > 0) unshifted else 0)
    }

    private fun sendKey(keyCode: Int, action: Int, event: KeyEvent) {
        val s = session ?: return
        val client = viewClient
        val mods = metaMods(event, client)
        val (text, unshifted) = keyText(event, client)
        TerminalNative.nativeSendKey(s.id, keyCode, action, mods, text, unshifted)
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        val s = session ?: return super.onKeyDown(keyCode, event)
        val client = viewClient
        if (client != null && client.onKeyDown(keyCode, event, s)) {
            return true
        }
        val action = if (event.repeatCount > 0) 2 else 0
        sendKey(keyCode, action, event)
        return true
    }

    override fun onKeyUp(keyCode: Int, event: KeyEvent): Boolean {
        val s = session ?: return super.onKeyUp(keyCode, event)
        val client = viewClient
        if (client != null && client.onKeyUp(keyCode, event)) {
            return true
        }
        sendKey(keyCode, 1, event)
        return true
    }

    private fun sendTextToTerminal(text: String) {
        val s = session ?: return
        val client = viewClient
        val ctrlDown = client?.readControlKey() == true
        val altDown = client?.readAltKey() == true
        val shiftDown = client?.readShiftKey() == true
        val out = StringBuilder()
        for (ch in text) {
            var c = ch
            if (shiftDown && c in 'a'..'z') {
                c = c.uppercaseChar()
            }
            if (ctrlDown) {
                when (c) {
                    ' ' , '@', '2' -> out.append('\u0000')
                    '[' , '3' -> out.append('\u001b')
                    '\\', '4' -> out.append('\u001c')
                    ']' , '5' -> out.append('\u001d')
                    '^' , '6' -> out.append('\u001e')
                    '_' , '7', '/' -> out.append('\u001f')
                    '?' , '8' -> out.append('\u007f')
                    in 'a'..'z' -> out.append((c - 'a' + 1).toChar())
                    in 'A'..'Z' -> out.append((c - 'A' + 1).toChar())
                    else -> {
                        if (altDown) out.append('\u001b')
                        out.append(c)
                    }
                }
            } else {
                if (altDown) out.append('\u001b')
                out.append(if (c == '\n') '\r' else c)
            }
        }
        val bytes = out.toString().toByteArray(Charsets.UTF_8)
        s.write(bytes)
    }

    override fun onCheckIsTextEditor(): Boolean = true

    override fun onCreateInputConnection(outAttrs: EditorInfo): InputConnection {
        val client = viewClient
        outAttrs.inputType = if (client?.shouldEnforceCharBasedInput() != false) {
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        } else {
            InputType.TYPE_NULL
        }
        outAttrs.imeOptions = EditorInfo.IME_ACTION_NONE or EditorInfo.IME_FLAG_NO_FULLSCREEN or EditorInfo.IME_FLAG_NO_EXTRACT_UI
        return object : BaseInputConnection(this, false) {
            override fun getEditable(): android.text.Editable? = null

            override fun commitText(text: CharSequence?, newCursorPosition: Int): Boolean {
                if (text != null) sendTextToTerminal(text.toString())
                return true
            }

            override fun finishComposingText(): Boolean = true

            override fun setComposingText(text: CharSequence?, newCursorPosition: Int): Boolean = true

            override fun deleteSurroundingText(beforeLength: Int, afterLength: Int): Boolean {
                for (i in 0 until beforeLength) {
                    dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DEL))
                    dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_DEL))
                }
                for (i in 0 until afterLength) {
                    dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_FORWARD_DEL))
                    dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_FORWARD_DEL))
                }
                return true
            }

            override fun sendKeyEvent(event: KeyEvent): Boolean {
                return dispatchKeyEvent(event)
            }
        }
    }

    // ---------------------------------------------------------------- touch

    private fun cellCoords(x: Float, y: Float): Pair<Int, Int> {
        val col = floor(x / cellW).toInt().coerceAtLeast(0)
        val row = floor(y / cellH).toInt().coerceAtLeast(0)
        return Pair(col, row)
    }

    private fun startSelection(x: Float, y: Float, kind: Int) {
        val s = session ?: return
        val (col, row) = cellCoords(x, y)
        selecting = true
        TerminalNative.nativeSelectStart(s.id, col, row, kind)
        showSelectionActionMode()
        forceRedraw = true
        wakeRender()
    }

    private fun finishSelection() {
        selecting = false
        actionMode?.finish()
        actionMode = null
        val s = session ?: return
        TerminalNative.nativeSelectClear(s.id)
        forceRedraw = true
        wakeRender()
    }

    private fun showSelectionActionMode() {
        if (actionMode != null) return
        actionMode = startActionMode(object : ActionMode.Callback {
            override fun onCreateActionMode(mode: ActionMode, menu: Menu): Boolean {
                menu.add(Menu.NONE, 1, 1, android.R.string.copy)
                menu.add(Menu.NONE, 2, 2, android.R.string.paste)
                menu.add(Menu.NONE, 3, 3, android.R.string.selectAll)
                return true
            }

            override fun onPrepareActionMode(mode: ActionMode, menu: Menu): Boolean = false

            override fun onActionItemClicked(mode: ActionMode, item: MenuItem): Boolean {
                val s = session ?: return false
                return when (item.itemId) {
                    1 -> {
                        val text = TerminalNative.nativeCopySelection(s.id)
                        if (text != null) {
                            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                            cm.setPrimaryClip(ClipData.newPlainText("terminal", text))
                        }
                        mode.finish()
                        true
                    }
                    2 -> {
                        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                        val text = cm.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(context)?.toString()
                        if (!text.isNullOrEmpty()) s.paste(text)
                        mode.finish()
                        true
                    }
                    3 -> {
                        TerminalNative.nativeSelectAll(s.id)
                        forceRedraw = true
                        wakeRender()
                        true
                    }
                    else -> false
                }
            }

            override fun onDestroyActionMode(mode: ActionMode) {
                actionMode = null
                selecting = false
                val s = session
                if (s != null) {
                    TerminalNative.nativeSelectClear(s.id)
                    forceRedraw = true
                    wakeRender()
                }
            }
        }, ActionMode.TYPE_FLOATING)
    }

    private fun sendMouse(action: Int, button: Int, x: Float, y: Float) {
        val s = session ?: return
        val client = viewClient
        var mods = 0
        if (client?.readShiftKey() == true) mods = mods or 1
        if (client?.readControlKey() == true) mods = mods or 2
        if (client?.readAltKey() == true) mods = mods or 4
        TerminalNative.nativeSendMouse(
            s.id, action, button, mods, x, y,
            max(1, pendingWidth), max(1, pendingHeight),
            max(1, cellW), max(1, cellH),
        )
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        val s = session ?: return true
        scaleDetector.onTouchEvent(event)
        if (event.pointerCount > 1 || scaleDetector.isInProgress) {
            return true
        }
        gestureDetector.onTouchEvent(event)
        val fromMouse = event.isFromSource(InputDevice.SOURCE_MOUSE)

        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = event.x
                downY = event.y
                lastTouchX = event.x
                lastTouchY = event.y
                scrollAccum = 0f
                dragging = false
                downTime = SystemClock.uptimeMillis()
                mouseTapPending = false
                touchWheelScrolling = false
                if (s.isMouseTracking && !selecting && !fromMouse) {
                    // Defer the left press until release: a tap is a click, a
                    // vertical drag is wheel up/down, never a left-button drag.
                    mouseTapPending = true
                }
            }
            MotionEvent.ACTION_MOVE -> {
                val dy = event.y - lastTouchY
                lastTouchX = event.x
                lastTouchY = event.y
                if (selecting) {
                    val (col, row) = cellCoords(event.x, event.y)
                    TerminalNative.nativeSelectUpdate(s.id, col, row)
                    forceRedraw = true
                    wakeRender()
                } else if (s.isMouseTracking) {
                    if (fromMouse) {
                        if (event.buttonState != 0) {
                            sendMouse(2, pressedMouseButton, event.x, event.y)
                        }
                    } else if (mouseTapPending || touchWheelScrolling) {
                        val dx = abs(event.x - downX)
                        val ady = abs(event.y - downY)
                        if (mouseTapPending && (dx > touchSlop || ady > touchSlop)) {
                            mouseTapPending = false
                            touchWheelScrolling = ady >= dx
                            scrollAccum = 0f
                        }
                        if (touchWheelScrolling) {
                            scrollAccum += dy
                            val notches = (scrollAccum / cellH).toInt().coerceIn(-10, 10)
                            if (notches != 0) {
                                scrollAccum -= notches * cellH
                                // Finger down reveals older content = wheel up (3);
                                // finger up reveals newer content = wheel down (4).
                                val button = if (notches > 0) 3 else 4
                                repeat(abs(notches)) {
                                    sendMouse(0, button, event.x, event.y)
                                    sendMouse(1, button, event.x, event.y)
                                }
                            }
                        }
                    }
                } else if (abs(event.x - downX) > cellW || abs(event.y - downY) > cellH) {
                    dragging = true
                    scrollAccum += dy
                    val lines = (scrollAccum / cellH).toInt()
                    if (lines != 0) {
                        scrollAccum -= lines * cellH
                        scrollLines(s, lines)
                    }
                }
            }
            MotionEvent.ACTION_UP -> {
                if (s.isMouseTracking) {
                    if (fromMouse) {
                        if (pressedMouseButton >= 0) {
                            sendMouse(1, pressedMouseButton, event.x, event.y)
                            pressedMouseButton = -1
                        }
                    } else if (mouseTapPending && !selecting) {
                        sendMouse(0, 0, event.x, event.y)
                        sendMouse(1, 0, event.x, event.y)
                    }
                }
                mouseTapPending = false
                touchWheelScrolling = false
                scrollAccum = 0f
            }
            MotionEvent.ACTION_CANCEL -> {
                mouseTapPending = false
                touchWheelScrolling = false
                scrollAccum = 0f
                if (s.isMouseTracking && fromMouse && pressedMouseButton >= 0) {
                    sendMouse(1, pressedMouseButton, event.x, event.y)
                    pressedMouseButton = -1
                }
                if (selecting) finishSelection()
            }
            MotionEvent.ACTION_SCROLL -> {
                val vscroll = event.getAxisValue(MotionEvent.AXIS_VSCROLL)
                if (s.isMouseTracking) {
                    if (vscroll != 0f) {
                        val button = if (vscroll > 0) 3 else 4
                        val count = max(1, abs(vscroll).roundToInt()).coerceAtMost(10)
                        repeat(count) {
                            sendMouse(0, button, event.x, event.y)
                            sendMouse(1, button, event.x, event.y)
                        }
                    }
                } else if (vscroll != 0f) {
                    val lines = if (vscroll > 0) -3 else 3
                    scrollLines(s, lines)
                }
            }
            MotionEvent.ACTION_BUTTON_PRESS -> {
                val button = when (event.actionButton) {
                    MotionEvent.BUTTON_PRIMARY -> 0
                    MotionEvent.BUTTON_TERTIARY -> 1
                    MotionEvent.BUTTON_SECONDARY -> 2
                    else -> -1
                }
                if (button >= 0 && s.isMouseTracking) {
                    pressedMouseButton = button
                    sendMouse(0, button, event.x, event.y)
                }
            }
            MotionEvent.ACTION_BUTTON_RELEASE -> {
                val button = when (event.actionButton) {
                    MotionEvent.BUTTON_PRIMARY -> 0
                    MotionEvent.BUTTON_TERTIARY -> 1
                    MotionEvent.BUTTON_SECONDARY -> 2
                    else -> -1
                }
                if (button >= 0 && s.isMouseTracking) {
                    sendMouse(1, button, event.x, event.y)
                    if (pressedMouseButton == button) pressedMouseButton = -1
                }
            }
            MotionEvent.ACTION_HOVER_MOVE -> {
                if (s.isMouseTracking) {
                    sendMouse(2, -1, event.x, event.y)
                }
            }
        }
        return true
    }

    private fun scrollLines(s: TerminalSession, lines: Int) {
        if (s.isAltScreen) {
            val keyCode = if (lines > 0) KeyEvent.KEYCODE_DPAD_UP else KeyEvent.KEYCODE_DPAD_DOWN
            val count = abs(lines).coerceAtMost(10)
            repeat(count) {
                val down = KeyEvent(KeyEvent.ACTION_DOWN, keyCode)
                val mods = metaMods(down, viewClient)
                val (text, unshifted) = keyText(down, viewClient)
                TerminalNative.nativeSendKey(s.id, keyCode, 0, mods, text, unshifted)
                TerminalNative.nativeSendKey(s.id, keyCode, 1, mods, text, unshifted)
            }
        } else {
            TerminalNative.nativeScroll(s.id, lines)
            forceRedraw = true
            wakeRender()
        }
    }

    override fun onGenericMotionEvent(event: MotionEvent): Boolean {
        val s = session ?: return super.onGenericMotionEvent(event)
        if (event.action == MotionEvent.ACTION_SCROLL && s.isMouseTracking) {
            val vscroll = event.getAxisValue(MotionEvent.AXIS_VSCROLL)
            if (vscroll != 0f) {
                val button = if (vscroll > 0) 3 else 4
                sendMouse(0, button, event.x, event.y)
                sendMouse(1, button, event.x, event.y)
                return true
            }
        }
        if (event.action == MotionEvent.ACTION_HOVER_MOVE && s.isMouseTracking) {
            sendMouse(2, -1, event.x, event.y)
            return true
        }
        return super.onGenericMotionEvent(event)
    }

    override fun onFocusChanged(gainFocus: Boolean, direction: Int, previouslyFocusedRect: android.graphics.Rect?) {
        super.onFocusChanged(gainFocus, direction, previouslyFocusedRect)
        val s = session ?: return
        TerminalNative.nativeFocus(s.id, gainFocus)
    }
}
