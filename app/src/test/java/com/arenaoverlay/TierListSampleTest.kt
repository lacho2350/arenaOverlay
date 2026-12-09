package com.arenaoverlay

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Parser tests on small hand-written pages (no network needed). */
class TierListSampleTest {

    private val dlPage = """
        <html><body><nav><a href="#druid">Druid</a></nav>
        <section id="druid"><h2>Druid</h2><ol><li class="tier"><header>Great</header><ol>
          <li><dl><dt class="common">Frost Strike <span class="new">New</span></dt><dd class="score">111</dd></dl></li>
          <li><dl><dt>Unit 17</dt><dd class="score">99 ↓</dd></dl></li></ol></li></ol></section>
        <section id="any"><ol>
          <li><dl><dt>Lorewalker Cho</dt><dd>7</dd></dl></li>
          <li><dl><dt>Frost Strike</dt><dd>50</dd></dl></li></ol></section>
        <section id="change-log"><dl><dt>Not a card</dt><dd>3</dd></dl></section>
        </body></html>"""

    private val listPage = """
        <html><body><h2 id="mage">Mage</h2><ul><li>Great<ol>
          <li><span>Frost Strike</span> <em>New</em> <b>111</b></li>
          <li><span>Snoozin' Zookeeper</span><b>110</b> ↓</li></ol></li></ul>
        <h2 id="any">Neutral</h2><ol><li><span>Lorewalker Cho</span><b>7</b></li></ol>
        </body></html>"""

    @Test
    fun readsNameAndScorePerClass() {
        val p = TierList.parse(dlPage)
        assertEquals(111, p["druid"]!!["Frost Strike"]!!.score)
        assertEquals(50, p["any"]!!["Frost Strike"]!!.score)
        assertEquals(7, p["any"]!!["Lorewalker Cho"]!!.score)
    }

    @Test
    fun stripsNewBadgeAndKeepsNumbersInNames() {
        val druid = TierList.parse(dlPage)["druid"]!!
        assertTrue(druid.containsKey("Frost Strike"))
        assertEquals(99, druid["Unit 17"]!!.score)
    }

    @Test
    fun marksScoresThatDropAfterTheFirstCopy() {
        val druid = TierList.parse(dlPage)["druid"]!!
        assertTrue(druid["Unit 17"]!!.drops)
        assertFalse(druid["Frost Strike"]!!.drops)
    }

    @Test
    fun ignoresTheChangeLog() {
        val p = TierList.parse(dlPage)
        assertEquals(setOf("druid", "any"), p.keys)
        assertFalse(p.values.any { it.containsKey("Not a card") })
    }

    @Test
    fun fallsBackToPlainListLayout() {
        val p = TierList.parse(listPage)
        assertEquals(111, p["mage"]!!["Frost Strike"]!!.score)
        assertEquals(110, p["mage"]!!["Snoozin' Zookeeper"]!!.score)
        assertTrue(p["mage"]!!["Snoozin' Zookeeper"]!!.drops)
        assertEquals(7, p["any"]!!["Lorewalker Cho"]!!.score)
    }

    @Test
    fun pageWithoutCardsGivesNothing() {
        assertTrue(TierList.parse("<html><body><p>Just a moment...</p></body></html>").isEmpty())
        assertNull(TierList.parse(dlPage)["mage"])
    }
}
