package com.fnmapper

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.RectF
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View

class OverlayView(ctx: Context, private val svc: MapperService) : View(ctx) {
    private val d = ctx.resources.displayMetrics.density
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val labels = arrayOf("+ Tecla", "Disparo", "Apuntar", "Joystick", "Cámara", "Listo")
    private val actions = arrayOf("KEY", "M1", "M2", "JOY", "CAM", "")
    private val closeRect = RectF(0f, 0f, 56f * d, 56f * d)

    init {
        setOnCapturedPointerListener { _, ev -> svc.onCaptured(ev); true }
    }

    fun barHit(x: Float, y: Float): Int {
        if (y > 56f * d) return -1
        val cell = width / 6f
        return (x / cell).toInt().coerceIn(0, 5)
    }

    override fun onDraw(c: Canvas) {
        when (svc.mode) {
            MapperService.Mode.MENU -> drawClose(c)
            MapperService.Mode.EDIT -> drawEditor(c)
            else -> {}
        }
    }

    private fun drawClose(c: Canvas) {
        paint.reset(); paint.isAntiAlias = true
        paint.style = Paint.Style.FILL
        paint.color = Color.argb(150, 200, 0, 0)
        c.drawCircle(28f * d, 28f * d, 20f * d, paint)
        paint.color = Color.WHITE
        paint.textSize = 18f * d
        paint.textAlign = Paint.Align.CENTER
        c.drawText("X", 28f * d, 34f * d, paint)
    }

    private fun label(k: String): String = when {
        k == "JOY" -> "JOY"
        k == "CAM" -> "CAM"
        k == "M1" -> "CLIC IZQ"
        k == "M2" -> "CLIC DER"
        k.startsWith("K") -> KeyEvent.keyCodeToString(k.substring(1).toIntOrNull() ?: 0).removePrefix("KEYCODE_")
        else -> k
    }

    private fun drawEditor(c: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        paint.reset(); paint.isAntiAlias = true
        paint.style = Paint.Style.FILL
        paint.color = Color.argb(100, 0, 0, 0)
        c.drawRect(0f, 0f, w, h, paint)

        svc.edit["CAM"]?.let { p ->
            val cx = p.x * w
            val cy = p.y * h
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = 3f * d
            paint.color = Color.rgb(0, 229, 255)
            paint.pathEffect = DashPathEffect(floatArrayOf(20f * d, 12f * d), 0f)
            c.drawRect(
                cx - MapperService.ZONE_HW * w, cy - MapperService.ZONE_HH * h,
                cx + MapperService.ZONE_HW * w, cy + MapperService.ZONE_HH * h, paint
            )
            paint.pathEffect = null
        }

        val joyR = Prefs.getInt(context, "joyr", 10) / 100f * h
        for ((k, p) in svc.edit) {
            val x = p.x * w
            val y = p.y * h
            val r = when (k) {
                "JOY" -> joyR
                "CAM" -> 14f * d
                else -> 28f * d
            }
            paint.style = Paint.Style.FILL
            paint.color = Color.argb(90, 30, 144, 255)
            c.drawCircle(x, y, r, paint)
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = 2f * d
            paint.color = Color.WHITE
            c.drawCircle(x, y, r, paint)
            paint.style = Paint.Style.FILL
            paint.textSize = 12f * d
            paint.textAlign = Paint.Align.CENTER
            c.drawText(label(k), x, y + 4f * d, paint)
        }

        svc.pending?.let { p ->
            paint.style = Paint.Style.FILL
            paint.color = Color.argb(150, 255, 214, 0)
            c.drawCircle(p.x * w, p.y * h, 28f * d, paint)
        }

        val cell = w / 6f
        for (i in 0 until 6) {
            val sel = actions[i].isNotEmpty() && svc.editAction == actions[i]
            paint.style = Paint.Style.FILL
            paint.color = if (sel) Color.rgb(30, 136, 229) else Color.argb(220, 34, 34, 34)
            c.drawRect(i * cell + 2f, 0f, (i + 1) * cell - 2f, 56f * d, paint)
            paint.color = Color.WHITE
            paint.textSize = 14f * d
            paint.textAlign = Paint.Align.CENTER
            c.drawText(labels[i], i * cell + cell / 2f, 34f * d, paint)
        }
        paint.style = Paint.Style.FILL
        paint.color = Color.argb(200, 0, 0, 0)
        c.drawRect(0f, 56f * d, w, 92f * d, paint)
        paint.color = Color.WHITE
        paint.textSize = 14f * d
        paint.textAlign = Paint.Align.CENTER
        c.drawText(svc.editMsg, w / 2f, 80f * d, paint)
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (e.actionMasked == MotionEvent.ACTION_DOWN) {
            when (svc.mode) {
                MapperService.Mode.MENU -> {
                    if (closeRect.contains(e.x, e.y)) svc.setMode(MapperService.Mode.OFF)
                    else svc.menuTap(e.rawX, e.rawY)
                }
                MapperService.Mode.EDIT -> svc.editTap(e.x, e.y, barHit(e.x, e.y))
                else -> {}
            }
        }
        return true
    }

    override fun onGenericMotionEvent(e: MotionEvent): Boolean {
        if (svc.mode == MapperService.Mode.MENU && e.actionMasked == MotionEvent.ACTION_SCROLL) {
            svc.menuScroll(e.rawX, e.rawY, e.getAxisValue(MotionEvent.AXIS_VSCROLL))
            return true
        }
        return super.onGenericMotionEvent(e)
    }

    override fun onWindowFocusChanged(hasWindowFocus: Boolean) {
        super.onWindowFocusChanged(hasWindowFocus)
        if (hasWindowFocus && svc.mode == MapperService.Mode.GAME) {
            requestFocus()
            requestPointerCapture()
        }
    }
}
