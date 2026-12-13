package de.quadrixyt.landclaim.claim

import de.quadrixyt.landclaim.config.LandClaimConfig
import de.quadrixyt.landclaim.model.Land
import de.quadrixyt.qavlen.paper.PaperScheduler
import de.quadrixyt.qavlen.storage.Database
import io.papermc.paper.threadedregions.scheduler.ScheduledTask
import org.bukkit.entity.Player
import java.time.Duration
import java.time.Instant
import java.util.UUID
import java.util.concurrent.CompletableFuture
import java.util.logging.Level
import java.util.logging.Logger

/**
 * Releases lands whose owner (and, if configured, every member) has not been online for `inactivity.days`.
 *
 * Activity is stored in the database on join and quit, so it is correct across several servers. Players without any
 * record are never treated as inactive: the first check records them with the current time, which starts their clock.
 * Owners with the exempt permission keep their lands; for offline owners this needs LuckPerms.
 */
class InactivityService(
    private val database: Database,
    private val lands: LandService,
    private val claims: ClaimService,
    private val limits: ClaimLimitService,
    private val scheduler: PaperScheduler,
    private val config: () -> LandClaimConfig,
    private val logger: Logger,
) : AutoCloseable {
    private var task: ScheduledTask? = null

    data class Candidate(val land: Land, val lastSeen: Instant)

    fun start() {
        val settings = config().inactivity
        if (!settings.enabled) return
        task = scheduler.asyncTimer(Duration.ofMinutes(2), settings.checkInterval) {
            clean().whenComplete { removed, error ->
                when {
                    error != null -> logger.log(Level.WARNING, "Releasing inactive lands failed", error)
                    removed > 0 -> logger.info("Released $removed inactive lands")
                }
            }
        }
    }

    /** Records that [player] is online now. Non-blocking. */
    fun seen(player: Player) {
        if (!config().inactivity.enabled) return
        database.updateAsync(
            "INSERT INTO lc_players (player, name, last_seen) VALUES (?, ?, ?) ON DUPLICATE KEY UPDATE name = VALUES(name), last_seen = VALUES(last_seen)",
            player.uniqueId.toString(), player.name, System.currentTimeMillis(),
        ).exceptionally { error ->
            logger.log(Level.FINE, "Could not record activity of ${player.name}", error)
            0
        }
    }

    /** Lands that would be released now, oldest activity first. Runs the database work asynchronously. */
    fun candidates(): CompletableFuture<List<Candidate>> = scheduler.supplyAsync { findCandidates() }.thenCompose { found ->
        // Exempt owners are filtered with the permission lookup, which may itself be asynchronous (LuckPerms).
        val checks = found.map { candidate ->
            exempt(candidate.land.owner).thenApply { exempt -> candidate.takeUnless { exempt } }
        }
        CompletableFuture.allOf(*checks.toTypedArray()).thenApply { checks.mapNotNull { it.join() }.sortedBy { it.lastSeen } }
    }

    /** Releases every inactive land and returns how many were released. */
    fun clean(): CompletableFuture<Int> = candidates().thenCompose { candidates ->
        var chain = CompletableFuture.completedFuture(0)
        for (candidate in candidates) {
            chain = chain.thenCompose { count ->
                claims.delete(Actor.SYSTEM, candidate.land.id, force = true)
                    .handle { _, error ->
                        if (error != null) {
                            logger.log(Level.WARNING, "Could not release inactive land ${candidate.land.name}", error)
                            count
                        } else {
                            logger.info("Released land '${candidate.land.name}' of ${candidate.land.owner}: inactive since ${candidate.lastSeen}")
                            count + 1
                        }
                    }
            }
        }
        chain
    }

    private fun findCandidates(): List<Candidate> {
        val settings = config().inactivity
        val all = lands.all().toList()
        if (all.isEmpty()) return emptyList()
        val players = all.flatMap { land -> listOf(land.owner) + if (settings.countMembers) land.members.keys else emptySet() }.toSet()
        val seen = HashMap<UUID, Long>()
        players.chunked(500).forEach { batch ->
            database.query(
                "SELECT player, last_seen FROM lc_players WHERE player IN (${batch.joinToString(", ") { "?" }})",
                { row -> seen[UUID.fromString(row.getString("player"))] = row.getLong("last_seen") },
                *batch.map { it.toString() }.toTypedArray(),
            )
        }
        val now = System.currentTimeMillis()
        val unknown = players.filter { it !in seen }
        if (unknown.isNotEmpty()) {
            // Start the clock for players who were never recorded, e.g. right after installing this feature.
            database.batch(
                "INSERT IGNORE INTO lc_players (player, name, last_seen) VALUES (?, ?, ?)",
                unknown.map { listOf(it.toString(), "", now) },
            )
            unknown.forEach { seen[it] = now }
        }
        val threshold = now - Duration.ofDays(settings.days.toLong()).toMillis()
        return all.mapNotNull { land ->
            val people = listOf(land.owner) + if (settings.countMembers) land.members.keys else emptySet()
            val latest = people.maxOf { seen[it] ?: now }
            if (latest < threshold) Candidate(land, Instant.ofEpochMilli(latest)) else null
        }
    }

    private fun exempt(owner: UUID): CompletableFuture<Boolean> {
        val permission = config().inactivity.exemptPermission
        return limits.hasPermission(owner, permission).exceptionally { false }
    }

    override fun close() {
        task?.cancel()
    }
}
