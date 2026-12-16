package com.example.fpscounter

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import rikka.shizuku.Shizuku

class MainActivity : Activity() {
    private lateinit var box: LinearLayout
    private lateinit var status: TextView
    private lateinit var pingBtn: Button
    private lateinit var prefs: Prefs
    private val handler = Handler(Looper.getMainLooper())
    private val onPerm = Shizuku.OnRequestPermissionResultListener { _, _ -> runOnUiThread { refresh() } }
    private val onBinder = Shizuku.OnBinderReceivedListener { runOnUiThread { refresh() } }
    private val ticker = object : Runnable {
        override fun run() {
            refresh()
            handler.postDelayed(this, 1000)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = Prefs(this)
        val pad = (20 * resources.displayMetrics.density).toInt()
        box = LinearLayout(this)
        box.orientation = LinearLayout.VERTICAL
        box.setPadding(pad, pad * 2, pad, pad)
        val scroll = ScrollView(this)
        scroll.addView(box)
        setContentView(scroll)
        build()
        Shizuku.addRequestPermissionResultListener(onPerm)
        Shizuku.addBinderReceivedListener(onBinder)
    }

    override fun onResume() {
        super.onResume()
        handler.post(ticker)
    }

    override fun onPause() {
        handler.removeCallbacks(ticker)
        super.onPause()
    }

    override fun onDestroy() {
        Shizuku.removeRequestPermissionResultListener(onPerm)
        Shizuku.removeBinderReceivedListener(onBinder)
        super.onDestroy()
    }

    private fun build() {
        box.addView(tv("FPS Counter", 28f))
        status = tv("", 14f)
        box.addView(status)

        box.addView(btn("1. Izinkan tampil di atas aplikasi lain") {
            startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
        })
        box.addView(btn("2. Izinkan Shizuku") {
            if (!ShellRunner.binderAlive()) toast("Buka aplikasi Shizuku dan jalankan dulu")
            else Shizuku.requestPermission(1)
        })
        box.addView(btn("▶  Mulai") { start() })
        box.addView(btn("■  Berhenti") { stopService(Intent(this, OverlayService::class.java)) })

        box.addView(tv("\nTampilan", 16f))
        slider("Ukuran teks", 10, 60, prefs.size, " sp") { v ->
            prefs.size = v
            push()
        }
        slider("Posisi horizontal (kiri ke kanan)", 0, 100, prefs.posX, "%") { v ->
            prefs.posX = v
            push()
        }
        slider("Posisi vertikal (atas ke bawah)", 0, 100, prefs.posY, "%") { v ->
            prefs.posY = v
            push()
        }
        slider("Transparansi latar (0 = tanpa latar)", 0, 100, prefs.bgAlpha, "%") { v ->
            prefs.bgAlpha = v
            push()
        }
        sw("Tampilkan Ping", prefs.showPing) { c ->
            prefs.showPing = c
            push()
        }
        sw("Satu baris (ringkas)", prefs.compact) { c ->
            prefs.compact = c
            push()
        }
        pingBtn = btn("") {
            ask("Server ping (host:port)", prefs.pingHost) { n ->
                prefs.pingHost = n
                updatePingBtn()
                push()
            }
        }
        box.addView(pingBtn)
        updatePingBtn()

        box.addView(
            tv(
                "\nFPS dibaca dari SurfaceFlinger lewat Shizuku, jadi Shizuku harus aktif. " +
                    "Ping = waktu sambung TCP ke server di atas. " +
                    "Overlay tembus sentuhan, jadi tombol di belakangnya tetap bisa ditekan.",
                12f
            )
        )
    }

    private fun updatePingBtn() {
        pingBtn.text = "Server ping: " + prefs.pingHost + "\n(ketuk untuk ganti, format host:port)"
    }

    private fun push() {
        if (OverlayService.running) {
            startService(Intent(this, OverlayService::class.java).setAction(OverlayService.ACTION_RELOAD))
        }
    }

    private fun start() {
        if (!Settings.canDrawOverlays(this)) {
            toast("Beri izin overlay dulu")
            return
        }
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 2)
        if (!ShellRunner.ready()) toast("Shizuku belum siap, FPS belum bisa dibaca")
        startForegroundService(Intent(this, OverlayService::class.java))
    }

    private fun refresh() {
        val o = if (Settings.canDrawOverlays(this)) "✅" else "❌"
        val s = when {
            ShellRunner.ready() -> "✅"
            ShellRunner.binderAlive() -> "⚠️ belum diizinkan"
            else -> "❌ belum berjalan"
        }
        val run = OverlayService.running
        val st = if (run) "aktif" else "mati"
        val f = if (run && OverlayService.lastFps >= 0) OverlayService.lastFps.toString() else "--"
        val p = if (run && OverlayService.lastPing >= 0) OverlayService.lastPing.toString() else "--"
        var t = "Overlay: $o\nShizuku: $s\nStatus: $st\nFPS: $f    Ping: $p ms"
        if (run) {
            t += "\nApp: " + FpsEngine.pkg + "\nInfo: " + FpsEngine.info
        }
        val err = ShellRunner.lastError
        if (err.isNotEmpty()) t += "\nError: $err"
        status.text = t
    }

    private fun ask(title: String, initial: String, ok: (String) -> Unit) {
        val et = EditText(this)
        et.setText(initial)
        et.setSingleLine()
        AlertDialog.Builder(this).setTitle(title).setView(et)
            .setPositiveButton("OK") { _, _ ->
                val t = et.text.toString().trim()
                if (t.isNotEmpty()) ok(t)
            }
            .setNegativeButton("Batal", null)
            .show()
    }

    private fun slider(name: String, minV: Int, maxV: Int, value: Int, unit: String, onChange: (Int) -> Unit) {
        val label = tv("$name: $value$unit", 14f)
        val sb = SeekBar(this)
        sb.max = maxV - minV
        sb.progress = value - minV
        sb.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(s: SeekBar?, p: Int, fromUser: Boolean) {
                label.text = "$name: ${p + minV}$unit"
                if (fromUser) onChange(p + minV)
            }

            override fun onStartTrackingTouch(s: SeekBar?) {}

            override fun onStopTrackingTouch(s: SeekBar?) {}
        })
        box.addView(label)
        box.addView(sb)
    }

    private fun sw(label: String, on: Boolean, f: (Boolean) -> Unit) {
        val s = Switch(this)
        s.text = label
        s.isChecked = on
        s.setOnCheckedChangeListener { _, c -> f(c) }
        box.addView(s)
    }

    private fun tv(t: String, size: Float): TextView {
        val v = TextView(this)
        v.text = t
        v.textSize = size
        return v
    }

    private fun btn(t: String, f: () -> Unit): Button {
        val b = Button(this)
        b.text = t
        b.setOnClickListener { f() }
        return b
    }

    private fun toast(m: String) = Toast.makeText(this, m, Toast.LENGTH_SHORT).show()
}
