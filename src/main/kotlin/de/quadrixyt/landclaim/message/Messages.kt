package de.quadrixyt.landclaim.message

import de.quadrixyt.qavlen.adventure.AdventureMessages
import net.kyori.adventure.audience.Audience
import net.kyori.adventure.text.Component
import org.bukkit.Bukkit
import org.bukkit.entity.Player
import java.util.Locale
import java.util.UUID

/** Thin wrapper around Qavlen's [AdventureMessages] with pair-based placeholders. */
class Messages(val adventure: AdventureMessages) {
    fun send(audience: Audience, key: String, vararg placeholders: Pair<String, Any?>) {
        adventure.send(audience, key, placeholders.toMap())
    }

    fun send(audience: Audience, key: String, placeholders: Map<String, Any?>) {
        adventure.send(audience, key, resolve(placeholders))
    }

    fun actionBar(player: Player, key: String, vararg placeholders: Pair<String, Any?>) {
        player.sendActionBar(adventure.render(adventure.locale(player), key, placeholders.toMap()))
    }

    fun render(audience: Audience, key: String, vararg placeholders: Pair<String, Any?>): Component =
        adventure.render(adventure.locale(audience), key, placeholders.toMap())

    fun render(locale: Locale, key: String, vararg placeholders: Pair<String, Any?>): Component =
        adventure.render(locale, key, placeholders.toMap())

    fun lines(locale: Locale, key: String, vararg placeholders: Pair<String, Any?>): List<Component> =
        adventure.renderLines(locale, key, placeholders.toMap())

    fun locale(audience: Audience): Locale = adventure.locale(audience)

    /** Replaces UUID values by player names, so services can return owners without resolving names themselves. */
    private fun resolve(placeholders: Map<String, Any?>): Map<String, Any?> =
        placeholders.mapValues { (_, value) -> if (value is UUID) name(value) else value }

    companion object {
        fun name(uuid: UUID?): String = uuid?.let { Bukkit.getOfflinePlayer(it).name ?: it.toString().substring(0, 8) } ?: "-"
    }
}
