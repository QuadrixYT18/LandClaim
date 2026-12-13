package de.quadrixyt.landclaim.menu

import de.quadrixyt.landclaim.land.LandPermission
import de.quadrixyt.landclaim.land.LandRole
import de.quadrixyt.qavlen.paper.ItemBuilder
import io.papermc.paper.datacomponent.DataComponentTypes
import net.kyori.adventure.text.Component
import org.bukkit.Material
import org.bukkit.entity.Player
import java.util.UUID

class RoleMenu(private val context: MenuContext, private val menus: LandMenus) {
    private val messages = context.messages
    private val items = context.items

    fun openRoles(player: Player, landId: UUID) {
        val land = context.lands.land(landId) ?: return
        val locale = messages.locale(player)
        val sheet = context.sheet(locale, messages.render(locale, "gui.roles.title", "land" to land.name), 5, items.accent(player, land))
        LandRole.CONFIGURABLE.forEachIndexed { index, role ->
            val granted = context.permissions.rolePermissions(land, role)
            val lore = ArrayList<Component>()
            lore += messages.lines(locale, "gui.roles.entry-lore", "custom" to items.yesNo(locale, role in land.rolePermissions))
            for (permission in permissionsOf(role)) {
                val key = if (permission in granted) "gui.roles.allowed" else "gui.roles.denied"
                lore += messages.render(locale, key, "permission" to items.permissionName(locale, permission))
            }
            lore += Component.empty()
            lore += messages.render(locale, "gui.click-edit")
            val icon = ItemBuilder.of(items.material(role))
                .name(messages.render(locale, "gui.roles.entry", "role" to items.roleName(locale, role)))
                .lore(lore)
                .hide(DataComponentTypes.ATTRIBUTE_MODIFIERS)
                .build()
            sheet.button(20 + index * 2, icon) { openRole(it.player, landId, role) }
        }
        sheet.back(36) { menus.openMain(it.player, landId) }
        sheet.open(player)
    }

    fun openRole(player: Player, landId: UUID, role: LandRole) {
        val land = context.lands.land(landId) ?: return
        val locale = messages.locale(player)
        val title = messages.render(locale, "gui.role.title", "role" to items.roleName(locale, role))
        val sheet = context.sheet(locale, title, 6, items.accent(player, land))
        val granted = context.permissions.rolePermissions(land, role)
        val toggles = permissionsOf(role).map { permission ->
            val allowed = permission in granted
            val icon = items.permission(locale, permission, messages.lines(locale, "gui.toggle-lore"))
            Toggle(icon, if (allowed) ToggleState.ON else ToggleState.OFF) { click ->
                context.run(click.player, context.actions.setRolePermission(click.player, landId, role, permission, !allowed)) {
                    openRole(click.player, landId, role)
                }
            }
        }
        sheet.toggles(toggles, firstRow = 1)
        sheet.button(49, items.icon(locale, Material.WATER_BUCKET, "gui.role.reset", "gui.role.reset-lore")) { click ->
            context.run(click.player, context.actions.setRolePermission(click.player, landId, role, null, false, reset = true)) {
                openRole(click.player, landId, role)
            }
        }
        sheet.back(45) { openRoles(it.player, landId) }
        sheet.open(player)
    }

    private fun permissionsOf(role: LandRole): List<LandPermission> =
        LandPermission.entries.filter { role != LandRole.VISITOR || !it.management }
}
