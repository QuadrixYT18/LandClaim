package de.quadrixyt.landclaim.command

import de.quadrixyt.landclaim.claim.Actor
import de.quadrixyt.landclaim.claim.ClaimOutcome
import de.quadrixyt.landclaim.land.ChunkKey
import de.quadrixyt.qavlen.commands.CommandException
import de.quadrixyt.qavlen.commands.annotations.Command
import de.quadrixyt.qavlen.commands.annotations.Execute
import de.quadrixyt.qavlen.commands.annotations.Permission
import de.quadrixyt.qavlen.commands.annotations.Sender
import de.quadrixyt.qavlen.commands.annotations.Subcommand
import org.bukkit.entity.Player

@Command("unclaim", description = "command.unclaim")
@Permission("landclaim.use")
class UnclaimCommand(private val context: ClaimContext) {
    @Execute
    fun unclaim(@Sender player: Player) {
        run(player, ChunkKey.of(player.location), confirmed = false)
    }

    private fun run(player: Player, chunk: ChunkKey, confirmed: Boolean) {
        val limits = context.limits.limits(player)
        val future = context.claims.unclaim(Actor(player.uniqueId, player.name), chunk, limits, force = false, confirmed = confirmed)
        context.replies.handle(player, future) { outcome ->
            when (outcome) {
                is ClaimOutcome.Done -> {
                    context.messages.send(player, outcome.key, outcome.placeholders)
                    context.showBorders(player)
                }
                is ClaimOutcome.Confirm -> {
                    context.messages.send(player, outcome.key, outcome.placeholders)
                    context.messages.send(player, "confirm.hint", "seconds" to context.config().claims.confirmationTimeout.seconds)
                    context.confirmations.request(player.uniqueId) {
                        context.scheduler.entity(player, { run(player, chunk, confirmed = true) })
                    }
                }
            }
        }
    }

    @Subcommand("all")
    fun all(@Sender player: Player) {
        val land = context.lands.landAt(ChunkKey.of(player.location)) ?: throw CommandException("land.none-here")
        if (land.owner != player.uniqueId) throw CommandException("unclaim.not-owner")
        context.messages.send(player, "unclaim.confirm-all", "land" to land.name, "size" to land.size)
        context.messages.send(player, "confirm.hint", "seconds" to context.config().claims.confirmationTimeout.seconds)
        context.confirmations.request(player.uniqueId) {
            context.replies.handle(player, context.claims.delete(Actor(player.uniqueId, player.name), land.id, force = false)) {
                if (it is ClaimOutcome.Done) context.messages.send(player, it.key, it.placeholders)
            }
        }
    }
}
