package de.quadrixyt.landclaim.menu

import de.quadrixyt.landclaim.land.LandPermission
import de.quadrixyt.landclaim.land.LandRole
import de.quadrixyt.landclaim.message.Messages
import de.quadrixyt.qavlen.menu.MenuButton
import de.quadrixyt.qavlen.paper.ItemBuilder
import io.papermc.paper.datacomponent.DataComponentTypes
import org.bukkit.Material
import org.bukkit.Sound
import org.bukkit.entity.Player
import java.util.UUID

class MemberMenu(private val context: MenuContext, private val menus: LandMenus) {
    private val messages = context.messages
    private val items = context.items

    fun openList(player: Player, landId: UUID, page: Int = 0) {
        val land = context.lands.land(landId) ?: return
        val locale = messages.locale(player)
        val members = land.members.entries.sortedWith(
            compareByDescending<Map.Entry<UUID, LandRole>> { it.value.rank }.thenBy { Messages.name(it.key) },
        )
        val sheet = context.sheet(locale, messages.render(locale, "gui.members.title", "land" to land.name), 6, items.accent(player, land))
        sheet.paged(members, page, { openList(player, landId, it) }) { (uuid, role) ->
            val lore = messages.lines(
                locale,
                "gui.members.entry-lore",
                "role" to items.roleName(locale, role),
                "overrides" to land.memberPermissions[uuid].orEmpty().size,
            )
            val icon = items.head(
                uuid,
            ).name(messages.render(locale, "gui.members.entry", "player" to Messages.name(uuid))).lore(lore).build()
            icon to { click: MenuClick -> openMember(click.player, landId, uuid) }
        }
        if (members.isEmpty()) sheet.set(22, items.icon(locale, Material.COBWEB, "gui.members.empty", "gui.members.empty-lore"))
        sheet.button(49, items.icon(locale, Material.EMERALD, "gui.members.add", "gui.members.add-lore")) { click ->
            context.ask(click.player, "gui.input.player") { name -> add(click.player, landId, name) }
        }
        sheet.back(45) { menus.openMain(it.player, landId) }
        sheet.open(player)
    }

    fun openMember(player: Player, landId: UUID, member: UUID) {
        val land = context.lands.land(landId) ?: return
        val role = land.members[member] ?: return openList(player, landId)
        val locale = messages.locale(player)
        val title = messages.render(locale, "gui.member.title", "player" to Messages.name(member))
        val sheet = context.sheet(locale, title, 6, items.accent(player, land))
        val header = items.head(member)
            .name(messages.render(locale, "gui.members.entry", "player" to Messages.name(member)))
            .lore(messages.lines(locale, "gui.member.header-lore", "role" to items.roleName(locale, role)))
            .build()
        sheet.set(4, header)

        val toggles = LandPermission.entries.map { permission ->
            val override = land.memberPermissions[member]?.get(permission)
            val effective = context.permissions.has(land, member, permission)
            val state = when (override) {
                true -> ToggleState.ON
                false -> ToggleState.OFF
                null -> if (effective) ToggleState.DEFAULT_ON else ToggleState.DEFAULT_OFF
            }
            val lore = messages.lines(
                locale,
                "gui.member.permission-lore",
                "state" to items.stateName(locale, override),
                "effective" to items.yesNo(locale, effective),
            )
            Toggle(items.permission(locale, permission, lore), state) { click ->
                // left allows, right denies, shift falls back to the role
                val value = when (click.button) {
                    MenuButton.SHIFT_LEFT, MenuButton.SHIFT_RIGHT -> null
                    MenuButton.RIGHT -> false
                    else -> true
                }
                context.run(click.player, context.actions.setMemberPermission(click.player, landId, member, permission, value)) {
                    openMember(click.player, landId, member)
                }
            }
        }
        sheet.toggles(toggles, firstRow = 1)

        LandRole.ASSIGNABLE.forEachIndexed { index, option ->
            val icon = ItemBuilder.of(items.material(option))
                .name(messages.render(locale, "gui.member.set-role", "role" to items.roleName(locale, option)))
                .lore(messages.lines(locale, if (option == role) "gui.member.role-current" else "gui.member.role-lore"))
                .glint(option == role)
                .hide(DataComponentTypes.ATTRIBUTE_MODIFIERS)
                .build()
            sheet.button(48 + index * 2, icon) { click ->
                context.run(click.player, context.actions.setMember(click.player, landId, member, option)) {
                    openMember(click.player, landId, member)
                }
            }
        }
        val remove = items.icon(locale, Material.TNT, "gui.member.remove", "gui.member.remove-lore")
        sheet.button(53, remove, Sound.ENTITY_ITEM_BREAK) { click ->
            context.run(click.player, context.actions.setMember(click.player, landId, member, null)) { openList(click.player, landId) }
        }
        sheet.back(45) { openList(it.player, landId) }
        sheet.open(player)
    }

    private fun add(player: Player, landId: UUID, name: String) {
        val target = context.server.getPlayerExact(name) ?: context.server.getOfflinePlayerIfCached(name)
            ?: return messages.send(player, "player.unknown", "player" to name)
        context.run(player, context.actions.setMember(player, landId, target.uniqueId, LandRole.MEMBER)) {
            messages.send(
                player,
                "members.trusted",
                "player" to (target.name ?: name),
                "land" to it.name,
                "role" to LandRole.MEMBER.name.lowercase(),
            )
        }
    }
}
