package com.iyftv.app.data.history

import android.content.Context

/**
 * Which player each title opens in. A title opens in the website's player only after J
 * picked 用web player播放 for it when the app's player failed.
 */
class PlayerChoice(context: Context) {

    enum class Player { App, Web }

    private val prefs = context.getSharedPreferences("player_choice", Context.MODE_PRIVATE).also {
        // Version 2: the app's player asks for videos the way the website does; give it another try.
        // Version 3: the web player used to be picked automatically; only J's own picks count now.
        if (it.getInt(VERSION, 0) < 3) it.edit().clear().putInt(VERSION, 3).apply()
    }

    fun get(videoKey: String): Player? =
        prefs.getString(videoKey, null)?.let { runCatching { Player.valueOf(it) }.getOrNull() }

    fun set(videoKey: String, player: Player) {
        if (get(videoKey) != player) prefs.edit().putString(videoKey, player.name).apply()
    }

    /** Forgets the player for a title, so the app's player is tried first again. */
    fun clear(videoKey: String) {
        prefs.edit().remove(videoKey).apply()
    }

    private companion object {
        const val VERSION = "__version"
    }
}
