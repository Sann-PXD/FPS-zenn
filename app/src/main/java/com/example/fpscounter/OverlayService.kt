package com.example.fpscounter

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.text.style.RelativeSizeSpan
import android.util.DisplayMetrics
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.TextView
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

class OverlayService : Service() {
    companion object {
        const val ACTION_STOP = "com.example.fpscounter.STOP"
        const val ACTION_RELOAD = "com.example.fpscounter.RELOAD"

        @Volatile var running = false
        @Volatile var lastFps = -1
        @Volatile var lastPing = -1
    }

    private lateinit var wm: WindowManager
    private lateinit var prefs: Prefs
    private var hud: TextView? = null
    private var hudLp: WindowManager.LayoutParams? = null
    private var started = false
    private var tickCount = 0
    private val handler = Handler(Looper.getMainLooper())
    private val fpsWorker = Executors.newSingleThreadExecutor()
    private val pingWorker = Executors.newSingleThreadExecutor()
    private val fpsBusy = AtomicBoolean(false)
    private val pingBusy = AtomicBoolean(false)

    private val tick = object : Runnable {
        override fun run() {
            if (!running) return
            if (fpsBusy.compareAndSet(false, true)) {
                fpsWorker.execute {
                    try {
                        lastFps = FpsEngine.sample()
                        handler.post { refreshText() }
                    } catch (_: Throwable) {
                    } finally {
                        fpsBusy.set(false)
                    }
                }
            }
            tickCount++
            if (prefs.showPing && tickCount % 4 == 1 && pingBusy.compareAndSet(false, true)) {
                pingWorker.execute {
                    try {
                        lastPing = measurePing()
                        handler.post { refreshText() }
                    } catch (_: Throwable) {
                    } finally {
                        pingBusy.set(false)
                    }
                }
            }
            handler.postDelayed(this, 500)
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val act = intent?.action
        if (act == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (!started) {
            startAsForeground()
            wm = getSystemService(WINDOW_SERVICE) as WindowManager
            prefs = Prefs(this)
            lastFps = -1
            lastPing = -1
            FpsEngine.reset()
            createHud()
            started = true
            running = true
            handler.post(tick)
        } else if (act == ACTION_RELOAD) {
            applyStyle()
        }
        return START_STICKY
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        handler.post { placeHud() }
    }

    override fun onDestroy() {
        running = false
        handler.removeCallbacksAndMessages(null)
        val v = hud
        if (v != null) {
            try {
                wm.removeView(v)
            } catch (_: Exception) {
            }
        }
        hud = null
        fpsWorker.shutdown()
        pingWorker.shutdown()
        super.onDestroy()
    }

    private fun startAsForeground() {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel("fps", "FPS Counter", NotificationManager.IMPORTANCE_LOW))
        val stop = PendingIntent.getService(
            this, 0, Intent(this, OverlayService::class.java).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE
        )
        @Suppress("DEPRECATION")
        val n = Notification.Builder(this, "fps")
            .setSmallIcon(android.R.drawable.ic_menu_info_details)
            .setContentTitle("FPS Counter aktif")
            .addAction(0, "Berhenti", stop)
            .build()
        if (Build.VERSION.SDK_INT >= 34) startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        else startForeground(1, n)
    }

    private fun dpi(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    // ---------- HUD ----------
    private fun createHud() {
        val tv = TextView(this)
        tv.typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
        tv.setTextColor(Color.WHITE)
        tv.setShadowLayer(3f, 1f, 1f, Color.BLACK)
        val p = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        )
        p.gravity = Gravity.TOP or Gravity.START
        if (Build.VERSION.SDK_INT >= 28) {
            p.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }
        hud = tv
        hudLp = p
        applyStyle()
        wm.addView(tv, p)
        refreshText()
    }

    private fun applyStyle() {
        val tv = hud ?: return
        val size = prefs.size
        tv.textSize = size.toFloat()
        val padH = dpi(size / 2 + 2)
        val padV = dpi(size / 4 + 1)
        tv.setPadding(padH, padV, padH, padV)
        val a = prefs.bgAlpha * 255 / 100
        if (a > 0) {
            val d = GradientDrawable()
            d.setColor(Color.argb(a, 0, 0, 0))
            d.cornerRadius = dpi(size / 3 + 2).toFloat()
            tv.background = d
        } else {
            tv.background = null
        }
        refreshText()
    }

    private fun fpsColor(f: Int): Int = when {
        f < 0 -> 0xFFB0BEC5.toInt()
        f >= 55 -> 0xFF69F0AE.toInt()
        f >= 30 -> 0xFFFFD740.toInt()
        else -> 0xFFFF5252.toInt()
    }

    private fun pingColor(p: Int): Int = when {
        p < 0 -> 0xFFB0BEC5.toInt()
        p < 60 -> 0xFF69F0AE.toInt()
        p < 120 -> 0xFFFFD740.toInt()
        else -> 0xFFFF5252.toInt()
    }

    private fun SpannableStringBuilder.put(t: String, color: Int, rel: Float) {
        val s = length
        append(t)
        setSpan(ForegroundColorSpan(color), s, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        setSpan(RelativeSizeSpan(rel), s, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
    }

    private fun refreshText() {
        val tv = hud ?: return
        val fps = lastFps
        val ping = lastPing
        val gray = 0xFFB0BEC5.toInt()
        val sb = SpannableStringBuilder()
        sb.put("FPS ", gray, 0.55f)
        sb.put(if (fps >= 0) fps.toString().padStart(3, ' ') else " --", fpsColor(fps), 1.0f)
        if (prefs.showPing) {
            if (prefs.compact) {
                sb.put("   ", gray, 0.55f)
            } else {
                sb.append("\n")
            }
            sb.put("PING ", gray, 0.55f)
            sb.put(if (ping >= 0) ping.toString().padStart(3, ' ') else " --", pingColor(ping), 0.8f)
            sb.put(" ms", gray, 0.55f)
        }
        tv.text = sb
        placeHud()
    }

    @Suppress("DEPRECATION")
    private fun screenSize(): IntArray {
        if (Build.VERSION.SDK_INT >= 30) {
            val b = wm.maximumWindowMetrics.bounds
            return intArrayOf(b.width(), b.height())
        }
        val dm = DisplayMetrics()
        wm.defaultDisplay.getRealMetrics(dm)
        return intArrayOf(dm.widthPixels, dm.heightPixels)
    }

    private fun placeHud() {
        val v = hud ?: return
        val p = hudLp ?: return
        v.measure(
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
        )
        val sz = screenSize()
        var nx = ((sz[0] - v.measuredWidth) * prefs.posX / 100f).toInt()
        var ny = ((sz[1] - v.measuredHeight) * prefs.posY / 100f).toInt()
        if (nx < 0) nx = 0
        if (ny < 0) ny = 0
        if (nx != p.x || ny != p.y) {
            p.x = nx
            p.y = ny
            try {
                wm.updateViewLayout(v, p)
            } catch (_: Exception) {
            }
        }
    }

    // ---------- Ping ----------
    private fun measurePing(): Int {
        val hp = prefs.pingHost.trim()
        val host = hp.substringBeforeLast(':', hp)
        val port = hp.substringAfterLast(':', "").toIntOrNull() ?: 443
        val s = Socket()
        return try {
            val t0 = System.nanoTime()
            s.connect(InetSocketAddress(host, port), 1500)
            ((System.nanoTime() - t0) / 1_000_000L).toInt()
        } catch (_: Throwable) {
            -1
        } finally {
            try {
                s.close()
            } catch (_: Throwable) {
            }
        }
    }
}
