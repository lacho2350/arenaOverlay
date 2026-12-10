package com.arenaoverlay

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GameTrackerTest {
    private fun tracker() = GameTracker(listOf("A" to 2, "B" to 1))

    @Test
    fun startsWithTheWholeDeck() {
        val t = tracker()
        assertEquals(3, t.size())
        assertEquals(3, t.left())
        assertEquals(listOf(GameTracker.Row("A", 2, 2, false), GameTracker.Row("B", 1, 1, false)), t.rows())
    }

    @Test
    fun drawAndUndo() {
        val t = tracker()
        assertTrue(t.draw("A"))
        assertTrue(t.draw("A"))
        assertFalse(t.draw("A")) // none left
        assertFalse(t.draw("Nope"))
        assertEquals(1, t.left())
        assertTrue(t.undo("A"))
        assertEquals(2, t.left())
        assertFalse(t.undo("B"))
    }

    @Test
    fun seenOnScreenMarksOnlyTheFirstCopyOnce() {
        val t = tracker()
        assertTrue(t.seen("A"))
        assertFalse(t.seen("A")) // read again: not a second copy
        assertFalse(t.seen("Nope"))
        assertEquals(2, t.left())
    }

    @Test
    fun seenDoesNotAddToAManualMark() {
        val t = tracker()
        t.draw("B")
        assertFalse(t.seen("B"))
        assertEquals(2, t.left())
    }

    @Test
    fun cardsAddedMidGame() {
        val t = tracker()
        t.addExtra("X")
        t.addExtra("A")
        assertEquals(5, t.size())
        assertEquals(GameTracker.Row("X", 1, 1, true), t.rows().last())
        assertEquals(3, t.rows().first().total)
        assertTrue("X" in t.names())
    }

    @Test
    fun cutCandidatesAreTheLowestValuedCopies() {
        val deck = listOf("Good" to 2, "Bad" to 2, "Mid" to 1, "Unknown" to 1)
        val score = mapOf("Good" to 100, "Bad" to 20, "Mid" to 60)
        assertEquals(mapOf("Bad" to 2, "Mid" to 1), cutCandidates(deck, { score[it] }, 3))
        assertEquals(mapOf("Bad" to 1), cutCandidates(deck, { score[it] }, 1))
        assertEquals(emptyMap<String, Int>(), cutCandidates(deck, { score[it] }, 0))
    }
}
