package com.arenaoverlay

import android.content.Context
import org.json.JSONArray

/** What is known about a card besides its tier score (from the bundled cardtext.json). */
data class CardInfo(
    val name: String,
    val text: String = "",
    val cost: Int = 0,
    val type: String = "",            // MINION, SPELL, WEAPON, LOCATION, HERO
    val races: Set<String> = emptySet(), // ELEMENTAL, MECHANICAL, BEAST, ... or ALL
    val school: String = "",          // FIRE, FROST, HOLY, ...
    val mechanics: Set<String> = emptySet()
)

/** Card data that the CI build bundled into the APK (assets/cardtext.json). */
object CardData {
    private const val FILE = "cardtext.json"

    /** name -> every printing of that card, limited to [names]. Empty when the asset is missing. */
    fun load(ctx: Context, names: Set<String>): Map<String, List<CardInfo>> {
        return try {
            val raw = ctx.assets.open(FILE).bufferedReader().use { it.readText() }
            val arr = JSONArray(raw)
            val out = HashMap<String, MutableList<CardInfo>>()
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                val n = o.optString("n")
                if (n !in names) continue
                out.getOrPut(n) { ArrayList() }.add(
                    CardInfo(
                        n, o.optString("t"), o.optInt("c"), o.optString("y"),
                        strings(o.optJSONArray("r")), o.optString("s"), strings(o.optJSONArray("m"))
                    )
                )
            }
            out
        } catch (e: Exception) {
            emptyMap()
        }
    }

    private fun strings(a: JSONArray?): Set<String> {
        if (a == null) return emptySet()
        val out = HashSet<String>()
        for (i in 0 until a.length()) out.add(a.optString(i))
        return out
    }
}
