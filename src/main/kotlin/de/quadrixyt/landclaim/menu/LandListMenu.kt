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
        sheet.button(49, items.icon(locale, Material.COMPASS, "gui.main.visit", "gui.main.visit-lore")) { menus.openVisits(it.player) }
        sheet.button(53, items.icon(locale, Material.BARRIER, "gui.close", null), Sound.BLOCK_WOODEN_TRAPDOOR_CLOSE) {
            context.close(it.player)
        }
        sheet.open(player)
    }
}
