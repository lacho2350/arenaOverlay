package com.arenaoverlay

import org.junit.Assert.assertEquals
import org.junit.Test

class SlotsAndSuggestTest {
    private val w = 2484

    @Test
    fun threeCardsFillSlotsInOrder() {
        val cards = listOf(Hit("C", 1705, 1.0), Hit("A", 757, 1.0), Hit("B", 1235, 1.0))
        assertEquals(listOf("A", "B", "C"), slotsFor(cards, w))
    }

    @Test
    fun missingMiddleCardLeavesMiddleSlotEmpty() {
        val cards = listOf(Hit("A", 757, 1.0), Hit("C", 1705, 1.0))
        assertEquals(listOf("A", null, "C"), slotsFor(cards, w))
    }

    @Test
    fun singleCardGoesToItsPosition() {
        assertEquals(listOf(null, "B", null), slotsFor(listOf(Hit("B", 1235, 1.0)), w))
        assertEquals(listOf(null, null, "C"), slotsFor(listOf(Hit("C", 1705, 1.0)), w))
    }

    @Test
    fun twoCardsInTheSameZoneFallBackToOrder() {
        val cards = listOf(Hit("A", 300, 1.0), Hit("B", 800, 1.0))
        assertEquals(listOf("A", "B", null), slotsFor(cards, w))
    }

    private val names = listOf(
        "Tankgineer", "Tar Creeper", "Resistance Aura", "Manifested Timeways",
        "Sunken Tank", "Aura of Tar"
    )

    @Test
    fun suggestPutsNamesStartingWithTheQueryFirst() {
        assertEquals(listOf("Tar Creeper", "Aura of Tar"), suggest("tar", names, 4))
        assertEquals(listOf("Tankgineer", "Sunken Tank"), suggest("Tank", names, 4))
    }

    @Test
    fun suggestIgnoresCaseSpacesAndLimitsResults() {
        assertEquals(listOf("Resistance Aura"), suggest("resistancea", names, 4))
        assertEquals(1, suggest("a", names, 1).size)
        assertEquals(emptyList<String>(), suggest("", names, 4))
        assertEquals(emptyList<String>(), suggest("zzz", names, 4))
    }
}
