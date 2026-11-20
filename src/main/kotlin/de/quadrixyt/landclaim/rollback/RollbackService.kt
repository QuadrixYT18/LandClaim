package de.quadrixyt.landclaim.rollback

import de.quadrixyt.landclaim.audit.AuditAction
import de.quadrixyt.landclaim.audit.AuditRecord
import de.quadrixyt.landclaim.audit.AuditService
import de.quadrixyt.landclaim.claim.LandService
import de.quadrixyt.landclaim.config.LandClaimConfig
import de.quadrixyt.landclaim.message.Messages
import de.quadrixyt.landclaim.storage.JobKind
import de.quadrixyt.landclaim.storage.JobStatus
import de.quadrixyt.landclaim.storage.RollbackJob
import de.quadrixyt.landclaim.storage.RollbackRepository
import de.quadrixyt.qavlen.core.Durations
import de.quadrixyt.qavlen.paper.PaperScheduler
import io.papermc.paper.threadedregions.scheduler.ScheduledTask
import org.bukkit.Server
import org.bukkit.command.CommandSender
import org.bukkit.entity.Player
import java.time.Duration
import java.time.Instant
import java.util.concurrent.ConcurrentHashMap
import java.util.logging.Level
import java.util.logging.Logger

/**
 * Entry point for rollbacks: parses parameters, enforces scope permissions, shows previews, starts confirmed jobs,
 * plans undos, resumes interrupted jobs and applies the retention period.
 *
 * Parameters: `p:<player>` `t:<duration>` `r:<radius>` `land` `force`. Players without the admin rollback
 * permission can only roll back inside a land they own (the land they stand in).
 */
