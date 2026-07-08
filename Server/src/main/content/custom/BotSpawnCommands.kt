package content.custom

import core.api.Commands
import core.game.bots.GeneralBotCreator
import core.game.bots.PlayerScripts
import core.game.bots.Script
import core.game.system.command.Privilege
import core.game.world.GameWorld
import core.tools.colorize

/**
 * Adds `::bots` for spawning standalone AI bots into the world on demand.
 *
 * This is different from the built-in `::script` (BottingCommandSet), which turns
 * YOUR OWN character into a bot. `::bots` instead creates fresh [core.game.bots.AIPlayer]
 * bots at your location — the same mechanism [core.game.world.ImmerseWorld] uses to
 * populate the live world at startup.
 *
 * Usage:
 *   ::bots                      -> show help + how many scripts are available
 *   ::bots list                 -> list every spawnable script identifier
 *   ::bots <identifier> [count] -> spawn [count] bots (default 1) running that script
 *
 * Example: `::bots chicken_killer 5`
 */
class BotSpawnCommands : Commands {

    private val maxPerSpawn = 20

    override fun defineCommands() {
        define("bots", Privilege.ADMIN, "::bots <identifier> [count]", "Spawns AI bots running a script.") { player, args ->
            if (GameWorld.settings?.enabled_botting != true) {
                reject(player, "Botting is disabled on this world (set enable_botting = true in worldprops).")
            }

            // No identifier -> show help.
            if (args.size < 2) {
                notify(player, "Usage: ::bots <identifier> [count]")
                notify(player, "Try ::bots list to see the ${PlayerScripts.identifierMap.size} available scripts.")
                return@define
            }

            // ::bots list -> enumerate available scripts.
            if (args[1].equals("list", ignoreCase = true)) {
                if (PlayerScripts.identifierMap.isEmpty()) {
                    notify(player, "No bot scripts are registered.")
                    return@define
                }
                notify(player, colorize("%RAvailable bot scripts:"))
                for (script in PlayerScripts.identifierMap.values.sortedBy { it.identifier }) {
                    notify(player, "${script.identifier}  -  ${script.name}")
                }
                return@define
            }

            val identifier = args[1]
            val script = PlayerScripts.identifierMap[identifier]
            if (script == null) {
                reject(player, "Unknown script '$identifier'. Use ::bots list to see valid identifiers.")
                return@define // unreachable (reject throws) but lets the compiler smart-cast below
            }

            // Parse optional count, clamp to [1, maxPerSpawn].
            val requested = if (args.size >= 3) args[2].toIntOrNull() ?: 1 else 1
            val count = requested.coerceIn(1, maxPerSpawn)
            if (requested > maxPerSpawn) {
                notify(player, colorize("%RCapped at $maxPerSpawn bots per command (you asked for $requested)."))
            }

            repeat(count) {
                // Fresh script instance per bot; spawn at the player's current tile.
                GeneralBotCreator(script.clazz.newInstance() as Script, player.location)
            }
            notify(player, "Spawned $count '${script.name}' bot(s) at your location.")
        }
    }
}
