package de.quadrixyt.landclaim.audit

import org.bukkit.entity.Entity
import org.bukkit.entity.Player
import java.util.UUID

data class ActorInfo(val uuid: UUID?, val name: String) {
    companion object {
        fun of(player: Player) = ActorInfo(player.uniqueId, player.name)

        fun of(entity: Entity?): ActorInfo = when (entity) {
            null -> ENVIRONMENT
            is Player -> of(entity)
            else -> ActorInfo(null, "#" + entity.type.name.lowercase())
        }

        fun environment(cause: String) = ActorInfo(null, "#" + cause.lowercase())

        val ENVIRONMENT = ActorInfo(null, "#environment")
    }
}
