package com.arenaoverlay

import android.content.Context
import org.json.JSONArray

/**
 * Recognises a card from its rules text (the description box). That text is printed in a
 * plain straight font, so it is read far more reliably than the curved card name.
 *
 * [texts] maps card name -> every known rules text for that name.
 */
class TextMatcher(texts: Map<String, List<String>>) {

    private class Entry(val name: String, val words: Set<String>)

    private val entries = ArrayList<Entry>()
    private val index = HashMap<String, MutableList<Int>>() // word -> entries containing it

    init {
        for ((name, variants) in texts) {
            for (t in variants) {
                val w = words(t)
                if (w.size < MIN_WORDS) continue // too little text to tell cards apart
                val i = entries.size
                entries.add(Entry(name, w))
                for (x in w) index.getOrPut(x) { ArrayList() }.add(i)
            }
        }
    }

    val size: Int get() = entries.size

    /** Returns (card name, similarity 0..1) for a block of recognised text, or null. */
    fun match(text: String): Pair<String, Double>? {
        val tokens = words(text)
        if (tokens.size < MIN_WORDS) return null
        val shared = HashMap<Int, Int>()
        for (t in tokens) index[t]?.forEach { shared[it] = (shared[it] ?: 0) + 1 }

        var bestName: String? = null
        var bestScore = 0.0
        val scoreByName = HashMap<String, Double>()
        for ((i, c) in shared) {
            if (c < MIN_WORDS) continue
            val e = entries[i]
            // Jaccard similarity: shared words / all words of both texts
            val score = c.toDouble() / (e.words.size + tokens.size - c)
            if (score > (scoreByName[e.name] ?: 0.0)) scoreByName[e.name] = score
            if (score > bestScore) {
                bestScore = score
                bestName = e.name
            }
        }
        val name = bestName ?: return null
        if (bestScore < MIN_SCORE) return null
        val runnerUp = scoreByName.filterKeys { it != name }.values.maxOrNull() ?: 0.0
        if (bestScore - runnerUp < MARGIN) return null // two different cards fit equally well
        return name to bestScore
    }

    companion object {
        private const val MIN_WORDS = 3
        private const val MIN_SCORE = 0.5
        private const val MARGIN = 0.1
        private val TAG = Regex("<[^>]*>")
        private val WORD = Regex("[a-z]{4,}")

        /** Distinct lowercase words of 4+ letters, markup removed. */
        fun words(s: String): Set<String> =
            WORD.findAll(s.replace(TAG, " ").lowercase()).map { it.value }.toSet()
    }
}

/** Card rules texts that the CI build bundled into the APK (assets/cardtext.json). */
object CardTexts {
    private const val FILE = "cardtext.json"

    /** name -> texts, limited to [names]. Empty when the asset is missing. */
    fun load(ctx: Context, names: Set<String>): Map<String, List<String>> {
        return try {
            val raw = ctx.assets.open(FILE).bufferedReader().use { it.readText() }
            val arr = JSONArray(raw)
            val out = HashMap<String, MutableList<String>>()
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                val n = o.optString("n")
                if (n !in names) continue
                out.getOrPut(n) { ArrayList() }.add(o.optString("t"))
            }
            out
        } catch (e: Exception) {
            emptyMap()
        }
    }
}
