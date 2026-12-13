package de.quadrixyt.landclaim.command

import de.quadrixyt.landclaim.claim.LandService
import de.quadrixyt.landclaim.model.Land
import org.bukkit.entity.Player
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

class Selections(private val lands: LandService) {
    private val selected = ConcurrentHashMap<UUID, UUID>()

    fun find(player: Player, name: String, admin: Boolean): List<Land> {
        val candidates = if (admin) lands.all() else lands.landsOf(player.uniqueId) + lands.landsWithMember(player.uniqueId)
        val matches = candidates.filter { it.name.equals(name, ignoreCase = true) }.distinctBy { it.id }
        return matches.filter { it.owner == player.uniqueId }.ifEmpty { matches }
    }

    fun select(player: Player, land: Land) {
        selected[player.uniqueId] = land.id
    }

    fun clear(player: Player) {
        selected.remove(player.uniqueId)
    }

    fun selected(player: Player): Land? {
        val id = selected[player.uniqueId] ?: return null
        return lands.land(id) ?: run {
            selected.remove(player.uniqueId)
            null
        }
    }
}
