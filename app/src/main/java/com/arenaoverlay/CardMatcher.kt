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

        // The name with a piece cut off, or with extra characters read around it.
        if (n.length >= 6) {
            for ((key, name) in all) {
                if (key.length < 6) continue
                val short = minOf(key.length, n.length)
                val long = maxOf(key.length, n.length)
                if (short * 4 < long * 3) continue // at least 75% must be there
                if (!key.contains(n) && !n.contains(key)) continue
                val sim = 0.85 + 0.1 * short / long
                if (sim > bestSim) {
                    bestSim = sim
                    best = name
                }
            }
            if (best != null) return best to bestSim
        }

        for ((key, name) in all) {
            val max = maxOf(key.length, n.length)
            // share of characters that may differ: 25% for longer names, 20% for short ones
            val allowed = if (max >= 8) max / 4 else max / 5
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

/** One recognised card: where its text sits on screen (centre x) and how well it matched. */
data class Hit(val name: String, val cx: Int, val sim: Double)

/**
 * Turns the hits of one screenshot into card names, left to right, one per card position.
 * Hits closer than 12% of [width] to each other belong to the same card; the best match wins.
 * A position with three or more different cards is the in-game deck list, not a draft card,
 * and is dropped.
 */
fun groupByCard(hits: List<Hit>, width: Int): List<String> {
    if (hits.isEmpty()) return emptyList()
    val sorted = hits.sortedBy { it.cx }
    val gap = (width * 0.12f).toInt()
    val out = ArrayList<String>()
    var group = ArrayList<Hit>()
    fun close() {
        if (group.map { it.name }.distinct().size < 3) out.add(group.maxByOrNull { it.sim }!!.name)
        group = ArrayList()
    }
    var lastX = sorted[0].cx
    for (h in sorted) {
        if (h.cx - lastX > gap) close()
        group.add(h)
        lastX = h.cx
    }
    close()
    return out
}

/**
 * Joins lines of recognised text that sit above each other (same card) into one text per
 * column. Input and output pairs are (centre x, text); columns are split where the gap
 * between neighbouring lines is more than 12% of [width].
 */
fun poolByColumn(lines: List<Pair<Int, String>>, width: Int): List<Pair<Int, String>> {
    if (lines.isEmpty()) return emptyList()
    val sorted = lines.sortedBy { it.first }
    val gap = (width * 0.12f).toInt()
    val out = ArrayList<Pair<Int, String>>()
    var xs = ArrayList<Int>()
    var sb = StringBuilder()
    var lastX = sorted[0].first
    for ((x, text) in sorted) {
        if (x - lastX > gap) {
            out.add(xs.average().toInt() to sb.toString())
            xs = ArrayList()
            sb = StringBuilder()
        }
        xs.add(x)
        sb.append(text).append('\n')
        lastX = x
    }
    out.add(xs.average().toInt() to sb.toString())
    return out
}
