package com.fnmapper

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.accessibilityservice.GestureDescription.StrokeDescription
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.PointF
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.DisplayMetrics
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.widget.Toast
import kotlin.math.abs
import kotlin.math.sqrt

class MapperService : AccessibilityService() {

    enum class Mode { OFF, MENU, GAME, EDIT }

    companion object {
        var instance: MapperService? = null
        const val TICK = 40L
        const val ZONE_HW = 0.17f
        const val ZONE_HH = 0.30f
    }

    class Finger(var x: Float, var y: Float) {
        var tx = x
        var ty = y
        var stroke: StrokeDescription? = null
        var releasing = false
        var sentFinal = false
        var rePress = false
        var rePressRelease = false
        var rpx = 0f
        var rpy = 0f
    }

    var mode = Mode.OFF
    var edit = mutableMapOf<String, PointF>()
    var editMsg = ""
    var editAction: String? = null
    var pending: PointF? = null

    private var bindings = mutableMapOf<String, PointF>()
    private var overlay: OverlayView? = null
    private var lp: WindowManager.LayoutParams? = null
    private lateinit var wm: WindowManager
    private val handler = Handler(Looper.getMainLooper())
    private var sw = 1080
    private var sh = 1920
    private val fingers = LinkedHashMap<String, Finger>()
    private var dispatching = false
    private var posted = false
    private val held = HashSet<Int>()
    private var accX = 0f
    private var accY = 0f
    private var sdx = 0f
    private var sdy = 0f
    private var prevButtons = 0
    private var menuBusy = false
    private var sens = 1.2f
    private var smooth = 0.3f
    private var joyR = 0.10f

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        wm = getSystemService(WINDOW_SERVICE) as WindowManager
        loadConfig()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}
    override fun onInterrupt() {}

    override fun onUnbind(intent: android.content.Intent?): Boolean {
        if (::wm.isInitialized) setMode(Mode.OFF)
        instance = null
        return super.onUnbind(intent)
    }

    // ---------- Configuración ----------
    fun loadConfig() {
        bindings = Prefs.loadBindings(this)
        reloadConfig()
    }

    fun reloadConfig() {
        sens = Prefs.getInt(this, "sens", 12) / 10f
        smooth = Prefs.getInt(this, "smooth", 30) / 100f
        joyR = Prefs.getInt(this, "joyr", 10) / 100f
    }

    @Suppress("DEPRECATION")
    private fun readScreen() {
        val dm = DisplayMetrics()
        wm.defaultDisplay.getRealMetrics(dm)
        sw = dm.widthPixels
        sh = dm.heightPixels
    }

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_SHORT).show()

    // ---------- Modos ----------
    fun start() { loadConfig(); setMode(Mode.MENU) }
    fun stop() { setMode(Mode.OFF) }

    fun openEditor() {
        loadConfig()
        edit = bindings.mapValues { PointF(it.value.x, it.value.y) }.toMutableMap()
        editAction = null
        pending = null
        editMsg = "Elige una acción arriba. Toca un círculo para borrarlo."
        setMode(Mode.EDIT)
    }

    private fun removeOverlay() {
        overlay?.let {
            try { it.releasePointerCapture() } catch (e: Exception) {}
            try { wm.removeView(it) } catch (e: Exception) {}
        }
        overlay = null
        lp = null
    }

    fun setMode(m: Mode) {
        releaseAll()
        mode = m
        removeOverlay()
        if (m == Mode.OFF) { toast("Mapeo apagado"); return }
        readScreen()
        var flags = WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
        flags = if (m == Mode.GAME) {
            flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        } else {
            flags or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
        }
        val p = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            flags,
            PixelFormat.TRANSLUCENT
        )
        if (Build.VERSION.SDK_INT >= 28) {
            p.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }
        val v = OverlayView(this, this)
        try { wm.addView(v, p) } catch (e: Exception) { toast("No pude crear la capa"); mode = Mode.OFF; return }
        overlay = v
        lp = p
        if (m == Mode.GAME) {
            v.isFocusable = true
            v.isFocusableInTouchMode = true
            v.requestFocus()
            v.postDelayed({ if (mode == Mode.GAME) v.requestPointerCapture() }, 250)
            val c = bindings["CAM"] ?: PointF(0.72f, 0.45f)
            pressFinger("cam", c.x * sw, c.y * sh)
        }
        toast(when (m) {
            Mode.GAME -> "MODO JUEGO (Esc = menú)"
            Mode.MENU -> "MODO MENÚ (Esc = juego)"
            Mode.EDIT -> "EDITOR"
            else -> ""
        })
    }

    private fun setOverlayTouchable(t: Boolean) {
        val p = lp ?: return
        val v = overlay ?: return
        p.flags = if (t) p.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv()
        else p.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        try { wm.updateViewLayout(v, p) } catch (e: Exception) {}
    }

    // ---------- Teclado ----------
    override fun onKeyEvent(e: KeyEvent): Boolean {
        val code = e.keyCode
        val down = e.action == KeyEvent.ACTION_DOWN
        val first = down && e.repeatCount == 0

        if (code == KeyEvent.KEYCODE_F12) {
            if (first) { if (mode == Mode.OFF) start() else stop() }
            return true
        }
        if (code == KeyEvent.KEYCODE_F11) {
            if (first && mode != Mode.EDIT) openEditor()
            return true
        }
        if (mode == Mode.OFF) return false
        if (mode == Mode.EDIT) {
            if (first) onEditorKey(code)
            return true
        }
        if (code == KeyEvent.KEYCODE_ESCAPE) {
            if (first) setMode(if (mode == Mode.GAME) Mode.MENU else Mode.GAME)
            return true
        }
        if (mode != Mode.GAME) return false

        when (code) {
            KeyEvent.KEYCODE_W, KeyEvent.KEYCODE_A, KeyEvent.KEYCODE_S, KeyEvent.KEYCODE_D -> {
                if (down) held.add(code) else held.remove(code)
                if (held.isEmpty()) {
                    releaseFinger("joy")
                } else {
                    val j = bindings["JOY"] ?: PointF(0.16f, 0.68f)
                    pressFinger("joy", j.x * sw, j.y * sh)
                }
                return true
            }
        }
        val p = bindings["K$code"]
        if (p != null) {
            if (first) pressFinger("K$code", p.x * sw, p.y * sh)
            else if (!down) releaseFinger("K$code")
            return true
        }
        return false
    }

    // ---------- Ratón (captura de puntero) ----------
    fun onCaptured(ev: MotionEvent) {
        if (mode != Mode.GAME) return
        val rel = ev.isFromSource(InputDevice.SOURCE_MOUSE_RELATIVE)
        var dx = if (rel) ev.x else ev.getAxisValue(MotionEvent.AXIS_RELATIVE_X)
        var dy = if (rel) ev.y else ev.getAxisValue(MotionEvent.AXIS_RELATIVE_Y)
        for (i in 0 until ev.historySize) {
            dx += if (rel) ev.getHistoricalX(i) else ev.getHistoricalAxisValue(MotionEvent.AXIS_RELATIVE_X, i)
            dy += if (rel) ev.getHistoricalY(i) else ev.getHistoricalAxisValue(MotionEvent.AXIS_RELATIVE_Y, i)
        }
        accX += dx
        accY += dy
        val b = ev.buttonState
        val changed = b xor prevButtons
        if ((changed and MotionEvent.BUTTON_PRIMARY) != 0) btn("M1", (b and MotionEvent.BUTTON_PRIMARY) != 0)
        if ((changed and MotionEvent.BUTTON_SECONDARY) != 0) btn("M2", (b and MotionEvent.BUTTON_SECONDARY) != 0)
        prevButtons = b
    }

    private fun btn(code: String, down: Boolean) {
        val p = bindings[code] ?: return
        if (down) pressFinger(code, p.x * sw, p.y * sh) else releaseFinger(code)
    }

    // ---------- Modo menú: ratón = toque ----------
    fun menuTap(x: Float, y: Float) {
        if (menuBusy) return
        val p = Path()
        p.moveTo(x.coerceIn(0f, sw - 1f), y.coerceIn(0f, sh - 1f))
        oneShot(p, 50L)
    }

    fun menuScroll(x: Float, y: Float, v: Float) {
        if (menuBusy) return
        val p = Path()
        p.moveTo(x.coerceIn(0f, sw - 1f), y.coerceIn(0f, sh - 1f))
        p.lineTo(x.coerceIn(0f, sw - 1f), (y + v * 300f).coerceIn(0f, sh - 1f))
        oneShot(p, 220L)
    }

    private fun oneShot(path: Path, dur: Long) {
        menuBusy = true
        setOverlayTouchable(false)
        handler.postDelayed({
            val ok = try {
                dispatchGesture(
                    GestureDescription.Builder().addStroke(StrokeDescription(path, 0, dur)).build(),
                    object : AccessibilityService.GestureResultCallback() {
                        override fun onCompleted(g: GestureDescription?) { oneShotDone() }
                        override fun onCancelled(g: GestureDescription?) { oneShotDone() }
                    }, null
                )
            } catch (e: Exception) { false }
            if (!ok) oneShotDone()
        }, 60)
    }

    private fun oneShotDone() {
        menuBusy = false
        if (mode == Mode.MENU) setOverlayTouchable(true)
    }

    // ---------- Editor ----------
    fun editTap(x: Float, y: Float, bar: Int) {
        val v = overlay
        if (bar >= 0) {
            when (bar) {
                0 -> { editAction = "KEY"; pending = null; editMsg = "Toca en la pantalla donde va el botón" }
                1 -> { editAction = "M1"; pending = null; editMsg = "Toca donde va el DISPARO (clic izquierdo)" }
                2 -> { editAction = "M2"; pending = null; editMsg = "Toca donde va APUNTAR (clic derecho)" }
                3 -> { editAction = "JOY"; pending = null; editMsg = "Toca el centro del joystick" }
                4 -> { editAction = "CAM"; pending = null; editMsg = "Toca el centro de la zona de cámara" }
                5 -> {
                    Prefs.saveBindings(this, edit)
                    loadConfig()
                    setMode(Mode.MENU)
                    return
                }
            }
            v?.invalidate()
            return
        }
        val ow = (v?.width ?: sw).toFloat().coerceAtLeast(1f)
        val oh = (v?.height ?: sh).toFloat().coerceAtLeast(1f)
        val action = editAction
        if (action == null) {
            val dens = resources.displayMetrics.density
            val hit = edit.entries.firstOrNull {
                val dx = it.value.x * ow - x
                val dy = it.value.y * oh - y
                sqrt(dx * dx + dy * dy) < 40f * dens
            }
            if (hit != null && hit.key != "JOY" && hit.key != "CAM") {
                edit.remove(hit.key)
                editMsg = "Borrado"
            }
        } else {
            val p = PointF((x / ow).coerceIn(0f, 1f), (y / oh).coerceIn(0f, 1f))
            if (action == "KEY") {
                pending = p
                editMsg = "Ahora pulsa la tecla del teclado"
            } else {
                edit[action] = p
                editAction = null
                editMsg = "Guardado. Elige otra acción o 'Listo'"
            }
        }
        v?.invalidate()
    }

    private fun onEditorKey(code: Int) {
        if (code == KeyEvent.KEYCODE_ESCAPE) {
            pending = null; editAction = null; editMsg = "Cancelado"
            overlay?.invalidate(); return
        }
        val p = pending ?: return
        if (code == KeyEvent.KEYCODE_W || code == KeyEvent.KEYCODE_A ||
            code == KeyEvent.KEYCODE_S || code == KeyEvent.KEYCODE_D) {
            editMsg = "W A S D son del joystick. Elige otra tecla"
            overlay?.invalidate(); return
        }
        edit["K$code"] = p
        pending = null
        editAction = null
        editMsg = "Asignada: " + KeyEvent.keyCodeToString(code).removePrefix("KEYCODE_")
        overlay?.invalidate()
    }

    // ---------- Motor de dedos virtuales ----------
    private fun pressFinger(id: String, x: Float, y: Float) {
        val f = fingers[id]
        if (f == null) {
            fingers[id] = Finger(x, y)
            kick()
            return
        }
        if (f.releasing || f.sentFinal) {
            f.rePress = true
            f.rePressRelease = false
            f.rpx = x
            f.rpy = y
        }
    }

    private fun releaseFinger(id: String) {
        val f = fingers[id] ?: return
        if (f.rePress) f.rePressRelease = true else f.releasing = true
        kick()
    }

    private fun releaseAll() {
        val it = fingers.entries.iterator()
        while (it.hasNext()) {
            val f = it.next().value
            if (f.stroke == null && !f.sentFinal) { it.remove(); continue }
            f.releasing = true
            f.rePress = false
            f.rePressRelease = false
        }
        held.clear()
        accX = 0f; accY = 0f; sdx = 0f; sdy = 0f
        prevButtons = 0
        kick()
    }

    private fun resetStrokes() {
        val it = fingers.entries.iterator()
        while (it.hasNext()) {
            val f = it.next().value
            if (f.releasing || f.sentFinal) { it.remove() } else { f.stroke = null; f.sentFinal = false }
        }
    }

    private fun kick() {
        if (!posted && !dispatching) {
            posted = true
            handler.post { posted = false; tick() }
        }
    }

    private fun updateTargets() {
        val jf = fingers["joy"]
        if (jf != null && !jf.releasing && !jf.sentFinal) {
            val j = bindings["JOY"] ?: PointF(0.16f, 0.68f)
            val cx = j.x * sw
            val cy = j.y * sh
            val r = joyR * sh
            var dx = 0f
            var dy = 0f
            if (held.contains(KeyEvent.KEYCODE_D)) dx += 1f
            if (held.contains(KeyEvent.KEYCODE_A)) dx -= 1f
            if (held.contains(KeyEvent.KEYCODE_S)) dy += 1f
            if (held.contains(KeyEvent.KEYCODE_W)) dy -= 1f
            val len = sqrt(dx * dx + dy * dy)
            if (len > 0f) { jf.tx = cx + dx / len * r; jf.ty = cy + dy / len * r }
            else { jf.tx = cx; jf.ty = cy }
        }
        val cf = fingers["cam"]
        if (cf != null && !cf.releasing && !cf.sentFinal) {
            val c = bindings["CAM"] ?: PointF(0.72f, 0.45f)
            val ccx = c.x * sw
            val ccy = c.y * sh
            sdx = sdx * smooth + accX * (1f - smooth)
            sdy = sdy * smooth + accY * (1f - smooth)
            accX = 0f; accY = 0f
            if (abs(sdx) < 0.05f) sdx = 0f
            if (abs(sdy) < 0.05f) sdy = 0f
            val nx = cf.x + sdx * sens
            val ny = cf.y + sdy * sens
            val l = ccx - ZONE_HW * sw
            val r = ccx + ZONE_HW * sw
            val t = ccy - ZONE_HH * sh
            val b = ccy + ZONE_HH * sh
            if (nx < l || nx > r || ny < t || ny > b) {
                cf.releasing = true
                cf.rePress = true
                cf.rePressRelease = false
                cf.rpx = ccx
                cf.rpy = ccy
                cf.tx = cf.x
                cf.ty = cf.y
            } else {
                cf.tx = nx
                cf.ty = ny
            }
        }
    }

    private fun tick() {
        if (dispatching || fingers.isEmpty()) return
        updateTargets()
        val builder = GestureDescription.Builder()
        val used = ArrayList<Pair<String, Finger>>()
        val max = GestureDescription.getMaxStrokeCount()
        try {
            for ((id, f) in fingers) {
                if (used.size >= max) break
                val p = Path()
                val x0 = f.x.coerceIn(0f, sw - 1f)
                val y0 = f.y.coerceIn(0f, sh - 1f)
                val x1 = f.tx.coerceIn(0f, sw - 1f)
                val y1 = f.ty.coerceIn(0f, sh - 1f)
                p.moveTo(x0, y0)
                if (x1 != x0 || y1 != y0) p.lineTo(x1, y1)
                val cont = !f.releasing
                val prev = f.stroke
                val sd = if (prev == null) StrokeDescription(p, 0, TICK, cont)
                else prev.continueStroke(p, 0, TICK, cont)
                builder.addStroke(sd)
                f.stroke = sd
                if (!cont) f.sentFinal = true
                used.add(id to f)
            }
        } catch (e: Exception) {
            resetStrokes()
            return
        }
        if (used.isEmpty()) return
        dispatching = true
        val ok = try {
            dispatchGesture(builder.build(), object : AccessibilityService.GestureResultCallback() {
                override fun onCompleted(g: GestureDescription?) { finishTick(used, true) }
                override fun onCancelled(g: GestureDescription?) { finishTick(used, false) }
            }, null)
        } catch (e: Exception) { false }
        if (!ok) {
            dispatching = false
            resetStrokes()
            handler.postDelayed({ kick() }, 100)
        }
    }

    private fun finishTick(used: List<Pair<String, Finger>>, ok: Boolean) {
        dispatching = false
        for ((id, f) in used) {
            if (fingers[id] !== f) continue
            if (f.sentFinal) {
                if (f.rePress) {
                    f.x = f.rpx; f.y = f.rpy; f.tx = f.rpx; f.ty = f.rpy
                    f.stroke = null
                    f.releasing = f.rePressRelease
                    f.sentFinal = false
                    f.rePress = false
                    f.rePressRelease = false
                } else {
                    fingers.remove(id)
                }
            } else if (ok) {
                f.x = f.tx
                f.y = f.ty
            } else {
                f.stroke = null
            }
        }
        if (fingers.isNotEmpty()) kick()
    }
}
