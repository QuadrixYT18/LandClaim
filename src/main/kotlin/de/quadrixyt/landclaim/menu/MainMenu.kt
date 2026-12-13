package de.quadrixyt.landclaim.menu

import de.quadrixyt.landclaim.land.LandFlag
import org.bukkit.Material
import org.bukkit.Sound
import org.bukkit.entity.Player
import java.util.UUID

class MainMenu(private val context: MenuContext, private val menus: LandMenus) {
    fun open(player: Player, landId: UUID) {
        val land = context.lands.land(landId) ?: return context.messages.send(player, "land.not-found")
        val messages = context.messages
        val items = context.items
        val locale = messages.locale(player)
        val sheet = context.sheet(locale, messages.render(locale, "gui.main.title", "land" to land.name), 6, items.accent(player, land))

        val header = items.head(land.owner)
            .name(messages.render(locale, "gui.main.info", "land" to land.name))
            .lore(messages.lines(locale, "gui.main.info-lore", *items.info(land, player)))
            .build()
        sheet.set(4, header)

        val activeFlags = LandFlag.entries.count { context.permissions.flag(land, it) }
        sheet.button(
            19,
            items.icon(locale, Material.PLAYER_HEAD, "gui.main.members", "gui.main.members-lore", "count" to land.members.size),
        ) {
            menus.openMembers(it.player, landId)
        }
        sheet.button(21, items.icon(locale, Material.NAME_TAG, "gui.main.roles", "gui.main.roles-lore")) {
            menus.openRoles(it.player, landId)
        }
        val flags = items.icon(
            locale,
            Material.RED_BANNER,
            "gui.main.flags",
            "gui.main.flags-lore",
            "active" to activeFlags,
            "total" to LandFlag.entries.size,
        )
        sheet.button(23, flags) { menus.openFlags(it.player, landId) }
        sheet.button(25, items.icon(locale, Material.COMPARATOR, "gui.main.settings", "gui.main.settings-lore")) {
            menus.openSettings(it.player, landId)
        }

        sheet.button(28, items.icon(locale, Material.SPYGLASS, "gui.main.borders", "gui.main.borders-lore")) { click ->
            context.close(click.player)
            context.visualizer.show(click.player, context.config().visualization.duration)
        }
        sheet.button(30, items.icon(locale, Material.ENDER_PEARL, "gui.main.teleport", "gui.main.teleport-lore")) { click ->
            context.close(click.player)
            context.teleports.teleport(click.player, land)
        }
        sheet.button(32, items.icon(locale, Material.OAK_SIGN, "gui.main.rename", "gui.main.rename-lore", "land" to land.name)) { click ->
            rename(click.player, landId)
        }
        sheet.button(34, items.icon(locale, Material.IRON_BARS, "gui.main.bans", "gui.main.bans-lore", "count" to land.bans.size)) {
            menus.openBans(it.player, landId)
        }

        sheet.button(47, items.icon(locale, Material.BOOK, "gui.main.list", "gui.main.list-lore")) { menus.openList(it.player) }
        sheet.button(49, items.icon(locale, Material.BARRIER, "gui.close", null), Sound.BLOCK_WOODEN_TRAPDOOR_CLOSE) {
            context.close(it.player)
        }
        sheet.button(51, items.icon(locale, Material.COMPASS, "gui.main.visit", "gui.main.visit-lore")) { menus.openVisits(it.player) }
        sheet.open(player)
    }

    fun rename(player: Player, landId: UUID) {
        context.ask(player, "gui.input.rename") { name ->
            context.run(player, context.actions.rename(player, landId, name)) {
                context.messages.send(player, "rename.done", "land" to it.name)
            }
        }
    }
}
