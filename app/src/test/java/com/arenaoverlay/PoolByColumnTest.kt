package com.arenaoverlay

import org.junit.Assert.assertEquals
import org.junit.Test

class PoolByColumnTest {
    @Test
    fun empty() {
        assertEquals(emptyList<Pair<Int, String>>(), poolByColumn(emptyList(), 2000))
    }

    @Test
    fun joinsLinesOfTheSameCardAndSplitsCards() {
        val lines = listOf(900 to "b1", 410 to "a2", 400 to "a1", 1500 to "c1", 905 to "b2")
        val cols = poolByColumn(lines, 2000)
        assertEquals(3, cols.size)
        assertEquals(405 to "a1\na2\n", cols[0])
        assertEquals("b1\nb2\n", cols[1].second)
        assertEquals(1500 to "c1\n", cols[2])
    }
}
