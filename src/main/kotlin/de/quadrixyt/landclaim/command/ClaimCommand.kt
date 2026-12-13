package de.quadrixyt.landclaim.command

import de.quadrixyt.landclaim.audit.AuditAction
import de.quadrixyt.landclaim.audit.AuditService
import de.quadrixyt.landclaim.claim.Actor
import de.quadrixyt.landclaim.claim.ClaimLimitService
import de.quadrixyt.landclaim.claim.ClaimOutcome
import de.quadrixyt.landclaim.claim.ClaimService
import de.quadrixyt.landclaim.claim.InactivityService
import de.quadrixyt.landclaim.claim.LandService
import de.quadrixyt.landclaim.claim.Limits
import de.quadrixyt.landclaim.claim.MergeReport
import de.quadrixyt.landclaim.config.LandClaimConfig
import de.quadrixyt.landclaim.gui.ClaimVisualizer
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
import de.quadrixyt.qavlen.paper.SafeTeleport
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
    val visualizer: ClaimVisualizer,
    val rules: ClaimRules,
    val bulk: BulkClaims,
    val teleports: Teleports,
    val inspector: Inspector,
    val selections: Selections,
    val inactivity: InactivityService,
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
        context.rules.check(player, chunk)?.let { throw CommandException(it) }
        val limits = context.limits.limits(player)
        val actor = Actor(player.uniqueId, player.name)
        context.replies.handle(player, context.claims.claim(actor, player.uniqueId, player.name, chunk, limits, confirmed)) { outcome ->
            when (outcome) {
                is ClaimOutcome.Done -> {
                    messages.send(player, outcome.key, outcome.placeholders)
                    outcome.report?.let { report(player, it) }
                    showBorders(context, player)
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

    @Subcommand("cancel")
    fun cancel(@Sender player: Player) {
        messages.send(player, if (context.confirmations.cancel(player.uniqueId)) "confirm.cancelled" else "confirm.nothing")
    }

    @Subcommand("help")
    fun help(@Sender sender: CommandSender) {
        HelpPage.send(sender, messages, context.rollback.isAdmin(sender))
    }

    // ---- Bulk claims ---------------------------------------------------------------------------------------------

    @Subcommand("inspect")
    fun inspect(@Sender player: Player) {
        messages.send(player, if (context.inspector.toggle(player)) "inspect.enabled" else "inspect.disabled")
    }

    @Subcommand("auto")
    fun auto(@Sender player: Player) {
        messages.send(player, if (context.bulk.toggleAuto(player)) "auto.enabled" else "auto.disabled")
    }

    @Subcommand("radius")
    fun radius(@Sender player: Player, @Range(min = 1.0, max = 10.0) radius: Int) {
        val max = context.config().bulkClaims.maxRadius
        if (radius > max) throw CommandException("radius.too-large", mapOf("max" to max))
        val size = radius * 2 + 1
        val future = context.bulk.radius(player, radius) { count -> messages.send(player, "radius.started", "size" to size, "count" to count) }
        context.replies.handle(player, future) { summary ->
            messages.send(player, "radius.done", "claimed" to summary.claimed, "owned" to summary.owned, "foreign" to summary.foreign)
            if (summary.overLimit > 0) messages.send(player, "radius.over-limit", "count" to summary.overLimit, "limit" to summary.limit)
            summary.stopped?.let { messages.send(player, "radius.stopped", "reason" to messages.render(player, it)) }
            if (summary.claimed > 0) showBorders(context, player)
        }
    }

    // ---- Homes and visits ----------------------------------------------------------------------------------------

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

    @Subcommand("sethome")
    fun setHome(@Sender player: Player) {
        val land = here(player)
        context.replies.handle(player, context.actions.setHome(player, land.id, player.location)) {
            messages.send(player, "home.set", "land" to it.name)
        }
    }

    @Subcommand("visit")
    fun visit(@Sender player: Player, target: OfflinePlayer, @Optional land: LandName?) {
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

    // ---- Bans ----------------------------------------------------------------------------------------------------

    @Subcommand("ban")
    fun ban(@Sender player: Player, target: OfflinePlayer) {
        val land = target(player)
        context.replies.handle(player, context.actions.setBan(player, land.id, target.uniqueId, banned = true)) { updated ->
            messages.send(player, "bans.banned", "player" to (target.name ?: target.uniqueId), "land" to updated.name)
            target.player?.let { online -> context.scheduler.entity(online, { eject(online, updated, "bans.you-were-banned") }) }
        }
    }

    @Subcommand("unban")
    fun unban(@Sender player: Player, target: OfflinePlayer) {
        val land = target(player)
        context.replies.handle(player, context.actions.setBan(player, land.id, target.uniqueId, banned = false)) { updated ->
            messages.send(player, "bans.unbanned", "player" to (target.name ?: target.uniqueId), "land" to updated.name)
        }
    }

    @Subcommand("kick")
    fun kick(@Sender player: Player, target: Player) {
        val land = here(player)
        if (!context.actions.can(player, land, LandPermission.MANAGE_MEMBERS)) throw CommandException("bans.no-permission")
        if (target == player || land.role(target.uniqueId) != LandRole.VISITOR) throw CommandException("kick.not-visitor")
        if (context.engine.isBypassing(target) || target.hasPermission(context.config().admin.managePermission)) throw CommandException("kick.protected")
        if (context.lands.landAt(ChunkKey.of(target.location))?.id != land.id) throw CommandException("kick.not-inside", mapOf("player" to target.name))
        context.scheduler.entity(target, { eject(target, land, "kick.you-were-kicked") })
        messages.send(player, "kick.done", "player" to target.name, "land" to land.name)
    }

    @Subcommand("bans")
    fun bans(@Sender player: Player) {
        val land = target(player)
        if (!context.actions.can(player, land, LandPermission.MANAGE_MEMBERS)) throw CommandException("bans.no-permission")
        if (land.bans.isEmpty()) throw CommandException("bans.empty")
        messages.send(player, "bans.header", "land" to land.name)
        land.bans.forEach { messages.send(player, "bans.entry", "player" to Messages.name(it)) }
    }

    /** Moves [target] out of [land] to the world spawn if it is inside. Runs on the target's thread. */
    private fun eject(target: Player, land: Land, key: String) {
        if (!target.isOnline || context.lands.landAt(ChunkKey.of(target.location))?.id != land.id) return
        SafeTeleport.teleport(target, target.world.spawnLocation)
        messages.send(target, key, "land" to land.name)
    }

    @Subcommand("info")
    fun info(@Sender player: Player) {
        val land = target(player)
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

    @Subcommand("select")
    fun select(@Sender player: Player, @Optional land: LandName?) {
        if (land == null) {
            context.selections.clear(player)
            return messages.send(player, "select.cleared")
        }
        val matches = context.selections.find(player, land.value, context.actions.isAdmin(player))
        when {
            matches.isEmpty() -> throw CommandException("home.unknown", mapOf("land" to land.value))
            matches.size > 1 -> throw CommandException(
                "select.ambiguous",
                mapOf("land" to land.value, "owners" to matches.joinToString { Messages.name(it.owner) }),
            )
        }
        val chosen = matches.first()
        context.selections.select(player, chosen)
        messages.send(player, "select.selected", "land" to chosen.name)
    }

    @Subcommand("menu")
    fun menu(@Sender player: Player) {
        val land = context.selections.selected(player) ?: context.lands.landAt(ChunkKey.of(player.location))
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

    @Subcommand("rename")
    fun rename(@Sender player: Player, @Greedy name: String) {
        val land = target(player)
        context.replies.handle(player, context.actions.rename(player, land.id, name)) { messages.send(player, "rename.done", "land" to it.name) }
    }

    @Subcommand("trust")
    fun trust(@Sender player: Player, target: OfflinePlayer, @Optional role: LandRole?) {
        val land = target(player)
        val chosen = role ?: LandRole.MEMBER
        context.replies.handle(player, context.actions.setMember(player, land.id, target.uniqueId, chosen)) {
            messages.send(player, "members.trusted", "player" to (target.name ?: target.uniqueId), "land" to it.name, "role" to chosen.name.lowercase())
            target.player?.let { online -> messages.send(online, "members.trusted-target", "land" to it.name, "owner" to player.name) }
        }
    }

    @Subcommand("untrust")
    fun untrust(@Sender player: Player, target: OfflinePlayer) {
        val land = target(player)
        context.replies.handle(player, context.actions.setMember(player, land.id, target.uniqueId, null)) {
            messages.send(player, "members.untrusted", "player" to (target.name ?: target.uniqueId), "land" to it.name)
        }
    }

    @Subcommand("members")
    fun members(@Sender player: Player) {
        val land = target(player)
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
        val land = target(player)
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
        val land = target(player)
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
        val land = target(player)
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
        val land = target(player)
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

    @Subcommand("admin inactive")
    @Permission("landclaim.admin")
    fun adminInactive(@Sender sender: CommandSender) {
        val settings = context.config().inactivity
        context.replies.handle(sender, context.inactivity.candidates()) { candidates ->
            if (candidates.isEmpty()) return@handle messages.send(sender, "inactive.none", "days" to settings.days)
            messages.send(sender, "inactive.header", "count" to candidates.size, "days" to settings.days)
            candidates.take(20).forEach {
                messages.send(
                    sender,
                    "inactive.entry",
                    "land" to it.land.name,
                    "owner" to Messages.name(it.land.owner),
                    "size" to it.land.size,
                    "since" to dates.format(it.lastSeen),
                )
            }
            messages.send(sender, if (settings.enabled) "inactive.auto" else "inactive.manual")
        }
    }

    @Subcommand("admin inactive clean")
    @Permission("landclaim.admin")
    fun adminInactiveClean(@Sender sender: CommandSender) {
        context.replies.handle(sender, context.inactivity.clean()) { messages.send(sender, "inactive.cleaned", "count" to it) }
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

    /** The selected land (/claim select) if one is set, otherwise the land the player stands in. */
    private fun target(player: Player): Land =
        context.selections.selected(player) ?: context.lands.landAt(ChunkKey.of(player.location)) ?: throw CommandException("land.none-here")

    private fun managed(player: Player, permission: LandPermission): Land {
        val land = target(player)
        if (!context.actions.can(player, land, permission)) throw CommandException("land.no-permission")
        return land
    }
}

/** Briefly shows the particle borders after a claim change, unless the player already watches them. */
internal fun showBorders(context: ClaimContext, player: Player) {
    val settings = context.config().visualization
    if (!settings.showAfterClaim || context.visualizer.isShowing(player)) return
    context.scheduler.entity(player, { context.visualizer.show(player, settings.afterClaimDuration) })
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
                is ClaimOutcome.Done -> {
                    context.messages.send(player, outcome.key, outcome.placeholders)
                    showBorders(context, player)
                }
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
