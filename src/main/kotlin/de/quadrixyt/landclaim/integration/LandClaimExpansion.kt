package de.quadrixyt.landclaim.integration

import de.quadrixyt.landclaim.claim.LandService
import de.quadrixyt.landclaim.claim.limit.ClaimLimitService
import de.quadrixyt.landclaim.land.LandFlag
import de.quadrixyt.landclaim.land.LandPermission
import de.quadrixyt.landclaim.message.Messages
import de.quadrixyt.landclaim.protection.ProtectionEngine
import me.clip.placeholderapi.expansion.PlaceholderExpansion
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer
import org.bukkit.OfflinePlayer
import org.bukkit.entity.Player
import org.bukkit.plugin.Plugin

class LandClaimExpansion(
    private val plugin: Plugin,
    private val lands: LandService,
    private val limits: ClaimLimitService,
    private val engine: ProtectionEngine,
    private val messages: Messages,
) : PlaceholderExpansion() {
    override fun getIdentifier(): String = "landclaim"

    override fun getAuthor(): String = plugin.pluginMeta.authors.joinToString()

    override fun getVersion(): String = plugin.pluginMeta.version

    override fun persist(): Boolean = true

    override fun onRequest(player: OfflinePlayer?, params: String): String? {
        val key = params.lowercase()
        val uuid = player?.uniqueId ?: return ""
        when (key) {
            "lands_owned" -> return lands.landCount(uuid).toString()
            "chunks_used" -> return lands.chunkCount(uuid).toString()
        }
        val online = player.player ?: return ""
        when (key) {
            "lands_limit" -> return limit(online, limits.limits(online).lands, limits.limits(online).bypass)
            "chunks_limit" -> return limit(online, limits.limits(online).chunks, limits.limits(online).bypass)
            "chunks_free" -> {
                val limit = limits.limits(online)
                if (limit.bypass || limit.chunks < 0) return plain(online, "limits.unlimited")
                return (limit.chunks - lands.chunkCount(uuid)).coerceAtLeast(0).toString()
            }
            "bypass" -> return engine.isBypassing(online).toString()
        }
        val land = engine.landAt(online.location)
        return when {
            key == "land" -> land?.name ?: plain(online, "placeholders.wilderness")
            key == "land_owner" -> land?.let { Messages.name(it.owner) } ?: ""
            key == "land_role" -> land?.let { plain(online, "names.role.${it.role(uuid).name}") } ?: ""
            key == "land_size" -> land?.size?.toString() ?: "0"
            key == "land_members" -> land?.members?.size?.toString() ?: "0"
            key == "in_land" -> (land != null).toString()
            key == "in_own_land" -> (land?.owner == uuid).toString()
            key == "can_build" -> engine.canPlayer(online, land, LandPermission.BUILD).toString()
            key.startsWith("flag_") -> LandFlag.entries.firstOrNull { it.name.equals(key.removePrefix("flag_"), ignoreCase = true) }
                ?.let { engine.flag(land, it).toString() }
            else -> null
        }
    }

    private fun limit(player: Player, value: Int, bypass: Boolean): String =
        if (bypass || value < 0) plain(player, "limits.unlimited") else value.toString()

    private fun plain(player: Player, key: String): String =
        PlainTextComponentSerializer.plainText().serialize(messages.render(player, key))
}
