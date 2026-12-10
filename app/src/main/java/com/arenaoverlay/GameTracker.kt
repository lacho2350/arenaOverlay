package com.arenaoverlay

/**
 * The deck during one game: how many copies of each card are still in it.
 * [deck] is (card name, copies) as drafted.
 */
class GameTracker(deck: List<Pair<String, Int>>) {

    data class Row(val name: String, val total: Int, val left: Int, val extra: Boolean)

    private val total = LinkedHashMap<String, Int>()
    private val drawn = HashMap<String, Int>()
    private val extras = HashSet<String>()
    private val autoSeen = HashSet<String>()

    init {
        for ((n, c) in deck) total[n] = c
    }

    fun names(): Set<String> = total.keys

    fun rows(): List<Row> =
        total.map { Row(it.key, it.value, it.value - (drawn[it.key] ?: 0), it.key in extras) }

    fun size(): Int = total.values.sum()

    fun left(): Int = size() - drawn.values.sum()

    /** One copy left the deck (drawn). False when none is left. */
    fun draw(name: String): Boolean {
        val t = total[name] ?: return false
        val d = drawn[name] ?: 0
        if (d >= t) return false
        drawn[name] = d + 1
        return true
    }

    /** Put one copy back (correcting a mistake). */
    fun undo(name: String): Boolean {
        val d = drawn[name] ?: 0
        if (d <= 0) return false
        drawn[name] = d - 1
        return true
    }

    /**
     * The card was read on screen during the game. Marks the first copy as drawn, once:
     * the same card being read again cannot be told apart from a second copy, so further
     * copies are left to manual taps.
     */
    fun seen(name: String): Boolean {
        if (name !in total || !autoSeen.add(name)) return false
        if ((drawn[name] ?: 0) > 0) return false
        return draw(name)
    }

    /** A card that was put into the deck during the game. */
    fun addExtra(name: String) {
        val t = total[name]
        if (t == null) {
            total[name] = 1
            extras.add(name)
        } else {
            total[name] = t + 1
        }
    }
}

/**
 * When the deck has [over] cards too many (after a re-draft): the lowest-valued copies,
 * as card name -> number of copies to cut. Cards without a known value are never suggested.
 */
fun cutCandidates(
    entries: List<Pair<String, Int>>, score: (String) -> Int?, over: Int
): Map<String, Int> {
    if (over <= 0) return emptyMap()
    val copies = ArrayList<Pair<String, Int>>()
    for ((name, n) in entries) {
        val s = score(name) ?: continue
        repeat(n) { copies.add(name to s) }
    }
    val out = LinkedHashMap<String, Int>()
    for ((name, _) in copies.sortedBy { it.second }.take(over)) out[name] = (out[name] ?: 0) + 1
    return out
}
