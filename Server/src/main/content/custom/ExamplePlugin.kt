package content.custom

import core.api.Commands
import core.api.addItem
import core.api.sendMessage
import core.api.teleport
import core.game.interaction.InteractionListener
import core.game.node.entity.player.Player
import core.game.system.command.Privilege
import core.game.world.map.Location
import org.rs09.consts.Items

/**
 * Example custom plugin for solo play.
 *
 * Demonstrates the two most common content hooks. The [core.plugin.ClassScanner]
 * automatically discovers any class implementing a content interface at startup,
 * so there is NO registry to edit — just drop a class in here and rebuild (`./run`).
 *
 * Copy this file as a starting point for your own plugins.
 */
class ExamplePlugin : InteractionListener, Commands {

    /**
     * InteractionListener: react to clicking nodes (items, NPCs, scenery, ground items).
     * Return true if you handled the interaction.
     *
     * IMPORTANT: an (id, type, option) triple can only be registered ONCE. If the base
     * game already handles it, startup throws "X already defined". For example,
     * `on(Items.RING_OF_DUELLING8_2552, ITEM, "rub")` collides with the built-in
     * EnchantedJewelleryListener (the teleport) and breaks it — so pick interactions
     * that aren't already handled.
     *
     * Template (uncomment and point at a FREE id/option to use):
     *
     *   on(SOME_FREE_ITEM_ID, IntType.ITEM, "examine") { player, _ ->
     *       sendMessage(player, "Handled by ExamplePlugin.")
     *       true   // return true = we handled it
     *   }
     */
    override fun defineListeners() {
        // No live listener by default (see note above). Commands below are the working demo.
    }

    /**
     * Commands: define ::commands typed in chat. Privilege.ADMIN works in solo
     * because noauth_default_admin = true in worldprops/default.conf.
     */
    override fun defineCommands() {
        // ::starter -> give yourself a small kit
        define("starter", Privilege.ADMIN, "::starter", "Gives a basic starter kit.") { player, _ ->
            addItem(player, Items.COINS_995, 10000)
            addItem(player, Items.BRONZE_SWORD_1277, 1)
            sendMessage(player, "Starter kit added.")
        }

        // ::home -> teleport to Lumbridge
        define("home", Privilege.ADMIN, "::home", "Teleports to Lumbridge.") { player, _ ->
            teleport(player, Location.create(3222, 3218, 0))
            sendMessage(player, "Teleported home.")
        }
    }
}
