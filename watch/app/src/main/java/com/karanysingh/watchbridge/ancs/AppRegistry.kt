package com.karanysingh.watchbridge.ancs

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** iPhone apps seen so far: their display names and whether they're muted on the watch. */
class AppRegistry private constructor(private val prefs: SharedPreferences) {

    data class App(val id: String, val name: String, val muted: Boolean)

    private val _apps = MutableStateFlow(load())
    val apps: StateFlow<List<App>> = _apps

    fun displayName(appId: String): String? = prefs.getString(NAME_PREFIX + appId, null)

    fun isMuted(appId: String): Boolean = appId in muted()

    fun remember(appId: String, name: String) {
        prefs.edit().putString(NAME_PREFIX + appId, name).apply()
        _apps.value = load()
    }

    fun setMuted(appId: String, mute: Boolean) {
        val set = muted().toMutableSet()
        if (mute) set += appId else set -= appId
        prefs.edit().putStringSet(KEY_MUTED, set).apply()
        _apps.value = load()
    }

    private fun muted(): Set<String> = prefs.getStringSet(KEY_MUTED, emptySet()).orEmpty()

    private fun load(): List<App> {
        val muted = muted()
        return prefs.all.keys
            .filter { it.startsWith(NAME_PREFIX) }
            .map { key ->
                val id = key.removePrefix(NAME_PREFIX)
                App(id, prefs.getString(key, id) ?: id, id in muted)
            }
            .sortedBy { it.name.lowercase() }
    }

    companion object {
        private const val PREFS = "ios_apps"
        private const val NAME_PREFIX = "name:"
        private const val KEY_MUTED = "muted"

        @Volatile private var instance: AppRegistry? = null

        fun get(context: Context): AppRegistry = instance ?: synchronized(this) {
            instance ?: AppRegistry(
                context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE),
            ).also { instance = it }
        }
    }
}
