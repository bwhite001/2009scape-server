package content

import TestUtils
import content.data.Quests
import content.global.travel.ship.SeamanDialoguePlugin
import content.region.asgarnia.portsarim.quest.piratestreasure.PiratesTreasure
import core.game.node.entity.player.link.quest.QuestRepository
import org.junit.jupiter.api.Assertions
import org.junit.jupiter.api.Test

class SeamanPayFareTests {
    companion object {
        // preTestSetup does not scan Quests; register Pirate's Treasure so the mock
        // player's quest-stage map is seeded (avoids a null-stage lookup).
        init {
            TestUtils.preTestSetup()
            QuestRepository.register(PiratesTreasure())
        }
    }

    @Test
    fun noNoticeOnTalkToWhenQuestComplete() {
        TestUtils.getMockPlayer("seamandone").use { p ->
            val repo = p.questRepository
            repo.setStageNonmonotonic(repo.getQuest(Quests.PIRATES_TREASURE),100)
            // talk-to path (payFare = false): never show the notice
            Assertions.assertFalse(SeamanDialoguePlugin.shouldShowIncompleteNotice(p, false))
            // pay-fare path with quest complete: also no notice
            Assertions.assertFalse(SeamanDialoguePlugin.shouldShowIncompleteNotice(p, true))
        }
    }

    @Test
    fun noticeOnlyOnPayFareWhenQuestIncomplete() {
        TestUtils.getMockPlayer("seamantodo").use { p ->
            val repo = p.questRepository
            repo.setStageNonmonotonic(repo.getQuest(Quests.PIRATES_TREASURE),0)
            // pay-fare attempt while incomplete: show the notice
            Assertions.assertTrue(SeamanDialoguePlugin.shouldShowIncompleteNotice(p, true))
            // talk-to while incomplete: still no notice
            Assertions.assertFalse(SeamanDialoguePlugin.shouldShowIncompleteNotice(p, false))
        }
    }
}
