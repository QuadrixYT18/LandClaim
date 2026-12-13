package de.quadrixyt.landclaim.command

import de.quadrixyt.landclaim.message.Messages
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.event.ClickEvent
import net.kyori.adventure.text.event.HoverEvent
import org.bukkit.command.CommandSender

object HelpPage {
    private data class Entry(val usage: String, val key: String, val permission: String? = null)

    private val overview = listOf(
        Entry("/claim", "claim"),
        Entry("/unclaim", "unclaim"),
        Entry("/claim map", "map"),
        Entry("/claim menu", "menu"),
        Entry("/claim info", "info"),
    )

    private val topics = mapOf(
        HelpTopic.CLAIMS to listOf(
            Entry("/claim", "claim"),
            Entry("/claim auto", "auto"),
            Entry("/claim radius <1-10>", "radius"),
            Entry("/unclaim", "unclaim"),
            Entry("/unclaim all", "unclaim-all"),
            Entry("/claim confirm", "confirm"),
            Entry("/claim cancel", "cancel"),
            Entry("/claim map", "map"),
            Entry("/claim list", "list"),
            Entry("/claim limits", "limits"),
        ),
        HelpTopic.LANDS to listOf(
            Entry("/claim menu", "menu"),
            Entry("/claim info", "info"),
            Entry("/claim select [land]", "select"),
            Entry("/claim rename <name>", "rename"),
            Entry("/claim home [land]", "home"),
            Entry("/claim sethome", "sethome"),
            Entry("/claim visit <player>", "visit"),
            Entry("/claim transfer <player>", "transfer"),
            Entry("/claim flags", "flags"),
            Entry("/claim settings", "settings"),
        ),
        HelpTopic.MEMBERS to listOf(
            Entry("/claim trust <player>", "trust"),
            Entry("/claim untrust <player>", "untrust"),
            Entry("/claim members", "members"),
            Entry("/claim roles", "roles"),
            Entry("/claim ban <player>", "ban"),
            Entry("/claim unban <player>", "unban"),
            Entry("/claim kick <player>", "kick"),
            Entry("/claim bans", "bans"),
        ),
        HelpTopic.HISTORY to listOf(
            Entry("/claim history", "history"),
            Entry("/claim inspect", "inspect"),
            Entry("/claim rollback preview [filter]", "rollback", permission = "landclaim.rollback"),
            Entry("/claim rollback confirm", "rollback-confirm", permission = "landclaim.rollback"),
            Entry("/claim rollback jobs", "rollback-jobs", permission = "landclaim.rollback"),
            Entry("/claim rollback undo <job>", "rollback-undo", permission = "landclaim.rollback"),
        ),
        HelpTopic.ADMIN to listOf(
            Entry("/claim admin", "admin"),
            Entry("/claim admin bypass", "admin-bypass"),
            Entry("/claim admin reload", "admin-reload"),
            Entry("/claim admin inactive", "admin-inactive"),
            Entry("/claim admin inactive clean", "admin-inactive-clean"),
            Entry("/claim admin unclaim", "admin-unclaim"),
            Entry("/claim admin delete", "admin-delete"),
            Entry("/claim admin transfer <player>", "admin-transfer"),
            Entry("/claim admin limits <player>", "admin-limits"),
            Entry("/claim admin repair", "admin-repair"),
            Entry("/claim admin update", "admin-update"),
        ),
    )

    fun send(sender: CommandSender, messages: Messages, topic: HelpTopic?) {
        if (topic != null && topic.permission != null && !sender.hasPermission(topic.permission)) {
            return send(sender, messages, null)
        }
        sender.sendMessage(Component.empty())
        if (topic == null) {
            messages.send(sender, "help.title")
            overview.forEach { line(sender, messages, it) }
        } else {
            messages.send(sender, "help.topic-title", "topic" to messages.render(sender, "help.topic.${topic.name.lowercase()}"))
            topics.getValue(topic).filter {
                it.permission == null || sender.hasPermission(it.permission)
            }.forEach { line(sender, messages, it) }
        }
        sender.sendMessage(Component.empty())
        sender.sendMessage(buttons(sender, messages, topic))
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

    private fun buttons(sender: CommandSender, messages: Messages, current: HelpTopic?): Component {
        val row = Component.text()
        row.append(messages.render(sender, "help.more"))
        HelpTopic.entries.filter { it.permission == null || sender.hasPermission(it.permission) }.forEach { topic ->
            val name = messages.render(sender, "help.topic.${topic.name.lowercase()}")
            val key = if (topic == current) "help.button-active" else "help.button"
            row.append(Component.space())
            row.append(
                messages.render(sender, key, "topic" to name)
                    .clickEvent(ClickEvent.runCommand("/claim help ${topic.name.lowercase()}"))
                    .hoverEvent(HoverEvent.showText(messages.render(sender, "help.button-hover", "topic" to name))),
            )
        }
        return row.build()
    }
}
