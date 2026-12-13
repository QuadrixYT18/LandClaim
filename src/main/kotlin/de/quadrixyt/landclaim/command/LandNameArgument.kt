package de.quadrixyt.landclaim.command

import de.quadrixyt.landclaim.claim.LandService
import de.quadrixyt.qavlen.commands.ArgumentType
import de.quadrixyt.qavlen.commands.CommandSource
import org.bukkit.entity.Player

/** A land name typed by a player; resolved by the command because the same name can exist for different owners. */
data class LandName(val value: String)

/** Greedy land-name argument with suggestions from the player's own lands and lands they are a member of. */
class LandNameArgument(private val lands: LandService) : ArgumentType<LandName> {
    override val valueType: Class<LandName> get() = LandName::class.java

    override val greedy: Boolean get() = true

    override fun parse(input: String, source: CommandSource): LandName = LandName(input.trim())

    override fun suggest(input: String, source: CommandSource): List<String> {
        val player = source.unwrap(Player::class.java) ?: return emptyList()
        return (lands.landsOf(player.uniqueId) + lands.landsWithMember(player.uniqueId)).map { it.name }.distinct()
    }
}
