package de.quadrixyt.landclaim.command.argument

import de.quadrixyt.qavlen.commands.ArgumentType
import de.quadrixyt.qavlen.commands.CommandException
import de.quadrixyt.qavlen.commands.CommandSource
import org.bukkit.OfflinePlayer
import org.bukkit.Server

class OfflinePlayerArgument(private val server: Server) : ArgumentType<OfflinePlayer> {
    override val valueType: Class<OfflinePlayer> get() = OfflinePlayer::class.java

    override fun parse(input: String, source: CommandSource): OfflinePlayer =
        server.getPlayerExact(input) ?: server.getOfflinePlayerIfCached(input)
            ?: throw CommandException("player.unknown", mapOf("player" to input))

    override fun suggest(input: String, source: CommandSource): List<String> = server.onlinePlayers.map { it.name }
}
