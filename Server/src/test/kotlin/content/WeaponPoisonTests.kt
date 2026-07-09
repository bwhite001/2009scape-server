package content

import TestUtils
import content.global.handlers.item.withitem.PoisonedWeaponListeners
import core.api.inInventory
import core.game.interaction.IntType
import core.game.interaction.InteractionListeners
import core.game.node.item.Item
import org.junit.jupiter.api.Assertions
import org.junit.jupiter.api.Test

class WeaponPoisonTests {
    companion object {
        // preTestSetup does not scan content listeners; register the one under test once per class.
        init {
            TestUtils.preTestSetup()
            PoisonedWeaponListeners().defineListeners()
        }
    }

    @Test
    fun weaponPoison1465PoisonsBluriteBolts() {
        TestUtils.getMockPlayer("poison1465").use { p ->
            p.inventory.clear()
            val poison = Item(1465, 1)   // Weapon poison (classic id)
            val bolts = Item(9139, 25)   // Blurite bolts (unpoisoned)
            p.inventory.add(poison)
            p.inventory.add(bolts)
            InteractionListeners.run(poison, bolts, IntType.ITEM, p)
            Assertions.assertTrue(inInventory(p, 9286),   // Blurite bolts (p)
                "using weapon poison 1465 on blurite bolts should yield blurite bolts (p) 9286")
        }
    }

    @Test
    fun weaponPoisonPlus5938PoisonsBluriteBoltsToPPlus() {
        TestUtils.getMockPlayer("poison5938").use { p ->
            p.inventory.clear()
            val poison = Item(5938, 1)   // Weapon poison+ (alternate id)
            val bolts = Item(9139, 25)
            p.inventory.add(poison)
            p.inventory.add(bolts)
            InteractionListeners.run(poison, bolts, IntType.ITEM, p)
            Assertions.assertTrue(inInventory(p, 9293),   // Blurite bolts (p+)
                "weapon poison+ 5938 should yield blurite bolts (p+) 9293")
        }
    }
}
