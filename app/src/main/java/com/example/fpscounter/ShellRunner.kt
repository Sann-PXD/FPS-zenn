package com.example.fpscounter

import android.content.pm.PackageManager
import rikka.shizuku.Shizuku

object ShellRunner {
    @Volatile var lastError = ""

    fun binderAlive(): Boolean = try { Shizuku.pingBinder() } catch (_: Throwable) { false }

    fun ready(): Boolean = binderAlive() &&
        try { Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED } catch (_: Throwable) { false }

    fun run(cmd: String): String? {
        if (!ready()) {
            lastError = "Shizuku belum aktif / belum diizinkan"
            return null
        }
        return try {
            val m = Shizuku::class.java.getDeclaredMethod(
                "newProcess",
                Array<String>::class.java, Array<String>::class.java, String::class.java
            )
            m.isAccessible = true
            val p = m.invoke(null, arrayOf("sh", "-c", "$cmd 2>&1"), null, null) as Process
            val out = p.inputStream.bufferedReader().readText()
            p.waitFor()
            lastError = ""
            out
        } catch (t: Throwable) {
            val c = t.cause ?: t
            lastError = c.javaClass.simpleName + ": " + (c.message ?: "")
            null
        }
    }
}
