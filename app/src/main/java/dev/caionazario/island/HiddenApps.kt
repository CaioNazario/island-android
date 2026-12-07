package dev.caionazario.island

import android.content.Context

/** Apps cujas atividades ao vivo não vão para a ilha (segurar a ilha esconde o app). */
class HiddenApps(context: Context) {

    private val prefs = context.getSharedPreferences("hidden_apps", Context.MODE_PRIVATE)

    val all: Set<String> get() = prefs.getStringSet(KEY, emptySet()).orEmpty()

    operator fun contains(packageName: String) = packageName in all

    fun add(packageName: String) = prefs.edit().putStringSet(KEY, all + packageName).apply()

    fun clear() = prefs.edit().remove(KEY).apply()

    private companion object {
        const val KEY = "packages"
    }
}
