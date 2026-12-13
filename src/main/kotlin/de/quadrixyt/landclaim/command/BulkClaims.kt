package de.quadrixyt.landclaim.command

import de.quadrixyt.landclaim.claim.Actor
import de.quadrixyt.landclaim.claim.ClaimLimitService
import de.quadrixyt.landclaim.claim.ClaimOutcome
import de.quadrixyt.landclaim.claim.ClaimService
import de.quadrixyt.landclaim.claim.LandRejection
import de.quadrixyt.landclaim.claim.LandService
import de.quadrixyt.landclaim.claim.Limits
import de.quadrixyt.landclaim.config.LandClaimConfig
import de.quadrixyt.landclaim.message.Messages
import de.quadrixyt.landclaim.model.ChunkKey
import org.bukkit.entity.Player
import org.bukkit.event.EventHandler
import org.bukkit.event.EventPriority
import org.bukkit.event.Listener
import org.bukkit.event.player.PlayerMoveEvent
import org.bukkit.event.player.PlayerQuitEvent
import java.util.UUID
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CompletionException
import java.util.concurrent.ConcurrentHashMap

class ClaimRules(private val config: () -> LandClaimConfig) {
    fun check(player: Player, chunk: ChunkKey): String? {
        val rules = config().worldRules(player.world.name)
        if (!rules.claimingEnabled) return "claim.world-disabled"
        if (rules.spawnProtectionChunks > 0) {
            val spawn = player.world.spawnLocation
            if (kotlin.math.abs((spawn.blockX shr 4) - chunk.x) <= rules.spawnProtectionChunks &&
                kotlin.math.abs((spawn.blockZ shr 4) - chunk.z) <= rules.spawnProtectionChunks
            ) {
                return "claim.spawn-protected"
            }
        }
        return null
    }
}

class BulkClaims(
    private val lands: LandService,
    private val claims: ClaimService,
    private val limits: ClaimLimitService,
    private val rules: ClaimRules,
    private val messages: Messages,
    private val replies: Replies,
    private val config: () -> LandClaimConfig,
) : Listener {
    private val auto = ConcurrentHashMap.newKeySet<UUID>()
    private val busy = ConcurrentHashMap.newKeySet<UUID>()

    fun toggleAuto(player: Player): Boolean {
        if (auto.remove(player.uniqueId)) return false
        auto += player.uniqueId
        autoClaim(player, ChunkKey.of(player.location))
        return true
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    fun onMove(event: PlayerMoveEvent) {
        val player = event.player
        if (player.uniqueId !in auto) return
        val from = event.from
        val to = event.to
        if (from.blockX shr 4 == to.blockX shr 4 && from.blockZ shr 4 == to.blockZ shr 4 && from.world == to.world) return
        autoClaim(player, ChunkKey.of(to))
    }

    @EventHandler
    fun onQuit(event: PlayerQuitEvent) {
        auto.remove(event.player.uniqueId)
        busy.remove(event.player.uniqueId)
    }

    private fun autoClaim(player: Player, chunk: ChunkKey) {
        if (lands.landAt(chunk) != null || !busy.add(player.uniqueId)) return
        rules.check(player, chunk)?.let { key ->
            busy.remove(player.uniqueId)
            return messages.actionBar(player, key)
        }
        val future = claims.claim(
            Actor(player.uniqueId, player.name),
            player.uniqueId,
            player.name,
            chunk,
            limits.limits(player),
            confirmed = false,
        )
        future.whenComplete { outcome, error ->
            busy.remove(player.uniqueId)
            when {
                error != null -> {
                    val rejection = (error as? CompletionException)?.cause as? LandRejection ?: error as? LandRejection
                    if (rejection != null && rejection.key.startsWith("limit.")) {
                        auto.remove(player.uniqueId)
                        messages.send(player, rejection.key, rejection.placeholders)
                        messages.send(player, "auto.stopped")
                    } else if (rejection == null) {
                        replies.failure(player, error)
                    }
                }
                outcome is ClaimOutcome.Done -> messages.actionBar(
                    player,
                    "auto.claimed",
                    "x" to chunk.x,
                    "z" to chunk.z,
                    "land" to (outcome.land?.name ?: ""),
                )
                outcome is ClaimOutcome.Confirm -> messages.send(player, "auto.needs-confirm", "x" to chunk.x, "z" to chunk.z)
            }
        }
    }

    data class Summary(
        var claimed: Int = 0,
        var owned: Int = 0,
        var foreign: Int = 0,
        var stopped: String? = null,
        var overLimit: Int = 0,
        var limit: Int = 0,
    )

    fun radius(player: Player, radius: Int, onStart: (Int) -> Unit): CompletableFuture<Summary> {
        val center = ChunkKey.of(player.location)
        rules.check(player, center)?.let { return CompletableFuture.failedFuture(LandRejection(it)) }
        val square = (-radius..radius).flatMap { dx ->
            (-radius..radius).map { dz -> ChunkKey(center.world, center.x + dx, center.z + dz) }
        }
            .filter { rules.check(player, it) == null }
            .sortedBy { (it.x - center.x) * (it.x - center.x) + (it.z - center.z) * (it.z - center.z) }
        val playerLimits = limits.limits(player)
        val used = lands.chunkCount(player.uniqueId)
        val free = square.filter { lands.landAt(it) == null }
        val room = if (playerLimits.bypass || playerLimits.chunks < 0) free.size else (playerLimits.chunks - used).coerceAtLeast(0)
        if (free.isNotEmpty() && room == 0) {
            return CompletableFuture.failedFuture(
                LandRejection("limit.chunks-reached", mapOf("used" to used, "limit" to playerLimits.chunks)),
            )
        }
        val allowed = free.take(room).toSet()
        val summary = Summary(overLimit = free.size - allowed.size, limit = playerLimits.chunks)
        val chunks = square.filter { lands.landAt(it) != null || it in allowed }
        if (allowed.isNotEmpty()) onStart(allowed.size)
        return next(player, chunks, 0, playerLimits, summary)
    }

    private fun next(
        player: Player,
        chunks: List<ChunkKey>,
        index: Int,
        playerLimits: Limits,
        summary: Summary,
    ): CompletableFuture<Summary> {
        if (index >= chunks.size || summary.stopped != null) return CompletableFuture.completedFuture(summary)
        val chunk = chunks[index]
        val existing = lands.landAt(chunk)
        if (existing != null) {
            if (existing.owner == player.uniqueId) summary.owned++ else summary.foreign++
            return next(player, chunks, index + 1, playerLimits, summary)
        }
        return claims.claim(Actor(player.uniqueId, player.name), player.uniqueId, player.name, chunk, playerLimits, confirmed = true)
            .handle { outcome, error ->
                when {
                    error == null && outcome is ClaimOutcome.Done -> summary.claimed++
                    else -> {
                        val rejection = (error as? CompletionException)?.cause as? LandRejection ?: error as? LandRejection
                        when {
                            rejection?.key == "claim.already-claimed" -> summary.foreign++
                            rejection?.key == "claim.already-own" -> summary.owned++
                            rejection != null -> summary.stopped = rejection.key
                            else -> summary.stopped = "error.database"
                        }
                    }
                }
                summary
            }
            .thenCompose { next(player, chunks, index + 1, playerLimits, it) }
    }
}
