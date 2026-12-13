package de.quadrixyt.landclaim.command

import de.quadrixyt.landclaim.message.Messages
import net.kyori.adventure.text.event.ClickEvent
import net.kyori.adventure.text.event.HoverEvent
import org.bukkit.command.CommandSender

/**
 * The translated `/claim help` page. Each entry can be clicked to put the command into the chat; entries the sender
 * cannot use are left out.
 */
object HelpPage {
    private data class Entry(val usage: String, val key: String, val permission: String? = null, val admin: Boolean = false)

    private val sections = linkedMapOf(
        "claims" to listOf(
            Entry("/claim", "claim"),
            Entry("/claim auto", "auto"),
            Entry("/claim radius <1-10>", "radius"),
            Entry("/unclaim", "unclaim"),
            Entry("/unclaim all", "unclaim-all"),
            Entry("/claim map", "map"),
            Entry("/claim info", "info"),
            Entry("/claim list", "list"),
            Entry("/claim limits", "limits"),
        ),
        "lands" to listOf(
            Entry("/claim menu", "menu"),
            Entry("/claim select [land]", "select"),
            Entry("/claim rename <name>", "rename"),
            Entry("/claim home [land]", "home"),
            Entry("/claim sethome", "sethome"),
            Entry("/claim visit <player> [land]", "visit"),
            Entry("/claim transfer <player>", "transfer"),
        ),
        "members" to listOf(
            Entry("/claim trust <player> [MEMBER|MANAGER]", "trust"),
            Entry("/claim untrust <player>", "untrust"),
            Entry("/claim members", "members"),
            Entry("/claim roles", "roles"),
            Entry("/claim flags", "flags"),
            Entry("/claim settings", "settings"),
            Entry("/claim ban <player>", "ban"),
            Entry("/claim unban <player>", "unban"),
            Entry("/claim kick <player>", "kick"),
            Entry("/claim bans", "bans"),
        ),
        "history" to listOf(
            Entry("/claim history [page]", "history"),
            Entry("/claim inspect", "inspect"),
            Entry("/claim rollback preview <...>", "rollback", permission = "landclaim.rollback"),
        ),
        "admin" to listOf(Entry("/claim admin", "admin", permission = "landclaim.admin", admin = true)),
    )

    fun send(sender: CommandSender, messages: Messages, admin: Boolean) {
        messages.send(sender, "help.header")
        for ((section, entries) in sections) {
            val visible = entries.filter { (it.permission == null || sender.hasPermission(it.permission)) && (!it.admin || admin || sender.hasPermission("landclaim.admin")) }
            if (visible.isEmpty()) continue
            messages.send(sender, "help.section.$section")
            for (entry in visible) {
                val suggestion = entry.usage.substringBefore(" <").substringBefore(" [") + if (entry.usage.contains('<') || entry.usage.contains('[')) " " else ""
                val line = messages.render(
                    sender,
                    "help.entry",
                    "usage" to entry.usage,
                    "description" to messages.render(sender, "help.description.${entry.key}"),
                )
                sender.sendMessage(
                    line.clickEvent(ClickEvent.suggestCommand(suggestion))
                        .hoverEvent(HoverEvent.showText(messages.render(sender, "help.hover", "command" to suggestion.trim()))),
                )
            }
        }
    }
}
