package de.quadrixyt.landclaim.menu

import de.quadrixyt.qavlen.menu.MenuButton
import de.quadrixyt.qavlen.paper.ItemBuilder
import org.bukkit.Material
import org.bukkit.Sound
import org.bukkit.entity.Player

class LandListMenu(private val context: MenuContext, private val menus: LandMenus) {
    fun open(player: Player, page: Int = 0) {
        val messages = context.messages
        val items = context.items
        val locale = messages.locale(player)
        val entries = context.lands.landsOf(player.uniqueId) + context.lands.landsWithMember(player.uniqueId)
        val sheet = context.sheet(locale, messages.render(locale, "gui.list.title"), 6, Material.LIME_STAINED_GLASS_PANE)
        sheet.paged(entries, page, { open(player, it) }) { land ->
            val icon = ItemBuilder.of(if (land.owner == player.uniqueId) Material.GRASS_BLOCK else Material.OAK_SAPLING)
                .name(messages.render(locale, "gui.list.entry", "land" to land.name))
                .lore(messages.lines(locale, "gui.list.entry-lore", *items.info(land, player)))
                .build()
            icon to { click: MenuClick ->
                if (click.button == MenuButton.RIGHT) {
                    context.close(click.player)
                    context.teleports.teleport(click.player, land)
                } else {
                    menus.openMain(click.player, land.id)
                }
            }
        }
        if (entries.isEmpty()) sheet.set(22, items.icon(locale, Material.COBWEB, "gui.list.empty", "gui.list.empty-lore"))
        addClaimTools(sheet, player)
        sheet.button(49, items.icon(locale, Material.COMPASS, "gui.main.visit", "gui.main.visit-lore")) { menus.openVisits(it.player) }
        sheet.button(53, items.icon(locale, Material.BARRIER, "gui.close", null), Sound.BLOCK_WOODEN_TRAPDOOR_CLOSE) {
            context.close(it.player)
        }
        sheet.open(player)
    }

    // limits, claiming while walking and claiming a square around the player
    private fun addClaimTools(sheet: MenuSheet, player: Player) {
        val messages = context.messages
        val items = context.items
        val locale = sheet.locale
        val limits = context.limits.limits(player)
        val usage = context.limits.usage(player.uniqueId)
        fun limit(value: Int): Any = if (limits.bypass || value < 0) messages.render(locale, "limits.unlimited") else value
        sheet.set(
            4,
            items.icon(
                locale,
                Material.PAPER,
                "gui.list.limits",
                "gui.list.limits-lore",
                "lands" to usage.lands,
                "land-limit" to limit(limits.lands),
                "chunks" to usage.chunks,
                "chunk-limit" to limit(limits.chunks),
            ),
        )
        sheet.button(47, items.icon(locale, Material.LEATHER_BOOTS, "gui.list.auto", "gui.list.auto-lore")) { click ->
            context.close(click.player)
            messages.send(click.player, if (context.bulk.toggleAuto(click.player)) "auto.enabled" else "auto.disabled")
        }
        val max = context.config().bulkClaims.maxRadius
        sheet.button(51, items.icon(locale, Material.MAP, "gui.list.radius", "gui.list.radius-lore")) { click ->
            context.close(click.player)
            claimRadius(click.player, if (click.button == MenuButton.RIGHT) minOf(2, max) else 1)
        }
    }

    private fun claimRadius(player: Player, radius: Int) {
        val messages = context.messages
        val future = context.bulk.radius(player, radius) { count ->
            messages.send(player, "radius.started", "size" to radius * 2 + 1, "count" to count)
        }
        context.replies.handle(player, future) { summary ->
            messages.send(player, "radius.done", "claimed" to summary.claimed, "owned" to summary.owned, "foreign" to summary.foreign)
            if (summary.overLimit > 0) messages.send(player, "radius.over-limit", "count" to summary.overLimit, "limit" to summary.limit)
            summary.stopped?.let { messages.send(player, "radius.stopped", "reason" to messages.render(player, it)) }
        }
    }
}
