package de.quadrixyt.landclaim.command

import de.quadrixyt.landclaim.claim.LandService
import de.quadrixyt.landclaim.model.Land
import org.bukkit.entity.Player
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * `/claim select <land>`: remembers one land per player, so management commands work from anywhere. The selection
 * ends when the land no longer exists.
 */
class Selections(private val lands: LandService) {
    private val selected = ConcurrentHashMap<UUID, UUID>()

    /** Lands named [name] the player may select: own lands and lands they are a member of; admins any land. */
    fun find(player: Player, name: String, admin: Boolean): List<Land> {
        val candidates = if (admin) lands.all() else lands.landsOf(player.uniqueId) + lands.landsWithMember(player.uniqueId)
        val matches = candidates.filter { it.name.equals(name, ignoreCase = true) }.distinctBy { it.id }
        // Prefer the player's own land when an admin's search also finds lands of others with the same name.
        return matches.filter { it.owner == player.uniqueId }.ifEmpty { matches }
    }

    fun select(player: Player, land: Land) {
        selected[player.uniqueId] = land.id
    }

    fun clear(player: Player) {
        selected.remove(player.uniqueId)
    }

    /** The selected land, or null when none is selected or it was deleted meanwhile. */
    fun selected(player: Player): Land? {
        val id = selected[player.uniqueId] ?: return null
        return lands.land(id) ?: run {
            selected.remove(player.uniqueId)
            null
        }
    }
}
