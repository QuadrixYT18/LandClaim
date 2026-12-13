package de.quadrixyt.landclaim.claim

import net.luckperms.api.LuckPerms
import org.bukkit.plugin.Plugin
import java.util.UUID
import java.util.concurrent.CompletableFuture

fun interface OfflinePermissionLookup {
    fun permissions(uuid: UUID): CompletableFuture<Map<String, Boolean>>
}

internal class LuckPermsLookup private constructor(private val api: LuckPerms) : OfflinePermissionLookup {
    override fun permissions(uuid: UUID): CompletableFuture<Map<String, Boolean>> =
        api.userManager.loadUser(uuid).thenApply { user -> user.cachedData.permissionData.permissionMap.mapKeys { it.key.lowercase() } }

    companion object {
        fun create(plugin: Plugin): OfflinePermissionLookup? =
            plugin.server.servicesManager.load(LuckPerms::class.java)?.let(::LuckPermsLookup)
    }
}
