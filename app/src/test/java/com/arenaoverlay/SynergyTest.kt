package com.arenaoverlay

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SynergyTest {
    private val timeways = CardInfo(
        "Manifested Timeways", "<b>Battlecry:</b> If you control\nan Aura, deal 3 damage to all enemies.",
        4, "MINION", setOf("ELEMENTAL"), "", setOf("BATTLECRY")
    )
    private val aura = CardInfo("Resistance Aura", "Your opponent's spells cost (1) more. Lasts 2 enemy turns.", 2, "SPELL", emptySet(), "HOLY")
    private val tank = CardInfo("Tankgineer", "<b>Divine Shield</b> <b>Deathrattle:</b> Summon a 7/7 Tank with <b>Divine Shield</b>.", 4, "MINION", setOf("MECHANICAL"), "", setOf("DIVINE_SHIELD", "DEATHRATTLE"))
    private val mechFan = CardInfo("Mech Fan", "Your Mechs have +1 Attack.", 2, "MINION")
    private val elemFan = CardInfo("Elem Fan", "<b>Battlecry:</b> If you played an Elemental last turn, draw a card.", 3, "MINION", setOf("ELEMENTAL"))
    private val holyFan = CardInfo("Holy Fan", "After you cast a Holy spell, gain 2 Armor.", 3, "MINION")
    private val amalgam = CardInfo("Amalgam", "", 1, "MINION", setOf("ALL"))
    private val vanilla = CardInfo("Yeti", "", 4, "MINION")

    @Test
    fun hasTagsFromTypeSchoolKeywordsAndName() {
        assertEquals(setOf("ELEMENTAL", "BATTLECRY"), Synergy.has(timeways))
        assertEquals(setOf("HOLY", "AURA"), Synergy.has(aura))
        assertEquals(setOf("MECHANICAL", "DIVINE_SHIELD", "DEATHRATTLE"), Synergy.has(tank))
        assertTrue("MURLOC" in Synergy.has(amalgam))
    }

    @Test
    fun wantsTagsMentionedInTheText() {
        assertEquals(setOf("AURA"), Synergy.wants(timeways))
        assertEquals(setOf("MECHANICAL"), Synergy.wants(mechFan))
        assertEquals(setOf("HOLY"), Synergy.wants(holyFan))
        assertEquals(emptySet<String>(), Synergy.wants(tank)) // its own keywords are not a wish
        assertEquals(emptySet<String>(), Synergy.wants(vanilla))
    }

    @Test
    fun countsBothDirectionsAndCopies() {
        // offered: the aura. Deck: 2x Timeways (want an Aura), Holy Fan (wants Holy), Yeti.
        val r = Synergy.score(aura, listOf(timeways to 2, holyFan to 1, vanilla to 3))
        assertEquals(3, r.count)
        assertEquals(listOf("Aura", "Holy"), r.tags)
    }

    @Test
    fun tribeSynergy() {
        assertEquals(Synergy.Result(1, listOf("Mech")), Synergy.score(tank, listOf(mechFan to 1, vanilla to 1)))
        assertEquals(2, Synergy.score(elemFan, listOf(timeways to 1, amalgam to 1)).count)
    }

    @Test
    fun noSynergy() {
        assertEquals(Synergy.Result(0, emptyList()), Synergy.score(vanilla, listOf(tank to 2)))
        assertEquals(0, Synergy.score(tank, emptyList()).count)
    }

    @Test
    fun detailsListTheDeckCardsAndReasons() {
        val d = Synergy.details(aura, listOf(holyFan to 1, vanilla to 3, timeways to 2))
        assertEquals(
            listOf(
                Synergy.Detail("Manifested Timeways", 2, listOf("Aura")),
                Synergy.Detail("Holy Fan", 1, listOf("Holy"))
            ),
            d
        )
        assertEquals(Synergy.score(aura, listOf(holyFan to 1, timeways to 2)).count, d.sumOf { it.copies })
        assertEquals(emptyList<Synergy.Detail>(), Synergy.details(vanilla, listOf(tank to 2)))
    }
}
