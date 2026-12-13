package de.quadrixyt.landclaim.message

import de.quadrixyt.landclaim.claim.ClaimLimitService
import de.quadrixyt.landclaim.claim.LandService
import de.quadrixyt.landclaim.model.LandFlag
import de.quadrixyt.landclaim.model.LandPermission
import de.quadrixyt.landclaim.protection.ProtectionEngine
import me.clip.placeholderapi.expansion.PlaceholderExpansion
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer
import org.bukkit.OfflinePlayer
import org.bukkit.entity.Player
import org.bukkit.plugin.Plugin

/**
 * PlaceholderAPI expansion `%landclaim_<placeholder>%`. Only loaded when PlaceholderAPI is installed. Everything is read
 * from memory, so placeholders are cheap and safe to resolve on scoreboard or tab-list threads.
 *
 * At the player's position: `land`, `land_owner`, `land_role`, `land_size`, `land_members`, `in_land`, `in_own_land`,
 * `can_build`, `flag_<flag>` (e.g. `flag_pvp`). Player totals: `lands_owned`, `lands_limit`, `chunks_used`,
 * `chunks_limit`, `chunks_free`, `bypass`.
 */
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
