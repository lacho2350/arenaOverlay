package com.arenaoverlay

import java.text.Normalizer
import kotlin.math.abs

/** Maps a line of recognised text to the closest known card name (tolerates OCR mistakes). */
class CardMatcher(names: Collection<String>) {

    private val exact = HashMap<String, String>()
    private val all = ArrayList<Pair<String, String>>() // normalised -> real name

    init {
        for (n in names) {
            val k = norm(n)
            if (k.isEmpty() || exact.containsKey(k)) continue
            exact[k] = n
            all.add(k to n)
        }
    }

    /** Returns (card name, similarity 0..1) or null when nothing is close enough. */
    fun match(text: String): Pair<String, Double>? {
        val n = norm(text)
        if (n.length < 3) return null
        exact[n]?.let { return it to 1.0 }
        if (n.length < 5) return null // short strings must match exactly

        var best: String? = null
        var bestSim = 0.0
        for ((key, name) in all) {
            val max = maxOf(key.length, n.length)
            val allowed = max / 5 // at most 20% of the characters may differ
            if (abs(key.length - n.length) > allowed) continue
            val d = levenshtein(n, key)
            if (d > allowed) continue
            val sim = 1.0 - d.toDouble() / max
            if (sim > bestSim) {
                bestSim = sim
                best = name
            }
        }
        return best?.let { it to bestSim }
    }

    companion object {
        /** Lowercase, accents removed, only a-z and 0-9 kept. */
        fun norm(s: String): String =
            Normalizer.normalize(s, Normalizer.Form.NFD).lowercase()
                .filter { it in 'a'..'z' || it in '0'..'9' }

        fun levenshtein(a: String, b: String): Int {
            if (a == b) return 0
            if (a.isEmpty()) return b.length
            if (b.isEmpty()) return a.length
            var prev = IntArray(b.length + 1) { it }
            var cur = IntArray(b.length + 1)
            for (i in 1..a.length) {
                cur[0] = i
                for (j in 1..b.length) {
                    val cost = if (a[i - 1] == b[j - 1]) 0 else 1
                    cur[j] = minOf(prev[j] + 1, cur[j - 1] + 1, prev[j - 1] + cost)
                }
                val t = prev
                prev = cur
                cur = t
            }
            return prev[b.length]
        }
    }
}
