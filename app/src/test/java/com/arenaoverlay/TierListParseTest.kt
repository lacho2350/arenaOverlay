package com.arenaoverlay

import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

/** Runs the parser on the page the CI build downloaded (skipped when it is not there). */
class TierListParseTest {
    @Test
    fun parsesDownloadedPage() {
        val f = File("src/main/assets/tierlist.html")
        assumeTrue("no downloaded tier list", f.exists())
        val parsed = TierList.parse(f.readText())
        for ((slug, cards) in parsed) {
            println("PARSED $slug: ${cards.size} cards, e.g. ${cards.values.take(3)}")
        }
        val total = parsed.values.sumOf { it.size }
        println("PARSED total: $total")
        assertTrue("only $total cards parsed", total >= 300)
        for (slug in TierList.CLASSES.keys) {
            assertTrue("no cards for $slug", (parsed[slug]?.size ?: 0) > 0)
        }
    }
}
