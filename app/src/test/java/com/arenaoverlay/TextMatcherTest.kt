package com.arenaoverlay

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TextMatcherTest {
    private val m = TextMatcher(
        mapOf(
            "Fire Fly" to listOf("<b>Battlecry:</b> Add a 1/2 Elemental to your hand."),
            "Bomb Tosser" to listOf("Deal 3 damage to a random enemy minion."),
            "Mad Bomber" to listOf("<b>Battlecry:</b> Deal 3 damage to a random enemy minion."),
            "Twin A" to listOf("Summon two 2/2 Treants with <b>Taunt</b>."),
            "Twin B" to listOf("Summon two 2/2 Treants with <b>Taunt</b>."),
            "Reprint" to listOf("Draw a card. Gain 5 Armor this turn.", "Draw two cards and gain Armor."),
            "Vanilla" to listOf("<b>Taunt</b>")
        )
    )

    @Test
    fun wordsDropMarkupAndShortWords() {
        assertEquals(
            setOf("battlecry", "elemental", "your", "hand"),
            TextMatcher.words("<b>Battlecry:</b> Add a 1/2\nElemental to your hand.")
        )
    }

    @Test
    fun findsCardByItsText() {
        assertEquals("Fire Fly", m.match("Battlecry: Add a 1/2\nElemental to your hand.")?.first)
    }

    @Test
    fun toleratesAMisreadWord() {
        assertEquals("Fire Fly", m.match("Battlecry: Add a 1/2 Elernental to your hand")?.first)
    }

    @Test
    fun prefersTheCardWhoseWholeTextFits() {
        assertEquals("Mad Bomber", m.match("Battlecry: Deal 3 damage to a random enemy minion.")?.first)
        assertEquals("Bomb Tosser", m.match("Deal 3 damage to a random enemy minion.")?.first)
    }

    @Test
    fun identicalTextOnTwoCardsIsNotGuessed() {
        assertNull(m.match("Summon two 2/2 Treants with Taunt."))
    }

    @Test
    fun severalTextsForOneNameAreFine() {
        assertEquals("Reprint", m.match("Draw two cards and gain Armor")?.first)
    }

    @Test
    fun tooLittleOrUnrelatedTextGivesNothing() {
        assertNull(m.match("Taunt"))
        assertNull(m.match("Choose a card for your deck"))
        assertNull(m.match(""))
    }
}
