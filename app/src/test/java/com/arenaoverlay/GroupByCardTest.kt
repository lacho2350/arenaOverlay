package com.arenaoverlay

import org.junit.Assert.assertEquals
import org.junit.Test

class GroupByCardTest {
    private val width = 1700

    @Test
    fun nothingOnScreen() {
        assertEquals(emptyList<String>(), groupByCard(emptyList(), width))
    }

    @Test
    fun threeCardsLeftToRight() {
        val hits = listOf(Hit("C", 1300, 1.0), Hit("A", 400, 1.0), Hit("B", 850, 0.9))
        assertEquals(listOf("A", "B", "C"), groupByCard(hits, width))
    }

    @Test
    fun twoHitsOnTheSameCardKeepTheBestMatch() {
        val hits = listOf(
            Hit("A", 400, 0.85), Hit("A2", 430, 1.0), Hit("B", 850, 1.0), Hit("C", 1300, 1.0)
        )
        assertEquals(listOf("A2", "B", "C"), groupByCard(hits, width))
    }

    @Test
    fun moreThanThreePositionsAreReportedAsIs() {
        val hits = (0 until 5).map { Hit("N$it", 100 + it * 300, 1.0) }
        assertEquals(5, groupByCard(hits, width).size)
    }

    @Test
    fun deckListColumnIsDropped() {
        val hits = listOf(
            Hit("A", 400, 1.0), Hit("B", 850, 1.0), Hit("C", 1300, 1.0),
            Hit("D1", 1650, 1.0), Hit("D2", 1655, 1.0), Hit("D3", 1660, 1.0)
        )
        assertEquals(listOf("A", "B", "C"), groupByCard(hits, width))
    }

    @Test
    fun nameAndTextOfTheSameCardCountOnce() {
        val hits = listOf(Hit("A", 400, 0.6), Hit("A", 410, 0.9), Hit("B", 850, 1.0))
        assertEquals(listOf("A", "B"), groupByCard(hits, width))
    }
}
