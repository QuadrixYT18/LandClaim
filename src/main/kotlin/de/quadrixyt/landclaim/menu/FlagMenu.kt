package de.quadrixyt.landclaim.menu

import de.quadrixyt.landclaim.land.LandFlag
import de.quadrixyt.qavlen.paper.ItemBuilder
import io.papermc.paper.datacomponent.DataComponentTypes
import org.bukkit.entity.Player
import java.util.UUID

class FlagMenu(private val context: MenuContext, private val menus: LandMenus) {
    fun open(player: Player, landId: UUID) {
        val land = context.lands.land(landId) ?: return
        val messages = context.messages
        val items = context.items
        val locale = messages.locale(player)
        val sheet = context.sheet(locale, messages.render(locale, "gui.flags.title", "land" to land.name), 6, items.accent(player, land))
        val toggles = LandFlag.entries.map { flag ->
            val value = context.permissions.flag(land, flag)
            val editable = context.config().flagEditable(flag) || context.actions.isAdmin(player)
            val lore = messages.lines(
                locale,
                if (editable) "gui.flags.entry-lore" else "gui.flags.locked-lore",
                "description" to messages.render(locale, "names.flag-description.${flag.name}"),
            )
            val icon = ItemBuilder.of(items.material(flag))
                .name(messages.render(locale, "gui.flags.entry", "flag" to messages.render(locale, "names.flag.${flag.name}")))
                .lore(lore)
                .hide(DataComponentTypes.ATTRIBUTE_MODIFIERS)
                .build()
            val state = when {
                !editable -> ToggleState.LOCKED
                value -> ToggleState.ON
                else -> ToggleState.OFF
            }
            Toggle(icon, state) { click ->
                if (editable) {
                    context.run(click.player, context.actions.setFlag(click.player, landId, flag, !value)) { open(click.player, landId) }
                }
            }
        }
        sheet.toggles(toggles, firstRow = 1)
        sheet.back(45) { menus.openMain(it.player, landId) }
        sheet.open(player)
    }
}
