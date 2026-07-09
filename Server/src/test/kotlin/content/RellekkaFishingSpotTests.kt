package content

import TestUtils
import content.global.skill.fishing.FishingSpot
import core.ServerConstants
import org.junit.jupiter.api.Assertions
import org.junit.jupiter.api.Test
import java.io.File

class RellekkaFishingSpotTests {
    init { TestUtils.preTestSetup() }

    private val spawns = File(ServerConstants.CONFIG_PATH + "npc_spawns.json").readText()
    private val entry = Regex("\"npc_id\":\\s*\"(\\d+)\",\\s*\"loc_data\":\\s*\"([^\"]*)\"")

    /** The npc_id whose loc_data contains the given tile prefix (unique after the fix). */
    private fun idAtTile(tilePrefix: String): Int? =
        entry.findAll(spawns).firstOrNull { it.groupValues[2].contains(tilePrefix) }?.groupValues?.get(1)?.toInt()

    @Test
    fun fishermanPierOffersCageHarpoon() {
        val id = idAtTile("{2641,3700,")
        Assertions.assertNotNull(id, "no fishing spot spawned at the Rellekka fisherman pier tile")
        Assertions.assertEquals(FishingSpot.CAGE_HARPOON, FishingSpot.forId(id!!))
    }

    @Test
    fun islePierOffersNetHarpoon() {
        val id = idAtTile("{2410,3780,")
        Assertions.assertNotNull(id, "no fishing spot spawned at the Jatizso/Neitiznot pier tile")
        Assertions.assertEquals(FishingSpot.NET_HARPOON, FishingSpot.forId(id!!))
    }
}
