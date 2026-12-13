package de.quadrixyt.landclaim.menu

import de.quadrixyt.landclaim.land.Land
import de.quadrixyt.landclaim.land.LandRole
import de.quadrixyt.landclaim.land.LandSetting
import de.quadrixyt.landclaim.message.Messages
import org.bukkit.Material
import org.bukkit.Sound
import org.bukkit.entity.Player

class VisitMenu(private val context: MenuContext) {
    fun visitable(player: Player): List<Land> = context.lands.all()
        .filter { it.owner != player.uniqueId && it.setting(LandSetting.PUBLIC_VISITS) && player.uniqueId !in it.bans }
        .filter { !it.setting(LandSetting.DENY_VISITOR_ENTRY) || it.role(player.uniqueId) != LandRole.VISITOR }
        .sortedWith(compareBy({ Messages.name(it.owner).lowercase() }, { it.name.lowercase() }))

    fun open(player: Player, page: Int = 0) {
        val messages = context.messages
        val items = context.items
        val locale = messages.locale(player)
        val entries = visitable(player)
        val sheet = context.sheet(locale, messages.render(locale, "gui.visit.title"), 6, Material.CYAN_STAINED_GLASS_PANE)
        sheet.paged(entries, page, { open(player, it) }) { land ->
            val lore = messages.lines(
                locale,
                "gui.visit.entry-lore",
                "owner" to Messages.name(land.owner),
                "size" to land.size,
                "online" to items.yesNo(locale, context.server.getPlayer(land.owner) != null),
            )
            val icon = items.head(land.owner).name(messages.render(locale, "gui.visit.entry", "land" to land.name)).lore(lore).build()
            icon to { click: MenuClick ->
                context.close(click.player)
                context.teleports.teleport(click.player, land)
            }
        }
        if (entries.isEmpty()) sheet.set(22, items.icon(locale, Material.COBWEB, "gui.visit.empty", "gui.visit.empty-lore"))
        sheet.button(53, items.icon(locale, Material.BARRIER, "gui.close", null), Sound.BLOCK_WOODEN_TRAPDOOR_CLOSE) {
            context.close(it.player)
        }
        sheet.open(player)
    }
}