class RollbackService(
    private val server: Server,
    private val planner: RollbackPlanner,
    private val executor: RollbackExecutor,
    private val repository: RollbackRepository,
    private val audit: AuditService,
    private val lands: LandService,
    private val scheduler: PaperScheduler,
    private val messages: Messages,
    private val config: () -> LandClaimConfig,
    private val logger: Logger,
) {
    private val previews = ConcurrentHashMap<String, RollbackPlan>()
    private var purgeTask: ScheduledTask? = null

    fun start() {
        purgeTask = scheduler.asyncTimer(Duration.ofMinutes(10), Duration.ofHours(12)) { purge() }
        scheduler.async {
            try {
                repository.running().forEach { job ->
                    logger.info("Resuming rollback job #${job.id} (${job.kind})")
                    executor.start(job) { finished -> logger.info("Rollback job #${finished.id} finished: ${finished.status}") }
                }
            } catch (exception: RuntimeException) {
                logger.log(Level.SEVERE, "Could not resume rollback jobs", exception)
            }
        }
    }

    fun stop() {
        purgeTask?.cancel()
    }

    fun isAdmin(sender: CommandSender): Boolean = sender.hasPermission(config().admin.rollbackPermission)

    /** Parses [arguments] and sends a preview. Called on the sender's thread. */
    fun preview(sender: CommandSender, arguments: String) {
        val request = try {
            parse(sender, arguments)
        } catch (rejection: RollbackRejection) {
            messages.send(sender, rejection.key, rejection.placeholders)
            return
        }
        messages.send(sender, "rollback.planning")
        scheduler.supplyAsync { planner.plan(request) }.whenComplete { plan, error ->
            if (error != null) {
                logger.log(Level.WARNING, "Rollback planning failed", error)
                messages.send(sender, "rollback.failed", "error" to (error.cause?.message ?: error.message))
                return@whenComplete
            }
            showPreview(sender, plan)
        }
    }

    private fun showPreview(sender: CommandSender, plan: RollbackPlan) {
        if (plan.rows.isEmpty()) {
            messages.send(sender, "rollback.nothing", "conflicts" to plan.conflicts, "unrestorable" to plan.notRestorable)
            return
        }
        previews[key(sender)] = plan
        messages.send(
            sender,
            if (plan.undoOf != null) "rollback.preview-undo" else "rollback.preview",
            mapOf(
                "job" to plan.undoOf,
                "blocks" to plan.blockPositions,
                "containers" to plan.containerChanges,
                "entities" to plan.entityChanges,
                "partial" to plan.partial,
                "conflicts" to plan.conflicts,
                "unrestorable" to plan.notRestorable,
                "chunks" to plan.chunks,
                "timeout" to Durations.format(config().rollback.previewTimeout),
            ),
        )
        if (plan.truncated) messages.send(sender, "rollback.truncated", "max" to config().rollback.maxEntries)
    }

    /** Starts the previewed plan of [sender]. */
    fun confirm(sender: CommandSender) {
        val plan = previews.remove(key(sender))
        if (plan == null || plan.createdAt.plus(config().rollback.previewTimeout).isBefore(Instant.now())) {
            messages.send(sender, "rollback.no-preview")
            return
        }
        val creator = (sender as? Player)?.uniqueId
        scheduler.supplyAsync {
            if (plan.undoOf != null && repository.hasUndo(plan.undoOf)) throw RollbackRejection("rollback.already-undone")
            val kind = if (plan.undoOf != null) JobKind.UNDO else JobKind.ROLLBACK
            val id = repository.create(kind, creator, sender.name, plan.request.describe(), plan.undoOf, plan.rows)
            audit.record(
                AuditRecord(
                    time = Instant.now(),
                    actor = creator,
                    actorName = sender.name,
                    action = AuditAction.ROLLBACK,
                    world = plan.request.world,
                    x = plan.request.centerX,
                    y = plan.request.centerY,
                    z = plan.request.centerZ,
                    landId = plan.request.land,
                    details = "job #$id $kind ${plan.request.describe()} rows=${plan.rows.size}",
                ),
            )
            repository.job(id) ?: error("Job $id vanished")
        }.whenComplete { job, error ->
            if (error != null) {
                val rejection = error.cause as? RollbackRejection ?: error as? RollbackRejection
                if (rejection != null) {
                    messages.send(sender, rejection.key)
                } else {
                    logger.log(Level.WARNING, "Could not create rollback job", error)
                    messages.send(sender, "rollback.failed", "error" to (error.cause?.message ?: error.message))
                }
                return@whenComplete
            }
            messages.send(sender, "rollback.started", "job" to job.id, "total" to job.total)
            executor.start(job) { finished -> report(sender, finished) }
        }
    }

    private fun report(sender: CommandSender, job: RollbackJob) {
        val key = when {
            job.error != null && job.status == JobStatus.RUNNING -> "rollback.interrupted"
            job.status == JobStatus.CANCELLED -> "rollback.cancelled"
            else -> "rollback.finished"
        }
        val target = if (sender is Player && !sender.isOnline) server.consoleSender else sender
        messages.send(
            target,
            key,
            mapOf("job" to job.id, "applied" to job.applied, "skipped" to job.skipped, "failed" to job.failed, "error" to job.error),
        )
    }

    fun discard(sender: CommandSender) {
        messages.send(sender, if (previews.remove(key(sender)) != null) "rollback.discarded" else "rollback.no-preview")
    }

    /** Previews the undo of job [jobId]. */
    fun undo(sender: CommandSender, jobId: Long) {
        scheduler.supplyAsync {
            val job = repository.job(jobId) ?: throw RollbackRejection("rollback.unknown-job", mapOf("job" to jobId))
            checkJobAccess(sender, job)
            if (job.kind != JobKind.ROLLBACK) throw RollbackRejection("rollback.undo-not-possible", mapOf("job" to jobId))
            if (job.status == JobStatus.RUNNING) throw RollbackRejection("rollback.still-running", mapOf("job" to jobId))
            if (repository.hasUndo(jobId)) throw RollbackRejection("rollback.already-undone")
            planner.planUndo(job, RollbackRequest(null, null, job.createdAt, null))
        }.whenComplete { plan, error ->
            if (error != null) return@whenComplete handle(sender, error)
            showPreview(sender, plan)
        }
    }

    fun cancel(sender: CommandSender, jobId: Long) {
        scheduler.supplyAsync {
            val job = repository.job(jobId) ?: throw RollbackRejection("rollback.unknown-job", mapOf("job" to jobId))
            checkJobAccess(sender, job)
            executor.cancel(jobId)
        }.whenComplete { cancelled, error ->
            if (error != null) return@whenComplete handle(sender, error)
            messages.send(sender, if (cancelled) "rollback.cancelling" else "rollback.not-running", "job" to jobId)
        }
    }

    fun jobs(sender: CommandSender) {
        scheduler.supplyAsync { repository.recent(10) }.whenComplete { jobs, error ->
            if (error != null) return@whenComplete handle(sender, error)
            val visible = if (isAdmin(sender)) jobs else jobs.filter { it.creator == (sender as? Player)?.uniqueId }
            if (visible.isEmpty()) {
                messages.send(sender, "rollback.no-jobs")
                return@whenComplete
            }
            messages.send(sender, "rollback.jobs-header")
            visible.forEach { job ->
                messages.send(
                    sender,
                    "rollback.job-entry",
                    mapOf(
                        "job" to job.id, "kind" to job.kind.name, "status" to job.status.name, "creator" to job.creatorName,
                        "applied" to job.applied, "skipped" to job.skipped, "failed" to job.failed, "total" to job.total,
                        "parameters" to job.parameters,
                    ),
                )
            }
        }
    }

    private fun checkJobAccess(sender: CommandSender, job: RollbackJob) {
        if (!isAdmin(sender) && job.creator != (sender as? Player)?.uniqueId) throw RollbackRejection("rollback.no-access")
    }

    private fun handle(sender: CommandSender, error: Throwable) {
        val rejection = error.cause as? RollbackRejection ?: error as? RollbackRejection
        if (rejection != null) {
            messages.send(sender, rejection.key, rejection.placeholders)
        } else {
            logger.log(Level.WARNING, "Rollback command failed", error)
            messages.send(sender, "rollback.failed", "error" to (error.cause?.message ?: error.message))
        }
    }

    private fun parse(sender: CommandSender, arguments: String): RollbackRequest {
        val player = sender as? Player
        val admin = isAdmin(sender)
        var actor: org.bukkit.OfflinePlayer? = null
        var time: Duration = config().rollback.defaultTime
        var radius: Int? = null
        var landScope = false
        var force = false
        for (token in arguments.trim().split(' ').filter { it.isNotBlank() }) {
            val lower = token.lowercase()
            when {
                lower.startsWith("p:") -> actor = server.getOfflinePlayerIfCached(token.substring(2))
                    ?: throw RollbackRejection("player.unknown", mapOf("player" to token.substring(2)))
                lower.startsWith("t:") -> time = try {
                    Durations.parse(token.substring(2))
                } catch (exception: IllegalArgumentException) {
                    throw RollbackRejection("rollback.invalid-time", mapOf("input" to token.substring(2)))
                }
                lower.startsWith("r:") -> radius = token.substring(2).toIntOrNull()?.takeIf { it in 1..config().rollback.maxRadius }
                    ?: throw RollbackRejection("rollback.invalid-radius", mapOf("max" to config().rollback.maxRadius))
                lower == "land" -> landScope = true
                lower == "force" -> force = true
                else -> throw RollbackRejection("rollback.usage")
            }
        }
        if ((radius != null || landScope) && player == null) throw RollbackRejection("rollback.player-only")
        if (!admin) {
            if (player == null) throw RollbackRejection("rollback.no-access")
            landScope = true
        }
        val location = player?.location
        val land = if (landScope) {
            val here = lands.landAt(location!!.world.uid, location.blockX shr 4, location.blockZ shr 4) ?: throw RollbackRejection("land.none-here")
            if (!admin && here.owner != player.uniqueId) throw RollbackRejection("rollback.not-owner")
            here
        } else {
            null
        }
        if (actor == null && radius == null && land == null) throw RollbackRejection("rollback.scope-required")
        return RollbackRequest(
            actor = actor?.uniqueId,
            actorName = actor?.name,
            since = Instant.now().minus(time),
            world = if (radius != null || land != null) location?.world?.uid else null,
            centerX = location?.blockX ?: 0,
            centerY = location?.blockY ?: 0,
            centerZ = location?.blockZ ?: 0,
            radius = radius,
            land = land?.id,
            landName = land?.name,
            includeConflicts = force,
        )
    }

    private fun purge() {
        try {
            val before = Instant.now().minus(Duration.ofDays(config().rollback.jobRetentionDays.toLong()))
            var total = 0
            do {
                val removed = repository.purge(before)
                total += removed
            } while (removed > 0)
            if (total > 0) logger.info("Removed $total rollback jobs older than ${config().rollback.jobRetentionDays} days")
            val now = Instant.now()
            previews.entries.removeIf { it.value.createdAt.plus(config().rollback.previewTimeout).isBefore(now) }
        } catch (exception: RuntimeException) {
            logger.log(Level.WARNING, "Rollback retention cleanup failed", exception)
        }
    }

    private fun key(sender: CommandSender): String = (sender as? Player)?.uniqueId?.toString() ?: "console:${sender.name}"
}

class RollbackRejection(val key: String, val placeholders: Map<String, Any?> = emptyMap()) : RuntimeException(key, null, false, false)
