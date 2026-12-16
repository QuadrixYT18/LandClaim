package de.quadrixyt.landclaim.command

import de.quadrixyt.landclaim.claim.Actor
import de.quadrixyt.landclaim.claim.ClaimOutcome
import de.quadrixyt.landclaim.claim.limit.Limits
import de.quadrixyt.landclaim.command.argument.LandName
import de.quadrixyt.landclaim.command.argument.VisitTarget
import de.quadrixyt.landclaim.land.ChunkKey
import de.quadrixyt.landclaim.land.Land
import de.quadrixyt.landclaim.land.LandRole
import de.quadrixyt.landclaim.land.LandSetting
import de.quadrixyt.qavlen.commands.CommandException
import de.quadrixyt.qavlen.commands.annotations.Arg
import de.quadrixyt.qavlen.commands.annotations.Command
import de.quadrixyt.qavlen.commands.annotations.Execute
import de.quadrixyt.qavlen.commands.annotations.Greedy
import de.quadrixyt.qavlen.commands.annotations.Optional
import de.quadrixyt.qavlen.commands.annotations.Permission
import de.quadrixyt.qavlen.commands.annotations.Range
import de.quadrixyt.qavlen.commands.annotations.Sender
import de.quadrixyt.qavlen.commands.annotations.Subcommand
import net.kyori.adventure.text.event.ClickEvent
import org.bukkit.OfflinePlayer
import org.bukkit.command.CommandSender
import org.bukkit.entity.Player

// only the everyday actions are commands, everything else is in /claim menu
@Command("claim", description = "command.claim")
@Permission("landclaim.use")
class ClaimCommand(private val context: ClaimContext) {
    private val messages = context.messages

    @Execute
    fun claim(@Sender player: Player) {
        claimChunk(player, ChunkKey.of(player.location), confirmed = false)
    }

    private fun claimChunk(player: Player, chunk: ChunkKey, confirmed: Boolean) {
        context.rules.check(player, chunk)?.let { throw CommandException(it) }
        val limits = context.limits.limits(player)
        val actor = Actor(player.uniqueId, player.name)
        context.replies.handle(player, context.claims.claim(actor, player.uniqueId, player.name, chunk, limits, confirmed)) { outcome ->
            when (outcome) {
                is ClaimOutcome.Done -> {
                    messages.send(player, outcome.key, outcome.placeholders)
                    outcome.report?.let { MergeReports.send(player, messages, it) }
                    context.showBorders(player)
                }
                is ClaimOutcome.Confirm -> {
                    messages.send(player, outcome.key, outcome.placeholders)
                    outcome.report?.let { MergeReports.send(player, messages, it) }
                    askToConfirm(player) { context.scheduler.entity(player, { claimChunk(player, chunk, confirmed = true) }) }
                }
            }
        }
    }

    private fun askToConfirm(player: Player, action: () -> Unit) {
        messages.send(player, "confirm.hint", "seconds" to context.config().claims.confirmationTimeout.seconds)
        context.confirmations.request(player.uniqueId, action)
    }

    @Subcommand("menu")
    fun menu(@Sender player: Player) {
        val land = context.lands.landAt(ChunkKey.of(player.location))
        if (land != null && (land.role(player.uniqueId) != LandRole.VISITOR || context.actions.isAdmin(player))) {
            context.menus.openMain(player, land.id)
        } else {
            context.menus.openList(player)
        }
    }

    @Subcommand("map")
    fun map(@Sender player: Player) {
        if (context.visualizer.toggle(player)) {
            messages.send(player, "map.particles-on", "seconds" to context.config().visualization.duration.seconds)
            messages.send(player, "map.particles-legend")
        } else {
            messages.send(player, "map.particles-off")
        }
    }

    @Subcommand("home")
    fun home(@Sender player: Player, @Optional land: LandName?) {
        val candidates = context.lands.landsOf(player.uniqueId) + context.lands.landsWithMember(player.uniqueId)
        if (candidates.isEmpty()) throw CommandException("list.empty")
        val target = when {
            land != null -> candidates.firstOrNull { it.name.equals(land.value, ignoreCase = true) }
                ?: throw CommandException("home.unknown", mapOf("land" to land.value))
            candidates.size == 1 -> candidates.first()
            else -> context.lands.landAt(ChunkKey.of(player.location))?.takeIf { it in candidates }
                ?: return chooseLand(player, candidates, "/claim home ")
        }
        context.teleports.teleport(player, target)
    }

    @Subcommand("visit")
    fun visit(@Sender player: Player, @Optional visit: VisitTarget?, @Optional land: LandName?) {
        val target = visit?.player ?: return context.menus.openVisits(player)
        val admin = context.actions.isAdmin(player)
        val open = context.lands.landsOf(target.uniqueId).filter {
            (admin || it.setting(LandSetting.PUBLIC_VISITS) || it.role(player.uniqueId) != LandRole.VISITOR) &&
                context.engine.mayEnter(player, it)
        }
        if (open.isEmpty()) throw CommandException("visit.none", mapOf("player" to (target.name ?: target.uniqueId)))
        val chosen = when {
            land != null -> open.firstOrNull { it.name.equals(land.value, ignoreCase = true) }
                ?: throw CommandException("home.unknown", mapOf("land" to land.value))
            open.size == 1 -> open.first()
            else -> return chooseLand(player, open, "/claim visit ${target.name} ")
        }
        context.teleports.teleport(player, chosen)
    }

