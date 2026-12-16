package de.quadrixyt.landclaim.menu

import de.quadrixyt.landclaim.land.LandSetting
import de.quadrixyt.qavlen.paper.ItemBuilder
import org.bukkit.Material
import org.bukkit.entity.Player
import java.util.UUID

class SettingsMenu(private val context: MenuContext, private val menus: LandMenus) {
    fun open(player: Player, landId: UUID) {
        val land = context.lands.land(landId) ?: return
        val messages = context.messages
        val items = context.items
        val locale = messages.locale(player)
        val title = messages.render(locale, "gui.settings.title", "land" to land.name)
        val sheet = context.sheet(locale, title, 6, items.accent(player, land))
        val toggles = LandSetting.entries.filter { it != LandSetting.PUBLIC_MEMBER_LIST }.map { setting ->
            val value = land.setting(setting)
            val lore = messages.lines(
                locale,
                "gui.settings.entry-lore",
                "description" to messages.render(locale, "names.setting-description.${setting.name}"),
            )
            val name = messages.render(locale, "gui.settings.entry", "setting" to messages.render(locale, "names.setting.${setting.name}"))
            val icon = ItemBuilder.of(items.material(setting)).name(name).lore(lore).build()
            Toggle(icon, if (value) ToggleState.ON else ToggleState.OFF) { click ->
                context.run(click.player, context.actions.setSetting(click.player, landId, setting, !value)) {
                    open(click.player, landId)
                }
            }
        }
        sheet.toggles(toggles, firstRow = 1)
        sheet.button(40, items.icon(locale, Material.OAK_SIGN, "gui.main.rename", "gui.main.rename-lore", "land" to land.name)) { click ->
            menus.rename(click.player, landId)
        }
        sheet.button(42, items.icon(locale, Material.RED_BED, "gui.settings.sethome", "gui.settings.sethome-lore")) { click ->
            context.run(click.player, context.actions.setHome(click.player, landId, click.player.location)) {
                messages.send(click.player, "home.set", "land" to it.name)
                open(click.player, landId)
            }
        }
        sheet.back(45) { menus.openMain(it.player, landId) }
        sheet.open(player)
    }
}
