package com.example.fpscounter

import android.os.SystemClock

object FpsEngine {
    @Volatile var info = "-"
    @Volatile var pkg = ""

    private var layer = ""
    private var resolvedAt = 0L
    private val last = HashMap<String, Long>()
    private val same = HashMap<String, Int>()

    private class Res(val newest: Long, val fps: Double)

    private val pkgRegex = Regex("([A-Za-z][A-Za-z0-9_]*(?:\\.[A-Za-z0-9_]+)+)/")

    fun reset() {
        layer = ""
        resolvedAt = 0L
        last.clear()
        same.clear()
        info = "-"
        pkg = ""
    }

    private fun foregroundPkg(): String {
        val a = ShellRunner.run("dumpsys window | grep -E 'mCurrentFocus|mFocusedApp'")
        if (a != null) {
            val m = pkgRegex.find(a)
            if (m != null) return m.groupValues[1]
        }
        val b = ShellRunner.run("dumpsys activity activities | grep -E 'topResumedActivity|mResumedActivity'")
        if (b != null) {
            val m = pkgRegex.find(b)
            if (m != null) return m.groupValues[1]
        }
        return ""
    }

    private fun layersFor(p: String): List<String> {
        val out = ShellRunner.run("dumpsys SurfaceFlinger --list") ?: return emptyList()
        return out.lines().map { it.trim() }.filter {
            it.isNotEmpty() && it.contains(p) &&
                !it.startsWith("Background for") && !it.startsWith("Bounds for") &&
                !it.startsWith("WindowToken") && !it.contains("ActivityRecord{")
        }.distinct()
    }

    private fun sampleLayer(l: String): Res? {
        val out = ShellRunner.run("dumpsys SurfaceFlinger --latency '" + l + "'") ?: return null
        val lines = out.lines()
        if (lines.size < 3) return null
        val ts = ArrayList<Long>()
        for (i in 1 until lines.size) {
            val parts = lines[i].trim().split(Regex("\\s+"))
            if (parts.size >= 3) {
                val t = parts[1].toLongOrNull()
                if (t != null && t > 0L && t < Long.MAX_VALUE / 2) ts.add(t)
            }
        }
        if (ts.size < 2) return Res(if (ts.isEmpty()) 0L else ts[0], 0.0)
        ts.sort()
        val newest = ts[ts.size - 1]
        val start = newest - 1_000_000_000L
        var n = 0
        var first = newest
        for (t in ts) {
            if (t > start) {
                n++
                if (t < first) first = t
            }
        }
        val span = newest - first
        val fps = if (n >= 3 && span > 0L) (n - 1) * 1e9 / span else n.toDouble()
        return Res(newest, fps)
    }

    private fun fpsOf(l: String, r: Res): Double {
        val prev = last[l]
        if (prev != null && prev == r.newest) {
            same[l] = (same[l] ?: 0) + 1
        } else {
            same[l] = 0
        }
        last[l] = r.newest
        val nowNs = System.nanoTime()
        val old = nowNs > r.newest && nowNs - r.newest > 3_000_000_000L
        if ((same[l] ?: 0) >= 2 || old) return 0.0
        return r.fps
    }

    private fun resolve(): Int {
        resolvedAt = SystemClock.uptimeMillis()
        val p = foregroundPkg()
        pkg = p
        layer = ""
        if (p.isEmpty()) {
            info = "app yang sedang dibuka tidak terdeteksi"
            return -1
        }
        val cands = layersFor(p)
        if (cands.isEmpty()) {
            info = "layer tampilan untuk $p tidak ditemukan"
            return -1
        }
        var best = -1.0
        var bestLayer = ""
        for (l in cands.take(8)) {
            val r = sampleLayer(l) ?: continue
            val f = fpsOf(l, r)
            if (f > best) {
                best = f
                bestLayer = l
            }
        }
        if (bestLayer.isEmpty()) {
            info = "data frame tidak terbaca"
            return -1
        }
        layer = bestLayer
        info = "membaca layer: $bestLayer"
        return (best + 0.5).toInt()
    }

    /** Mengembalikan FPS, atau -1 kalau belum bisa dibaca. Panggil dari thread latar. */
    fun sample(): Int {
        val now = SystemClock.uptimeMillis()
        if (layer.isEmpty() || now - resolvedAt > 4000L) return resolve()
        val r = sampleLayer(layer)
        if (r == null) {
            layer = ""
            return -1
        }
        return (fpsOf(layer, r) + 0.5).toInt()
    }
}
