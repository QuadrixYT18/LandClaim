package de.quadrixyt.landclaim.command

import de.quadrixyt.landclaim.audit.AuditAction
import de.quadrixyt.landclaim.audit.AuditService
import de.quadrixyt.landclaim.claim.Actor
import de.quadrixyt.landclaim.claim.ClaimLimitService
import de.quadrixyt.landclaim.claim.ClaimOutcome
import de.quadrixyt.landclaim.claim.ClaimService
import de.quadrixyt.landclaim.claim.LandService
import de.quadrixyt.landclaim.claim.Limits
import de.quadrixyt.landclaim.claim.MergeReport
import de.quadrixyt.landclaim.config.LandClaimConfig
import de.quadrixyt.landclaim.gui.LandMenus
import de.quadrixyt.landclaim.message.Messages
import de.quadrixyt.landclaim.model.ChunkKey
import de.quadrixyt.landclaim.model.ChunkPos
import de.quadrixyt.landclaim.model.Land
import de.quadrixyt.landclaim.model.LandFlag
import de.quadrixyt.landclaim.model.LandPermission
import de.quadrixyt.landclaim.model.LandRole
import de.quadrixyt.landclaim.model.LandSetting
import de.quadrixyt.landclaim.permission.LandPermissionService
import de.quadrixyt.landclaim.protection.ProtectionEngine
import de.quadrixyt.landclaim.rollback.RollbackService
import de.quadrixyt.landclaim.storage.AuditQuery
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
import de.quadrixyt.qavlen.paper.PaperScheduler
import org.bukkit.OfflinePlayer
import org.bukkit.command.CommandSender
import org.bukkit.entity.Player
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** Everything the claim commands need, created once by the plugin. */
class ClaimContext(
    val lands: LandService,
    val claims: ClaimService,
    val limits: ClaimLimitService,
    val permissions: LandPermissionService,
    val actions: LandActions,
    val engine: ProtectionEngine,
    val menus: LandMenus,
    val map: ClaimMapRenderer,
    val audit: AuditService,
    val rollback: RollbackService,
    val confirmations: Confirmations,
    val messages: Messages,
    val replies: Replies,
    val scheduler: PaperScheduler,
    val config: () -> LandClaimConfig,
    val updates: UpdateService,
    /** Reloads configuration and messages; returns an error message or null. */
    val reload: () -> String?,
    /** Sends the plugin status. */
    val status: (CommandSender) -> Unit,
)

@Command("claim", aliases = ["land", "lands"], description = "command.claim")
@Permission("landclaim.use")
class ClaimCommand(private val context: ClaimContext) {
    private val messages = context.messages
    private val dates = DateTimeFormatter.ofPattern("dd.MM. HH:mm").withZone(ZoneId.systemDefault())

    @Execute
    fun claim(@Sender player: Player) {
        claimChunk(player, ChunkKey.of(player.location), confirmed = false)
    }

    private fun claimChunk(player: Player, chunk: ChunkKey, confirmed: Boolean) {
        val rules = context.config().worldRules(player.world.name)
        if (!rules.claimingEnabled) throw CommandException("claim.world-disabled")
        if (rules.spawnProtectionChunks > 0) {
            val spawn = player.world.spawnLocation
            if (kotlin.math.abs((spawn.blockX shr 4) - chunk.x) <= rules.spawnProtectionChunks &&
                kotlin.math.abs((spawn.blockZ shr 4) - chunk.z) <= rules.spawnProtectionChunks
            ) {
                throw CommandException("claim.spawn-protected")
            }
        }
        val limits = context.limits.limits(player)
        val actor = Actor(player.uniqueId, player.name)
        context.replies.handle(player, context.claims.claim(actor, player.uniqueId, player.name, chunk, limits, confirmed)) { outcome ->
            when (outcome) {
                is ClaimOutcome.Done -> {
                    messages.send(player, outcome.key, outcome.placeholders)
                    outcome.report?.let { report(player, it) }
                }
                is ClaimOutcome.Confirm -> {
                    messages.send(player, outcome.key, outcome.placeholders)
                    outcome.report?.let { report(player, it) }
                    messages.send(player, "confirm.hint", "seconds" to context.config().claims.confirmationTimeout.seconds)
                    context.confirmations.request(player.uniqueId) {
                        context.scheduler.entity(player, { claimChunk(player, chunk, confirmed = true) })
                    }
                }
            }
        }
    }