    private fun chooseLand(player: Player, choices: List<Land>, command: String) {
        messages.send(player, "home.choose")
        choices.forEach {
            val line = messages.render(player, "home.choice", "land" to it.name, "size" to it.size)
            player.sendMessage(line.clickEvent(net.kyori.adventure.text.event.ClickEvent.runCommand(command + it.name)))
        }
    }

    @Subcommand("trust")
    fun trust(@Sender player: Player, target: OfflinePlayer, @Optional role: LandRole?) {
        val land = here(player)
        val chosen = role ?: LandRole.MEMBER
        context.replies.handle(player, context.actions.setMember(player, land.id, target.uniqueId, chosen)) {
            messages.send(
                player,
                "members.trusted",
                "player" to (target.name ?: target.uniqueId),
                "land" to it.name,
                "role" to chosen.name.lowercase(),
            )
            target.player?.let { online -> messages.send(online, "members.trusted-target", "land" to it.name, "owner" to player.name) }
        }
    }

    @Subcommand("untrust")
    fun untrust(@Sender player: Player, target: OfflinePlayer) {
        val land = here(player)
        context.replies.handle(player, context.actions.setMember(player, land.id, target.uniqueId, null)) {
            messages.send(player, "members.untrusted", "player" to (target.name ?: target.uniqueId), "land" to it.name)
        }
    }

    @Subcommand("inspect")
    fun inspect(@Sender player: Player) {
        messages.send(player, if (context.inspector.toggle(player)) "inspect.enabled" else "inspect.disabled")
    }

    @Subcommand("confirm")
    fun confirm(@Sender player: Player) {
        if (!context.confirmations.confirm(player.uniqueId)) throw CommandException("confirm.nothing")
    }

    @Subcommand("help")
    fun help(@Sender sender: CommandSender) {
        HelpPage.send(sender, messages)
    }

    @Subcommand("rollback")
    @Permission("landclaim.rollback")
    fun rollback(@Sender sender: CommandSender) {
        messages.send(sender, "rollback.usage")
    }

    @Subcommand("rollback preview")
    @Permission("landclaim.rollback")
    fun rollbackPreview(@Sender sender: CommandSender, @Greedy parameters: String) {
        context.rollback.preview(sender, parameters)
    }

    @Subcommand("rollback confirm")
    @Permission("landclaim.rollback")
    fun rollbackConfirm(@Sender sender: CommandSender) {
        context.rollback.confirm(sender)
    }

    @Subcommand("rollback undo")
    @Permission("landclaim.rollback")
    fun rollbackUndo(@Sender sender: CommandSender, @Arg("job") @Range(min = 1.0) job: Long) {
        context.rollback.undo(sender, job)
    }

    @Subcommand("admin")
    @Permission("landclaim.admin")
    fun admin(@Sender sender: CommandSender) {
        context.status(sender)
    }

    @Subcommand("admin bypass")
    @Permission("landclaim.admin")
    fun adminBypass(@Sender player: Player) {
        if (!player.hasPermission(context.config().admin.bypassPermission)) throw CommandException("land.no-permission")
        val enabled = context.engine.toggleBypass(player)
        messages.send(player, if (enabled) "admin.bypass-on" else "admin.bypass-off")
    }

    @Subcommand("admin reload")
    @Permission("landclaim.admin")
    fun adminReload(@Sender sender: CommandSender) {
        val error = context.reload()
        if (error == null) messages.send(sender, "admin.reloaded") else messages.send(sender, "admin.reload-failed", "error" to error)
    }

    @Subcommand("admin delete")
    @Permission("landclaim.admin")
    fun adminDelete(@Sender player: Player) {
        val land = here(player)
        messages.send(player, "unclaim.confirm-all", "land" to land.name, "size" to land.size)
        askToConfirm(player) {
            context.replies.handle(player, context.claims.delete(Actor(player.uniqueId, player.name), land.id, force = true)) {
                if (it is ClaimOutcome.Done) messages.send(player, it.key, it.placeholders)
            }
        }
    }

    @Subcommand("admin transfer")
    @Permission("landclaim.admin")
    fun adminTransfer(@Sender player: Player, target: OfflinePlayer) {
        val land = here(player)
        val actor = Actor(player.uniqueId, player.name)
        val name = target.name ?: target.uniqueId.toString()
        val limits = Limits(-1, -1, bypass = true)
        context.replies.handle(player, context.claims.transfer(actor, land.id, target.uniqueId, name, limits, force = true)) { outcome ->
            if (outcome is ClaimOutcome.Done) {
                messages.send(player, outcome.key, outcome.placeholders)
                outcome.report?.let { MergeReports.send(player, messages, it) }
            }
        }
    }

    private fun here(player: Player): Land = context.lands.landAt(ChunkKey.of(player.location)) ?: throw CommandException("land.none-here")
}
