package de.quadrixyt.landclaim.claim

import de.quadrixyt.landclaim.config.LandClaimConfig
import org.bukkit.entity.Player
import org.bukkit.plugin.Plugin
import java.util.UUID
import java.util.concurrent.CompletableFuture
import java.util.logging.Level

data class Limits(val lands: Int, val chunks: Int, val bypass: Boolean = false) {
    fun allowsLands(count: Int): Boolean = bypass || lands < 0 || count <= lands

    fun allowsChunks(count: Int): Boolean = bypass || chunks < 0 || count <= chunks

    companion object {
        const val UNLIMITED = -1
    }
}

data class Usage(val lands: Int, val chunks: Int)

class ClaimLimitService(
    private val plugin: Plugin,
    private val lands: LandService,
    private val config: () -> LandClaimConfig,
) {
    private val offlineLookup: OfflinePermissionLookup? by lazy {
        if (plugin.server.pluginManager.getPlugin("LuckPerms") == null) {
            null
        } else {
            try {
                LuckPermsLookup.create(plugin)
            } catch (exception: LinkageError) {
                plugin.logger.log(Level.WARNING, "LuckPerms API not available", exception)
                null
            }
        }
    }

    fun limits(player: Player): Limits {
        val granted = player.effectivePermissions.filter { it.value }.map { it.permission.lowercase() }
        val bypass = player.hasPermission(config().admin.limitBypassPermission)
        return Limits(
            lands = resolve(LANDS, granted, player::hasPermission, config().limits.defaultLands),
            chunks = resolve(CHUNKS, granted, player::hasPermission, config().limits.defaultChunks),
            bypass = bypass,
        )
    }

    fun limits(uuid: UUID): CompletableFuture<Limits?> {
        plugin.server.getPlayer(uuid)?.let { return CompletableFuture.completedFuture(limits(it)) }
        val lookup =
            offlineLookup?.takeIf { config().limits.useLuckPermsForOfflinePlayers } ?: return CompletableFuture.completedFuture(null)
        return lookup.permissions(uuid).thenApply { map ->
            val granted = map.filterValues { it }.keys.map { it.lowercase() }
            val check = { node: String -> map[node.lowercase()] == true }
            Limits(
                lands = resolve(LANDS, granted, check, config().limits.defaultLands),
                chunks = resolve(CHUNKS, granted, check, config().limits.defaultChunks),
                bypass = check(config().admin.limitBypassPermission),
            )
        }
    }

    fun hasPermission(uuid: UUID, permission: String): CompletableFuture<Boolean> {
        plugin.server.getPlayer(uuid)?.let { return CompletableFuture.completedFuture(it.hasPermission(permission)) }
        val lookup = offlineLookup ?: return CompletableFuture.completedFuture(false)
        return lookup.permissions(uuid).thenApply { it[permission.lowercase()] == true }
    }

    fun usage(owner: UUID): Usage = Usage(lands.landCount(owner), lands.chunkCount(owner))

    private fun resolve(prefix: String, granted: List<String>, has: (String) -> Boolean, fallback: Int): Int {
        if (has(prefix + "unlimited")) return Limits.UNLIMITED
        var best: Int? = null
        for (node in granted) {
            if (!node.startsWith(prefix)) continue
            val suffix = node.substring(prefix.length)
            if (suffix == "unlimited") return Limits.UNLIMITED
            val value = suffix.toIntOrNull()?.takeIf { it >= 0 } ?: continue
            if (best == null || value > best) best = value
        }
        return best ?: fallback
    }

    companion object {
        const val LANDS = "landclaim.limit.lands."
        const val CHUNKS = "landclaim.limit.chunks."
    }
}
