package content

import TestUtils.getMockPlayer
import org.junit.jupiter.api.Assertions
import org.junit.jupiter.api.Test
import org.rs09.consts.Items
import core.game.node.item.Item
import content.data.Quests
import core.game.node.entity.player.link.quest.Quest
import core.game.node.entity.player.link.quest.QuestRepository

class AccountSaveLoadTests {
    init {
        TestUtils.preTestSetup()
    }

    // Plugin scanning (which would normally auto-register the real quest catalogue via
    // ClassScanner) doesn't run in the test harness, so QuestRepository starts out with
    // no quests known at all. Register a throwaway quest directly - same pattern used by
    // QuestTests.kt - so we can drive real quest-completion state through the actual API.
    class TestSaveLoadQuest : Quest(Quests.TEST_QUEST, 0, 0, 5, 1, 0, 1, 2) {
        override fun newInstance(`object`: Any?): Quest = this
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
        // Register before the player is created: QuestRepository's per-player stage map
        // is seeded from the static quest catalogue at construction time.
        QuestRepository.register(TestSaveLoadQuest())

        val player = getMockPlayer("saveload-progress")
        player.skills.addExperience(core.game.node.entity.skill.Skills.WOODCUTTING, 10_000.0)
        val xpBefore = player.skills.getExperience(core.game.node.entity.skill.Skills.WOODCUTTING)

        // Drive real quest progress through the actual completion API (not just setting
        // `points` directly, which is derived from quest stages and gets recomputed on
        // parse - see QuestRepository.parse()/syncPoints()). This genuinely exercises the
        // save/load round-trip of quest state.
        player.questRepository.getQuest(Quests.TEST_QUEST)!!.finish(player)
        val qpBefore = player.questRepository.points
        Assertions.assertTrue(qpBefore > 0, "quest completion should have awarded points")

        player.relog()

        Assertions.assertEquals(xpBefore, player.skills.getExperience(core.game.node.entity.skill.Skills.WOODCUTTING), 0.001)
        Assertions.assertEquals(qpBefore, player.questRepository.points)
        Assertions.assertTrue(player.questRepository.isComplete(Quests.TEST_QUEST))
    }
}
