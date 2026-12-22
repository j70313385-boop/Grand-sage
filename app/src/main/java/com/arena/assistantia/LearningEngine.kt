package com.arena.assistantia

import android.content.Context
import org.json.JSONObject

object LearningEngine {
    private const val PREFERENCES = "grand_sage_learning"
    private lateinit var preferences: android.content.SharedPreferences

    fun init(context: Context) {
        preferences = context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)
    }

    @Synchronized
    fun observe(category: String, value: String) {
        check(::preferences.isInitialized) { "LearningEngine n'a pas été initialisé." }
        val key = categoryKey(category)
        val counts = readCounts(key)
        counts.put(value, counts.optInt(value, 0) + 1)
        check(preferences.edit().putString(key, counts.toString()).commit()) {
            "Impossible d'enregistrer l'observation."
        }
    }

    @Synchronized
    fun topOf(category: String, limit: Int): List<String> {
        check(::preferences.isInitialized) { "LearningEngine n'a pas été initialisé." }
        require(limit >= 0) { "La limite doit être positive ou nulle." }
        val counts = readCounts(categoryKey(category))
        val values = mutableListOf<Pair<String, Int>>()
        val keys = counts.keys()
        while (keys.hasNext()) {
            val key = keys.next()
            values.add(key to counts.optInt(key, 0))
        }
        return values.sortedWith(compareByDescending<Pair<String, Int>> { it.second }.thenBy { it.first })
            .take(limit)
            .map { it.first }
    }

    private fun readCounts(key: String): JSONObject {
        val raw = preferences.getString(key, null) ?: return JSONObject()
        return JSONObject(raw)
    }

    private fun categoryKey(category: String): String =
        "category_${category.trim().lowercase().replace(Regex("[^a-z0-9_-]"), "_")}"
}
