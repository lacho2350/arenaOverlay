package com.arenaoverlay

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CardMatcherTest {
    private val m = CardMatcher(
        listOf(
            "Frost Strike", "Snoozin' Zookeeper", "Malignant Horror", "Acolyte of Death",
            "Reska, the Pit Boss", "Lorewalker Cho", "Loa", "Déjà Vu"
        )
    )

    @Test
    fun exactName() {
        assertEquals("Frost Strike" to 1.0, m.match("Frost Strike"))
    }

    @Test
    fun ignoresCasePunctuationAndSpaces() {
        assertEquals("Snoozin' Zookeeper", m.match("SNOOZIN ZOOKEEPER")?.first)
        assertEquals("Reska, the Pit Boss", m.match("Reska the  Pit Boss")?.first)
    }

    @Test
    fun ignoresAccents() {
        assertEquals("Déjà Vu", m.match("Deja Vu")?.first)
    }

    @Test
    fun toleratesOcrMistakes() {
        assertEquals("Frost Strike", m.match("Frost Strlke")?.first)
        assertEquals("Malignant Horror", m.match("Mallgnant Horr0r")?.first)
    }

    @Test
    fun acceptsNameWithAPieceCutOffOrExtraCharacters() {
        assertEquals("Lorewalker Cho", m.match("Lorewalker Ch")?.first)
        assertEquals("Malignant Horror", m.match("2 Malignant Horror |")?.first)
        assertEquals("Acolyte of Death", m.match("Acolyte of Deat")?.first)
    }

    @Test
    fun toleratesAQuarterOfWrongCharactersInLongNames() {
        assertEquals("Snoozin' Zookeeper", m.match("Sn0ozln Zo0keepcr")?.first)
    }

    @Test
    fun rejectsOtherText() {
        assertNull(m.match("Choose a card"))
        assertNull(m.match("Battlecry: Deal 3 damage"))
        assertNull(m.match("Lorewalk")) // too much of the name missing
        assertNull(m.match(""))
    }

    @Test
    fun shortTextMustMatchExactly() {
        assertEquals("Loa", m.match("Loa")?.first)
        assertNull(m.match("Lo"))
        assertNull(m.match("Lob"))
    }

    @Test
    fun levenshteinDistance() {
        assertEquals(0, CardMatcher.levenshtein("abc", "abc"))
        assertEquals(3, CardMatcher.levenshtein("", "abc"))
        assertEquals(3, CardMatcher.levenshtein("kitten", "sitting"))
    }

    @Test
    fun normalise() {
        assertEquals("snoozinzookeeper", CardMatcher.norm("Snoozin' Zookeeper"))
    }
}
