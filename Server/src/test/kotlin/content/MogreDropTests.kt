package content

import TestUtils
import core.ServerConstants
import core.game.node.entity.npc.NPC
import org.junit.jupiter.api.Assertions
import org.junit.jupiter.api.Test
import org.rs09.consts.NPCs

class MogreDropTests {
    init { TestUtils.preTestSetup() }

    @Test
    fun mogreCanDropGoldCharm() {
        val npc = NPC.create(NPCs.MOGRE_114, ServerConstants.HOME_LOCATION)
        TestUtils.getMockPlayer("mogredrops").use { p ->
            var goldCharms = 0
            // Charm table is rolled once per kill; 3000 rolls makes a >0 count overwhelmingly
            // likely if a gold charm (12158) can drop at all.
            repeat(3000) {
                for (item in npc.definition.dropTables.roll(npc, p, 1)) {
                    if (item.id == 12158) goldCharms++
                }
            }
            Assertions.assertTrue(goldCharms > 0,
                "Mogre never dropped a gold charm over 3000 rolls (charm table broken)")
        }
    }
}
