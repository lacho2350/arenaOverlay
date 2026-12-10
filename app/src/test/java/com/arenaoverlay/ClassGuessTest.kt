package com.arenaoverlay

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ClassGuessTest {
    private val all = listOf("dk", "paladin", "mage", "druid", "rogue")
    private val sections = all.associateWith { c ->
        val s = hashSetOf("Tankgineer") // neutral: listed for every class
        if (c == "paladin") s += listOf("Resistance Aura", "Manifested Timeways", "Dual")
        if (c == "dk") s += listOf("Remorseless Winter", "Dual")
        s as Set<String>
    }

    @Test
    fun nothingSeenMeansNoGuess() {
        assertNull(ClassGuess(sections).best())
    }

    @Test
    fun neutralAndUnknownCardsDoNotVote() {
        val g = ClassGuess(sections)
        g.see(listOf("Tankgineer", "Not A Card"))
        assertNull(g.best())
    }

    @Test
    fun classCardsDecide() {
        val g = ClassGuess(sections)
        g.see(listOf("Manifested Timeways", "Tankgineer", "Resistance Aura"))
        assertEquals("paladin", g.best())
    }

    @Test
    fun tieGivesNoGuessUntilBroken() {
        val g = ClassGuess(sections)
        g.see(listOf("Dual"))
        assertNull(g.best())
        g.see(listOf("Remorseless Winter"))
        assertEquals("dk", g.best())
    }

    @Test
    fun resetForgetsVotes() {
        val g = ClassGuess(sections)
        g.see(listOf("Resistance Aura"))
        g.reset()
        assertNull(g.best())
    }
}
