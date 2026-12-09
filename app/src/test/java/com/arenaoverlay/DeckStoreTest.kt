package com.arenaoverlay

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test

class DeckStoreTest {
    private var changes = 0

    @Before
    fun setUp() {
        DeckStore.onChange = null
        DeckStore.clear()
        changes = 0
        DeckStore.onChange = { changes++ }
    }

    @After
    fun tearDown() {
        DeckStore.onChange = null
        DeckStore.clear()
    }

    @Test
    fun countsCopiesOfEachCard() {
        DeckStore.add("Frost Strike")
        DeckStore.add("Loa")
        DeckStore.add("Frost Strike")
        assertEquals(listOf("Frost Strike" to 2, "Loa" to 1), DeckStore.entries())
        assertEquals(3, DeckStore.total())
    }

    @Test
    fun removeTakesOneCopyThenTheCard() {
        DeckStore.add("Loa")
        DeckStore.add("Loa")
        DeckStore.remove("Loa")
        assertEquals(listOf("Loa" to 1), DeckStore.entries())
        DeckStore.remove("Loa")
        assertEquals(0, DeckStore.total())
    }

    @Test
    fun removingAnUnknownCardDoesNothing() {
        DeckStore.remove("Nope")
        assertEquals(0, DeckStore.total())
        assertEquals(0, changes)
    }

    @Test
    fun clearEmptiesTheDeck() {
        DeckStore.add("Loa")
        DeckStore.clear()
        assertEquals(emptyList<Pair<String, Int>>(), DeckStore.entries())
    }

    @Test
    fun notifiesOnEveryChange() {
        DeckStore.add("Loa")
        DeckStore.add("Loa")
        DeckStore.remove("Loa")
        DeckStore.clear()
        assertEquals(4, changes)
    }
}
