package content

import TestUtils.getMockPlayer
import org.junit.jupiter.api.Assertions
import org.junit.jupiter.api.Test
import org.rs09.consts.Items
import core.game.node.item.Item

class AccountSaveLoadTests {
    init {
        TestUtils.preTestSetup()
    }

    @Test
    fun emptyPlayerSurvivesRelog() {
        val player = getMockPlayer("saveload-empty")
        player.relog()
        Assertions.assertEquals(28, player.inventory.freeSlots())
    }

    @Test
    fun containersSurviveRelog() {
        val player = getMockPlayer("saveload-containers")
        player.inventory.clear(); player.bank.clear(); player.equipment.clear()

        player.inventory.add(Item(Items.COINS_995, 5000))
        player.inventory.add(Item(Items.ABYSSAL_WHIP_4151, 1))
        player.bank.add(Item(Items.COINS_995, 1_000_000))
        player.bank.add(Item(Items.SHARK_385, 100))
        player.equipment.add(Item(Items.RUNE_PLATEBODY_1127, 1))

        player.relog()

        Assertions.assertEquals(5000, player.inventory.getAmount(Item(Items.COINS_995)))
        Assertions.assertTrue(player.inventory.containsItem(Item(Items.ABYSSAL_WHIP_4151, 1)))
        Assertions.assertEquals(1_000_000, player.bank.getAmount(Item(Items.COINS_995)))
        Assertions.assertEquals(100, player.bank.getAmount(Item(Items.SHARK_385)))
        Assertions.assertTrue(player.equipment.containsItem(Item(Items.RUNE_PLATEBODY_1127, 1)))
    }

    @Test
    fun skillsAndQuestPointsSurviveRelog() {
        val player = getMockPlayer("saveload-progress")
        player.skills.addExperience(core.game.node.entity.skill.Skills.WOODCUTTING, 10_000.0)
        val xpBefore = player.skills.getExperience(core.game.node.entity.skill.Skills.WOODCUTTING)
        val qpBefore = player.questRepository.points

        player.relog()

        Assertions.assertEquals(xpBefore, player.skills.getExperience(core.game.node.entity.skill.Skills.WOODCUTTING), 0.001)
        Assertions.assertEquals(qpBefore, player.questRepository.points)
    }
}
