package content

import TestUtils
import content.global.skill.summoning.SummoningPouch
import core.ServerConstants
import core.game.node.entity.npc.NPC
import core.game.node.entity.skill.Skills
import org.junit.jupiter.api.Assertions
import org.junit.jupiter.api.Test

class SummoningFamiliarStatsTests {
    init { TestUtils.preTestSetup() }

    @Test
    fun swampTitanPouchSummonsFullStatFamiliar() {
        val npc = NPC.create(SummoningPouch.SWAMP_TITAN_POUCH.npcId, ServerConstants.HOME_LOCATION)
        npc.initConfig()
        Assertions.assertTrue(npc.skills.getStaticLevel(Skills.ATTACK) > 1,
            "Swamp Titan pouch summons a blank-stat familiar (attack == 1); expected the full-stat variant")
    }
}
