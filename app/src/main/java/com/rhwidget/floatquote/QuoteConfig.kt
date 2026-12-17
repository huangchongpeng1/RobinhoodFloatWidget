package com.rhwidget.floatquote

import android.content.Context
import android.content.SharedPreferences

class QuoteConfig(context: Context) {
    private val prefs: SharedPreferences =
        context.getSharedPreferences("rh_float_cfg", Context.MODE_PRIVATE)

    var symbol: String
        get() = prefs.getString("symbol", "SOXL")?.uppercase()?.trim().orEmpty().ifEmpty { "SOXL" }
        set(value) = prefs.edit().putString("symbol", value.uppercase().trim().ifEmpty { "SOXL" }).apply()

    var watchlist: List<String>
        get() {
            val raw = prefs.getString("watchlist", "SOXL,NVDA,TSLA,TQQQ,AAPL") ?: "SOXL,NVDA,TSLA,TQQQ,AAPL"
            return raw.split(",").map { it.trim().uppercase() }.filter { it.isNotEmpty() }.distinct()
        }
        set(value) {
            prefs.edit().putString("watchlist", value.joinToString(",")).apply()
        }

    var intervalSec: Int
        get() = prefs.getInt("interval_sec", 10).coerceIn(3, 120)
        set(value) = prefs.edit().putInt("interval_sec", value.coerceIn(3, 120)).apply()

    var cnColors: Boolean
        get() = prefs.getBoolean("cn_colors", false)
        set(value) = prefs.edit().putBoolean("cn_colors", value).apply()

    var alpha: Float
        get() = prefs.getFloat("alpha", 0.94f).coerceIn(0.4f, 1.0f)
        set(value) = prefs.edit().putFloat("alpha", value.coerceIn(0.4f, 1.0f)).apply()

    var showBidAsk: Boolean
        get() = prefs.getBoolean("show_bid_ask", true)
        set(value) = prefs.edit().putBoolean("show_bid_ask", value).apply()

    var textScale: Float
        get() = prefs.getFloat("text_scale", 1.0f).coerceIn(0.75f, 1.4f)
        set(value) = prefs.edit().putFloat("text_scale", value.coerceIn(0.75f, 1.4f)).apply()

    var collapsedToBall: Boolean
        get() = prefs.getBoolean("collapsed_ball", false)
        set(value) = prefs.edit().putBoolean("collapsed_ball", value).apply()

    var posX: Int
        get() = prefs.getInt("pos_x", 40)
        set(value) = prefs.edit().putInt("pos_x", value).apply()

    var posY: Int
        get() = prefs.getInt("pos_y", 220)
        set(value) = prefs.edit().putInt("pos_y", value).apply()

    fun addToWatchlist(sym: String) {
        val clean = sym.uppercase().trim()
        if (clean.isEmpty()) return
        val list = watchlist.toMutableList()
        list.remove(clean)
        list.add(0, clean)
        watchlist = list.take(10)
    }
}
