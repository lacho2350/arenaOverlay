package com.arenaoverlay

/**
 * Simple synergy count between a card and the drafted deck. This is the app's own rule of
 * thumb, shown next to (never mixed into) the HearthArena value:
 * a card "has" tags (its minion types, spell school, a few keywords) and "wants" tags
 * (types, schools and keywords its rules text talks about). Two cards synergise when one
 * wants a tag the other has.
 */
object Synergy {

    data class Result(val count: Int, val tags: List<String>)

    /** One deck card that works with the offered card, and why. */
    data class Detail(val name: String, val copies: Int, val tags: List<String>)

    private val TRIBE_WORDS = linkedMapOf(
        "ELEMENTAL" to "elementals?", "MECHANICAL" to "mechs?", "BEAST" to "beasts?",
        "DRAGON" to "dragons?", "MURLOC" to "murlocs?", "PIRATE" to "pirates?",
        "DEMON" to "demons?", "UNDEAD" to "undead", "TOTEM" to "totems?", "NAGA" to "nagas?",
        "QUILBOAR" to "quilboars?", "DRAENEI" to "draenei"
    )
    private val SCHOOLS = listOf("FIRE", "FROST", "HOLY", "SHADOW", "NATURE", "ARCANE", "FEL")
    private val KEYWORDS = linkedMapOf(
        "SECRET" to "secrets?",
        "AURA" to "auras?",
        "DEATHRATTLE" to "deathrattle (minion|card)s?|deathrattles",
        "BATTLECRY" to "battlecry (minion|card)s?|battlecries",
        "TAUNT" to "taunt minions?",
        "DIVINE_SHIELD" to "divine shield minions?",
        "RUSH" to "rush minions?"
    )
    private val PATTERNS: Map<String, Regex> = LinkedHashMap<String, Regex>().apply {
        for ((tag, w) in TRIBE_WORDS) put(tag, Regex("\\b($w)\\b"))
        for (s in SCHOOLS) put(s, Regex("\\b${s.lowercase()} spells?\\b"))
        for ((tag, w) in KEYWORDS) put(tag, Regex("\\b($w)\\b"))
    }
    private val MARKUP = Regex("<[^>]*>|\\[x]")
    private val SPACES = Regex("\\s+")

    /** Tags the card itself carries. */
    fun has(c: CardInfo): Set<String> {
        val out = HashSet<String>()
        if ("ALL" in c.races) out.addAll(TRIBE_WORDS.keys) else out.addAll(c.races.filter { it in TRIBE_WORDS })
        if (c.school in SCHOOLS) out.add(c.school)
        for (m in c.mechanics) if (m != "AURA" && m in KEYWORDS) out.add(m)
        if (c.name.split(' ').any { it.equals("Aura", ignoreCase = true) }) out.add("AURA")
        return out
    }

    /** Tags the card's rules text asks for. */
    fun wants(c: CardInfo): Set<String> {
        val t = c.text.replace(MARKUP, " ").replace(SPACES, " ").lowercase()
        if (t.isBlank()) return emptySet()
        return PATTERNS.filterValues { it.containsMatchIn(t) }.keys
    }

    /** How many cards of [deck] (name, copies) synergise with [card], and through which tags. */
    fun score(card: CardInfo, deck: List<Pair<CardInfo, Int>>): Result {
        val cardHas = has(card)
        val cardWants = wants(card)
        if (cardHas.isEmpty() && cardWants.isEmpty()) return Result(0, emptyList())
        var count = 0
        val tally = HashMap<String, Int>()
        for ((d, copies) in deck) {
            val shared = cardWants.intersect(has(d)) + wants(d).intersect(cardHas)
            if (shared.isEmpty()) continue
            count += copies
            for (tag in shared) tally[tag] = (tally[tag] ?: 0) + copies
        }
        val tags = tally.entries.sortedWith(compareBy({ -it.value }, { it.key })).map { label(it.key) }
        return Result(count, tags)
    }

    /** The deck cards behind [score]: which ones synergise with [card], strongest link first. */
    fun details(card: CardInfo, deck: List<Pair<CardInfo, Int>>): List<Detail> {
        val cardHas = has(card)
        val cardWants = wants(card)
        val out = ArrayList<Detail>()
        for ((d, copies) in deck) {
            val shared = cardWants.intersect(has(d)) + wants(d).intersect(cardHas)
            if (shared.isEmpty()) continue
            out.add(Detail(d.name, copies, shared.sorted().map { label(it) }))
        }
        return out.sortedWith(compareBy({ -it.copies }, { it.name }))
    }

    fun label(tag: String): String = when (tag) {
        "MECHANICAL" -> "Mech"
        "DIVINE_SHIELD" -> "Divine Shield"
        else -> tag.lowercase().replaceFirstChar { it.uppercase() }
    }
}