    private fun report(player: Player, report: MergeReport) {
        if (!report.hasDifferences) return
        messages.send(player, "merge.report-header", "primary" to report.primary.name, "merged" to report.merged.joinToString { it.name })
        if (report.differingFlags.isNotEmpty()) messages.send(player, "merge.report-flags", "flags" to report.differingFlags.joinToString { it.name })
        if (report.differingSettings.isNotEmpty()) messages.send(player, "merge.report-settings", "settings" to report.differingSettings.joinToString { it.name })
        if (report.differingRoles.isNotEmpty()) messages.send(player, "merge.report-roles", "roles" to report.differingRoles.joinToString { it.name })
        if (report.droppedMembers.isNotEmpty()) {
            messages.send(player, "merge.report-dropped", "players" to report.droppedMembers.keys.joinToString { Messages.name(it) })
        }
        if (report.roleConflicts.isNotEmpty()) {
            messages.send(player, "merge.report-conflicts", "players" to report.roleConflicts.joinToString { Messages.name(it) })
        }
        if (report.droppedMemberPermissions.isNotEmpty()) {
            messages.send(player, "merge.report-permissions", "players" to report.droppedMemberPermissions.joinToString { Messages.name(it) })
        }
    }

    @Subcommand("confirm")
    fun confirm(@Sender player: Player) {
        if (!context.confirmations.confirm(player.uniqueId)) throw CommandException("confirm.nothing")
    }

    @Subcommand("info")
    fun info(@Sender player: Player) {
        val land = here(player)
        val role = land.role(player.uniqueId)
        messages.send(
            player,
            "info.body",
            mapOf(
                "land" to land.name,
                "owner" to land.owner,
                "size" to land.size,
                "role" to messages.render(player, "names.role.${role.name}"),
                "created" to dates.format(land.createdAt),
                "anchor" to ChunkPos.format(land.anchor),
                "id" to land.id.toString(),
                "flags" to LandFlag.entries.filter { context.permissions.flag(land, it) }.joinToString(", ") { it.name.lowercase() }.ifEmpty { "-" },
            ),
        )
        if (role != LandRole.VISITOR || land.setting(LandSetting.PUBLIC_MEMBER_LIST) || context.actions.isAdmin(player)) {
            val members = land.members.entries.joinToString(", ") { "${Messages.name(it.key)} (${it.value.name.lowercase()})" }
            messages.send(player, "info.members", "members" to members.ifEmpty { "-" })
        }
    }

    @Subcommand("list")
    fun list(@Sender player: Player) {
        val owned = context.lands.landsOf(player.uniqueId)
        val member = context.lands.landsWithMember(player.uniqueId)
        if (owned.isEmpty() && member.isEmpty()) throw CommandException("list.empty")
        messages.send(player, "list.header", "count" to owned.size)
        owned.forEach { land ->
            messages.send(
                player,
                "list.entry",
                "land" to land.name,
                "size" to land.size,
                "world" to (player.server.getWorld(land.world)?.name ?: "?"),
                "x" to (ChunkPos.x(land.anchor) shl 4) + 8,
                "z" to (ChunkPos.z(land.anchor) shl 4) + 8,
            )
        }
        if (member.isNotEmpty()) messages.send(player, "list.member", "lands" to member.joinToString(", ") { it.name })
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
        context.map.render(player).forEach(player::sendMessage)
    }

    @Subcommand("rename")
    fun rename(@Sender player: Player, @Greedy name: String) {
        val land = here(player)
        context.replies.handle(player, context.actions.rename(player, land.id, name)) { messages.send(player, "rename.done", "land" to it.name) }
    }

