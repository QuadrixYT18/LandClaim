package de.quadrixyt.landclaim.command

import de.quadrixyt.landclaim.claim.LandService
import de.quadrixyt.landclaim.message.Messages
import de.quadrixyt.landclaim.model.LandSetting
import de.quadrixyt.qavlen.commands.ArgumentType
import de.quadrixyt.qavlen.commands.CommandException
import de.quadrixyt.qavlen.commands.CommandSource
import org.bukkit.OfflinePlayer
import org.bukkit.Server
import org.bukkit.entity.Player

data class VisitTarget(val player: OfflinePlayer)

/** Owner of a land to visit; suggests owners of public lands, online or not. */
class VisitTargetArgument(private val server: Server, private val lands: LandService) : ArgumentType<VisitTarget> {
    override val valueType: Class<VisitTarget> get() = VisitTarget::class.java

    override fun parse(input: String, source: CommandSource): VisitTarget =
        VisitTarget(server.getPlayerExact(input) ?: server.getOfflinePlayerIfCached(input) ?: throw CommandException("player.unknown", mapOf("player" to input)))

    override fun suggest(input: String, source: CommandSource): List<String> {
        val viewer = source.unwrap(Player::class.java)?.uniqueId
        return lands.all().asSequence()
            .filter { it.owner != viewer && it.setting(LandSetting.PUBLIC_VISITS) && viewer !in it.bans }
            .map { Messages.name(it.owner) }
            .distinct()
            .sorted()
            .toList()
    }
}
