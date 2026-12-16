package de.quadrixyt.landclaim.command

import de.quadrixyt.landclaim.message.Messages
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.event.ClickEvent
import net.kyori.adventure.text.event.HoverEvent
import org.bukkit.command.CommandSender

object HelpPage {
    private data class Entry(val usage: String, val key: String, val permission: String? = null)

    private val entries = listOf(
        Entry("/claim", "claim"),
        Entry("/unclaim [all]", "unclaim"),
        Entry("/claim menu", "menu"),
        Entry("/claim map", "map"),
        Entry("/claim home [land]", "home"),
        Entry("/claim visit [player]", "visit"),
        Entry("/claim trust <player> [role]", "trust"),
        Entry("/claim untrust <player>", "untrust"),
        Entry("/claim inspect", "inspect"),
        Entry("/claim rollback", "rollback", permission = "landclaim.rollback"),
        Entry("/claim admin bypass", "admin-bypass", permission = "landclaim.admin"),
        Entry("/claim admin reload", "admin-reload", permission = "landclaim.admin"),
        Entry("/claim admin delete", "admin-delete", permission = "landclaim.admin"),
        Entry("/claim admin transfer <player>", "admin-transfer", permission = "landclaim.admin"),
    )

    fun send(sender: CommandSender, messages: Messages) {
        sender.sendMessage(Component.empty())
        messages.send(sender, "help.title")
        entries.filter { it.permission == null || sender.hasPermission(it.permission) }.forEach { line(sender, messages, it) }
        sender.sendMessage(Component.empty())
    }

    private fun line(sender: CommandSender, messages: Messages, entry: Entry) {
        val hasArguments = '<' in entry.usage || '[' in entry.usage
        val suggestion = entry.usage.substringBefore(" <").substringBefore(" [") + if (hasArguments) " " else ""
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
