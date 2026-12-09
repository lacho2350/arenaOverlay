package com.arenaoverlay

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONArray

/** The drafted deck: card name -> number of copies. Saved so it survives restarts. */
object DeckStore {
    const val SIZE = 30
    const val PREFS = "arena"
    private const val KEY = "deck"

    private val cards = LinkedHashMap<String, Int>()
    private var prefs: SharedPreferences? = null

    /** Called (on the main thread) after every change. */
    var onChange: (() -> Unit)? = null

    fun load(ctx: Context) {
        val p = ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        prefs = p
        cards.clear()
        try {
            val arr = JSONArray(p.getString(KEY, "[]"))
            for (i in 0 until arr.length()) {
                val e = arr.getJSONArray(i)
                cards[e.getString(0)] = e.getInt(1)
            }
        } catch (e: Exception) {
            cards.clear()
        }
    }

    fun entries(): List<Pair<String, Int>> = cards.map { it.key to it.value }

    fun total(): Int = cards.values.sum()

    fun add(name: String) {
        cards[name] = (cards[name] ?: 0) + 1
        changed()
    }

    fun remove(name: String) {
        val n = cards[name] ?: return
        if (n <= 1) cards.remove(name) else cards[name] = n - 1
        changed()
    }

    fun clear() {
        cards.clear()
        changed()
    }

    private fun changed() {
        val arr = JSONArray()
        for ((name, n) in cards) arr.put(JSONArray().put(name).put(n))
        prefs?.edit()?.putString(KEY, arr.toString())?.apply()
        onChange?.invoke()
    }
}
