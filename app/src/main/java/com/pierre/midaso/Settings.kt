package com.pierre.midaso

import android.content.Context

/** App-wide options, shared by every placed widget. */
object Settings {
    private const val SHOW_ETH = "show_eth"

    private fun prefs(context: Context) = context.getSharedPreferences("settings", Context.MODE_PRIVATE)

    fun showEth(context: Context) = prefs(context).getBoolean(SHOW_ETH, false)

    fun setShowEth(context: Context, show: Boolean) = prefs(context).edit().putBoolean(SHOW_ETH, show).apply()
}
