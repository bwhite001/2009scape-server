package content

import TestUtils
import content.minigame.pyramidplunder.PlunderUtils
import core.api.inInventory
import core.game.system.task.Pulse
import org.junit.jupiter.api.Assertions
import org.junit.jupiter.api.Test
import org.rs09.consts.Items

class PyramidPlunderScepterTests {
    init { TestUtils.preTestSetup() }

    @Test
    fun scepterIsGrantedEvenWhenPlayerMovesRightAfterExpel() {
        TestUtils.getMockPlayer("scepter").use { p ->
            p.inventory.clear()
            PlunderUtils.grantScepter(p)
            // Competing STANDARD pulse (same kind a walk click submits) within the delay window.
            p.pulseManager.run(object : Pulse(1) { override fun pulse(): Boolean = true })
            TestUtils.advanceTicks(4, false) // process pulses
            Assertions.assertTrue(inInventory(p, Items.PHARAOHS_SCEPTRE_9050),
                "scepter must be delivered despite the player's competing pulse")
        }
    }
}
