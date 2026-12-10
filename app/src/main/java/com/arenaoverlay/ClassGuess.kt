package com.arenaoverlay

/**
 * Works out which class is being drafted from the cards that are offered.
 * [sections] maps class id -> card names in that class's tier list section. A card listed
 * for at most three classes is a class card and counts as a vote for those classes;
 * cards listed for more classes are neutral and say nothing.
 */
class ClassGuess(private val sections: Map<String, Set<String>>) {
    private val votes = HashMap<String, Int>()

    fun see(names: List<String>) {
        for (n in names) {
            val owners = sections.filterValues { n in it }.keys
            if (owners.isEmpty() || owners.size > 3) continue
            for (c in owners) votes[c] = (votes[c] ?: 0) + 1
        }
    }

    /** The class with the most votes, or null while there is no clear leader. */
    fun best(): String? {
        val top = votes.maxByOrNull { it.value } ?: return null
        if (votes.count { it.value == top.value } > 1) return null
        return top.key
    }

    fun reset() = votes.clear()
}