    @Subcommand("trust")
    fun trust(@Sender player: Player, target: OfflinePlayer, @Optional role: LandRole?) {
        val land = here(player)
        val chosen = role ?: LandRole.MEMBER
        context.replies.handle(player, context.actions.setMember(player, land.id, target.uniqueId, chosen)) {
            messages.send(player, "members.trusted", "player" to (target.name ?: target.uniqueId), "land" to it.name, "role" to chosen.name.lowercase())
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

    @Subcommand("members")
    fun members(@Sender player: Player) {
        val land = here(player)
        if (land.role(player.uniqueId) == LandRole.VISITOR && !land.setting(LandSetting.PUBLIC_MEMBER_LIST) && !context.actions.isAdmin(player)) {
            throw CommandException("members.no-access")
        }
        context.menus.openMembers(player, land.id)
    }

    @Subcommand("roles")
    fun roles(@Sender player: Player) {
        val land = managed(player, LandPermission.MANAGE_MEMBERS)
        context.menus.openRoles(player, land.id)
    }

    @Subcommand("flags")
    fun flags(@Sender player: Player) {
        val land = managed(player, LandPermission.MANAGE_FLAGS)
        context.menus.openFlags(player, land.id)
    }

    @Subcommand("settings")
    fun settings(@Sender player: Player) {
        val land = managed(player, LandPermission.MANAGE_SETTINGS)
        context.menus.openSettings(player, land.id)
    }

    @Subcommand("transfer")
    fun transfer(@Sender player: Player, target: OfflinePlayer) {
        val land = here(player)
        if (land.owner != player.uniqueId) throw CommandException("transfer.not-owner")
        val name = target.name ?: target.uniqueId.toString()
        messages.send(player, "transfer.confirm", "land" to land.name, "player" to name)
        messages.send(player, "confirm.hint", "seconds" to context.config().claims.confirmationTimeout.seconds)
        context.confirmations.request(player.uniqueId) {
            context.limits.limits(target.uniqueId).whenComplete { limits, error ->
                if (error != null) return@whenComplete context.replies.failure(player, error)
                if (limits == null) return@whenComplete messages.send(player, "transfer.target-unknown-limits", "player" to name)
                context.replies.handle(player, context.claims.transfer(Actor(player.uniqueId, player.name), land.id, target.uniqueId, name, limits, force = false)) { outcome ->
                    if (outcome is ClaimOutcome.Done) {
                        messages.send(player, outcome.key, outcome.placeholders)
                        outcome.report?.let { report(player, it) }
                        target.player?.let { messages.send(it, "transfer.received", "land" to land.name, "player" to player.name) }
                    }
                }
            }
        }
    }

    @Subcommand("limits")
    fun limits(@Sender player: Player) {
        val limits = context.limits.limits(player)
        val usage = context.limits.usage(player.uniqueId)
        messages.send(
            player,
            "limits.body",
            "lands" to usage.lands,
            "land-limit" to limitText(player, limits.lands, limits),
            "chunks" to usage.chunks,
            "chunk-limit" to limitText(player, limits.chunks, limits),
        )
    }

    private fun limitText(player: Player, value: Int, limits: Limits): Any =
        if (limits.bypass || value < 0) messages.render(player, "limits.unlimited") else value

    @Subcommand("history")
    fun history(@Sender player: Player, @Optional @Range(min = 1.0, max = 1000.0) page: Int?) {
        val land = here(player)
        val admin = context.rollback.isAdmin(player)
        if (!admin && !context.permissions.has(land, player.uniqueId, LandPermission.MANAGE_SETTINGS)) throw CommandException("history.no-access")
        val number = page ?: 1
        val query = AuditQuery(land = land.id, limit = 10, offset = (number - 1) * 10)
        context.replies.handle(player, context.audit.query(query)) { entries ->
            if (entries.isEmpty()) return@handle messages.send(player, "history.empty")
            messages.send(player, "history.header", "land" to land.name, "page" to number)
            entries.forEach { entry ->
                val record = entry.record
                messages.send(
                    player,
                    "history.entry",
                    mapOf(
                        "id" to entry.id,
                        "time" to dates.format(record.time),
                        "actor" to record.actorName,
                        "action" to record.action.name.lowercase(),
                        "x" to record.x, "y" to record.y, "z" to record.z,
                        "details" to (record.details ?: blockChange(record.before, record.after, record.action) ?: ""),
                        "rolled-back" to if (entry.rolledBackBy != null) "✔" else "",
                    ),
                )
            }
        }
    }

    private fun blockChange(before: String?, after: String?, action: AuditAction): String? {
        if (!action.blockChange) return null
        fun short(data: String?) = data?.substringAfter("minecraft:")?.substringBefore('[') ?: "?"
        return "${short(before)} → ${short(after)}"
    }

    // ---- Rollback ------------------------------------------------------------------------------------------------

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

    @Subcommand("rollback discard")
    @Permission("landclaim.rollback")
    fun rollbackDiscard(@Sender sender: CommandSender) {
        context.rollback.discard(sender)
    }

    @Subcommand("rollback undo")
    @Permission("landclaim.rollback")
    fun rollbackUndo(@Sender sender: CommandSender, @Arg("job") @Range(min = 1.0) job: Long) {
        context.rollback.undo(sender, job)
    }

    @Subcommand("rollback cancel")
    @Permission("landclaim.rollback")
    fun rollbackCancel(@Sender sender: CommandSender, @Arg("job") @Range(min = 1.0) job: Long) {
        context.rollback.cancel(sender, job)
    }

    @Subcommand("rollback jobs")
    @Permission("landclaim.rollback")
    fun rollbackJobs(@Sender sender: CommandSender) {
        context.rollback.jobs(sender)
    }

    // ---- Administration ------------------------------------------------------------------------------------------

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

    @Subcommand("admin unclaim")
    @Permission("landclaim.admin")
    fun adminUnclaim(@Sender player: Player) {
        val chunk = ChunkKey.of(player.location)
        val future = context.claims.unclaim(Actor(player.uniqueId, player.name), chunk, Limits(-1, -1, bypass = true), force = true, confirmed = true)
        context.replies.handle(player, future) { if (it is ClaimOutcome.Done) messages.send(player, it.key, it.placeholders) }
    }

    @Subcommand("admin delete")
    @Permission("landclaim.admin")
    fun adminDelete(@Sender player: Player) {
        val land = here(player)
        messages.send(player, "unclaim.confirm-all", "land" to land.name, "size" to land.size)
        messages.send(player, "confirm.hint", "seconds" to context.config().claims.confirmationTimeout.seconds)
        context.confirmations.request(player.uniqueId) {
            context.replies.handle(player, context.claims.delete(Actor(player.uniqueId, player.name), land.id, force = true)) {
                if (it is ClaimOutcome.Done) messages.send(player, it.key, it.placeholders)
            }
        }
    }

    @Subcommand("admin transfer")
    @Permission("landclaim.admin")
    fun adminTransfer(@Sender player: Player, target: OfflinePlayer) {
        val land = here(player)
        val name = target.name ?: target.uniqueId.toString()
        val future = context.claims.transfer(Actor(player.uniqueId, player.name), land.id, target.uniqueId, name, Limits(-1, -1, bypass = true), force = true)
        context.replies.handle(player, future) { outcome ->
            if (outcome is ClaimOutcome.Done) {
                messages.send(player, outcome.key, outcome.placeholders)
                outcome.report?.let { report(player, it) }
            }
        }
    }

    @Subcommand("admin limits")
    @Permission("landclaim.admin")
    fun adminLimits(@Sender sender: CommandSender, target: OfflinePlayer) {
        val usage = context.limits.usage(target.uniqueId)
        context.replies.handle(sender, context.limits.limits(target.uniqueId)) { limits ->
            if (limits == null) return@handle messages.send(sender, "transfer.target-unknown-limits", "player" to (target.name ?: target.uniqueId))
            messages.send(
                sender,
                "admin.limits",
                "player" to (target.name ?: target.uniqueId),
                "lands" to usage.lands,
                "land-limit" to if (limits.lands < 0 || limits.bypass) "∞" else limits.lands,
                "chunks" to usage.chunks,
                "chunk-limit" to if (limits.chunks < 0 || limits.bypass) "∞" else limits.chunks,
            )
        }
    }

    @Subcommand("admin repair")
    @Permission("landclaim.admin")
    fun adminRepair(@Sender sender: CommandSender) {
        context.replies.handle(sender, context.claims.repair()) { messages.send(sender, "admin.repaired", "count" to it) }
    }

    @Subcommand("admin update")
    @Permission("landclaim.admin")
    fun adminUpdate(@Sender sender: CommandSender) {
        context.updates.check(sender)
    }

    // ---- Helpers -------------------------------------------------------------------------------------------------

    private fun here(player: Player): Land = context.lands.landAt(ChunkKey.of(player.location)) ?: throw CommandException("land.none-here")

    private fun managed(player: Player, permission: LandPermission): Land {
        val land = here(player)
        if (!context.actions.can(player, land, permission)) throw CommandException("land.no-permission")
        return land
    }
}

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
                is ClaimOutcome.Done -> context.messages.send(player, outcome.key, outcome.placeholders)
                is ClaimOutcome.Confirm -> {
                    context.messages.send(player, outcome.key, outcome.placeholders)
                    context.messages.send(player, "confirm.hint", "seconds" to context.config().claims.confirmationTimeout.seconds)
                    context.confirmations.request(player.uniqueId) { context.scheduler.entity(player, { run(player, chunk, confirmed = true) }) }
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
