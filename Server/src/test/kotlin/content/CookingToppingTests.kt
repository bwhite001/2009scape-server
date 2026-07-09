package content

import TestUtils
import content.global.skill.cooking.recipe.ToppingListener
import core.api.inInventory
import core.game.interaction.IntType
import core.game.interaction.InteractionListeners
import core.game.node.entity.skill.Skills
import core.game.node.item.Item
import org.junit.jupiter.api.Assertions
import org.junit.jupiter.api.Test
import org.rs09.consts.Items

class CookingToppingTests {
    companion object {
        // preTestSetup does not scan content listeners; register the one under test once per class.
        init {
            TestUtils.preTestSetup()
            ToppingListener().defineListeners()
        }
    }

    @Test
    fun usingTomatoOnChoppedOnionProducesOnionAndTomato() {
        TestUtils.getMockPlayer("tomatoonion").use { p ->
            p.inventory.clear()
            val tomato = Item(Items.TOMATO_1982)
            val onion = Item(Items.CHOPPED_ONION_1871)
            p.inventory.add(tomato)
            p.inventory.add(onion)
            // used = tomato, with = chopped onion (the order in the bug report)
            InteractionListeners.run(tomato, onion, IntType.ITEM, p)
            Assertions.assertTrue(inInventory(p, Items.ONION_AND_TOMATO_1875),
                "expected Onion & tomato (1875) after mixing")
            Assertions.assertFalse(inInventory(p, Items.TOMATO_1982), "tomato should be consumed")
        }
    }

    @Test
    fun eggAndTomatoStillWorksAfterAddingOnionAndTomato() {
        TestUtils.getMockPlayer("eggtomato").use { p ->
            p.inventory.clear()
            p.skills.setStaticLevel(Skills.COOKING, 99)
            p.skills.setLevel(Skills.COOKING, 99)
            val tomato = Item(Items.TOMATO_1982)
            val egg = Item(Items.SCRAMBLED_EGG_7078)
            p.inventory.add(tomato)
            p.inventory.add(egg)
            InteractionListeners.run(tomato, egg, IntType.ITEM, p)
            Assertions.assertTrue(inInventory(p, Items.EGG_AND_TOMATO_7064),
                "egg-and-tomato recipe must be unaffected by the new entry")
        }
    }
}
