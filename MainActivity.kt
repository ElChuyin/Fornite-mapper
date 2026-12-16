package com.fnmapper

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast

class MainActivity : Activity() {
    private lateinit var status: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val pad = (16 * resources.displayMetrics.density).toInt()
        val root = LinearLayout(this)
        root.orientation = LinearLayout.VERTICAL
        root.setPadding(pad, pad, pad, pad)

        fun text(t: String, size: Float = 15f): TextView {
            val v = TextView(this)
            v.text = t
            v.textSize = size
            v.setPadding(0, pad / 2, 0, pad / 2)
            root.addView(v)
            return v
        }

        fun button(label: String, action: () -> Unit) {
            val b = Button(this)
            b.text = label
            b.setOnClickListener { action() }
            root.addView(b)
        }

        fun slider(label: String, key: String, min: Int, max: Int, def: Int) {
            val cur = Prefs.getInt(this, key, def)
            val t = text("$label: $cur")
            val s = SeekBar(this)
            s.max = max - min
            s.progress = cur - min
            s.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                    val v = p + min
                    Prefs.setInt(this@MainActivity, key, v)
                    t.text = "$label: $v"
                    MapperService.instance?.reloadConfig()
                }
                override fun onStartTrackingTouch(sb: SeekBar?) {}
                override fun onStopTrackingTouch(sb: SeekBar?) {}
            })
            root.addView(s)
        }

        text("FN Mapper", 24f)
        status = text("")

        button("1. Abrir ajustes de Accesibilidad") {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        }
        button("2. Iniciar mapeo (modo menú)") {
            val s = MapperService.instance
            if (s == null) toast("Primero activa el servicio en Accesibilidad")
            else { s.start(); toast("Listo. Abre Fortnite."); moveTaskToBack(true) }
        }
        button("Editor de botones (se abre encima)") {
            val s = MapperService.instance
            if (s == null) toast("Primero activa el servicio en Accesibilidad")
            else { s.openEditor(); moveTaskToBack(true) }
        }
        button("Detener mapeo") { MapperService.instance?.stop() }

        slider("Sensibilidad de cámara", "sens", 1, 50, 12)
        slider("Suavizado de cámara (%)", "smooth", 0, 80, 30)
        slider("Radio del joystick (% de alto)", "joyr", 5, 25, 10)

        text(
            "Atajos del teclado:\n" +
            "F12 = encender / apagar\n" +
            "Esc = cambiar entre MODO MENÚ y MODO JUEGO\n" +
            "F11 = abrir el editor de botones\n\n" +
            "Modo menú: el mouse es un cursor y cada clic es un toque. La rueda desliza.\n" +
            "Modo juego: el mouse mueve la cámara (no se mapea), W A S D mueven el joystick, " +
            "clic izq / der y las demás teclas tocan donde las pongas en el editor.\n\n" +
            "Si algo se atora, toca la X roja (arriba a la izquierda) en modo menú, o pulsa F12."
        )

        val sv = ScrollView(this)
        sv.addView(root)
        setContentView(sv)
    }

    override fun onResume() {
        super.onResume()
        status.text = if (MapperService.instance != null) "Servicio: ACTIVO"
        else "Servicio: apagado. Actívalo en Accesibilidad > FN Mapper."
    }

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_LONG).show()
}
