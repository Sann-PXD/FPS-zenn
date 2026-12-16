package com.example.fpscounter

import android.content.Context

class Prefs(ctx: Context) {
    private val sp = ctx.getSharedPreferences("fpscounter", Context.MODE_PRIVATE)

    var size: Int
        get() = sp.getInt("size", 22)
        set(v) { sp.edit().putInt("size", v).apply() }

    var posX: Int
        get() = sp.getInt("posx", 0)
        set(v) { sp.edit().putInt("posx", v).apply() }

    var posY: Int
        get() = sp.getInt("posy", 0)
        set(v) { sp.edit().putInt("posy", v).apply() }

    var bgAlpha: Int
        get() = sp.getInt("bg", 55)
        set(v) { sp.edit().putInt("bg", v).apply() }

    var showPing: Boolean
        get() = sp.getBoolean("ping", true)
        set(v) { sp.edit().putBoolean("ping", v).apply() }

    var compact: Boolean
        get() = sp.getBoolean("compact", false)
        set(v) { sp.edit().putBoolean("compact", v).apply() }

    var pingHost: String
        get() = sp.getString("ph", "1.1.1.1:443") ?: "1.1.1.1:443"
        set(v) { sp.edit().putString("ph", v).apply() }
}
