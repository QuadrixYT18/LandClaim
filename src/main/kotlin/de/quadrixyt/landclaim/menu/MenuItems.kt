package de.quadrixyt.landclaim.menu

import de.quadrixyt.landclaim.land.ChunkPos
import de.quadrixyt.landclaim.land.Land
import de.quadrixyt.landclaim.land.LandFlag
import de.quadrixyt.landclaim.land.LandPermission
import de.quadrixyt.landclaim.land.LandRole
import de.quadrixyt.landclaim.land.LandSetting
import de.quadrixyt.landclaim.message.Messages
import de.quadrixyt.qavlen.paper.ItemBuilder
import io.papermc.paper.datacomponent.DataComponentTypes
import net.kyori.adventure.text.Component
import org.bukkit.Material
import org.bukkit.Server
import org.bukkit.entity.Player
import org.bukkit.inventory.ItemStack
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.UUID

class MenuItems(private val server: Server, private val messages: Messages) {
    private val dates = DateTimeFormatter.ofPattern("dd.MM.yyyy").withZone(ZoneId.systemDefault())

    fun icon(locale: Locale, material: Material, nameKey: String, loreKey: String?, vararg placeholders: Pair<String, Any?>): ItemStack {
        val builder = ItemBuilder.of(material).name(messages.render(locale, nameKey, *placeholders))
        if (loreKey != null) builder.lore(messages.lines(locale, loreKey, *placeholders))
        return builder.hide(DataComponentTypes.ATTRIBUTE_MODIFIERS).build()
    }

    fun head(player: UUID): ItemBuilder =
        ItemBuilder.of(Material.PLAYER_HEAD).profile(server.createProfile(player, server.getOfflinePlayer(player).name))

    fun permission(locale: Locale, permission: LandPermission, lore: List<Component>): ItemStack =
        ItemBuilder.of(material(permission))
            .name(messages.render(locale, "gui.permission.name", "permission" to permissionName(locale, permission)))
            .lore(lore)
            .hide(DataComponentTypes.ATTRIBUTE_MODIFIERS)
            .build()

    fun switch(locale: Locale, state: ToggleState): ItemStack {
        val (material, key) = when (state) {
            ToggleState.ON -> Material.LIME_STAINED_GLASS_PANE to "gui.switch.on"
            ToggleState.OFF -> Material.RED_STAINED_GLASS_PANE to "gui.switch.off"
            ToggleState.DEFAULT_ON -> Material.GREEN_STAINED_GLASS_PANE to "gui.switch.default-on"
            ToggleState.DEFAULT_OFF -> Material.GRAY_STAINED_GLASS_PANE to "gui.switch.default-off"
            ToggleState.LOCKED -> Material.LIGHT_GRAY_STAINED_GLASS_PANE to "gui.switch.locked"
        }
        return ItemBuilder.of(material).name(messages.render(locale, key)).build()
    }

    fun accent(player: Player, land: Land): Material = when {
        land.owner == player.uniqueId -> Material.LIME_STAINED_GLASS_PANE
        land.role(player.uniqueId) != LandRole.VISITOR -> Material.LIGHT_BLUE_STAINED_GLASS_PANE
        else -> Material.RED_STAINED_GLASS_PANE
    }

    fun info(land: Land, viewer: Player): Array<Pair<String, Any?>> = arrayOf(
        "owner" to Messages.name(land.owner),
        "size" to land.size,
        "members" to land.members.size,
        "role" to roleName(messages.locale(viewer), land.role(viewer.uniqueId)),
        "created" to dates.format(land.createdAt),
        "world" to (server.getWorld(land.world)?.name ?: "?"),
        "x" to (ChunkPos.x(land.anchor) shl 4) + 8,
        "z" to (ChunkPos.z(land.anchor) shl 4) + 8,
    )

    fun material(flag: LandFlag): Material = when (flag) {
        LandFlag.PVP -> Material.IRON_SWORD
        LandFlag.EXPLOSIONS -> Material.TNT
        LandFlag.MOB_GRIEFING -> Material.CREEPER_HEAD
        LandFlag.FIRE_SPREAD -> Material.FLINT_AND_STEEL
        LandFlag.LIQUID_FLOW -> Material.WATER_BUCKET
        LandFlag.HOPPERS -> Material.HOPPER
        LandFlag.REDSTONE -> Material.REDSTONE
        LandFlag.MOB_SPAWNING -> Material.SPAWNER
        LandFlag.VISITOR_INTERACTIONS -> Material.OAK_DOOR
        LandFlag.CROP_TRAMPLE -> Material.WHEAT
    }

    fun material(setting: LandSetting): Material = when (setting) {
        LandSetting.ENTRY_NOTIFICATIONS -> Material.BELL
        LandSetting.PUBLIC_MEMBER_LIST -> Material.WRITABLE_BOOK
        LandSetting.INHERIT_MEMBERS_ON_SPLIT -> Material.SHEARS
        LandSetting.DENY_VISITOR_ENTRY -> Material.IRON_DOOR
        LandSetting.PUBLIC_VISITS -> Material.COMPASS
    }

    fun material(permission: LandPermission): Material = when (permission) {
        LandPermission.BUILD -> Material.BRICKS
        LandPermission.BREAK -> Material.IRON_PICKAXE
        LandPermission.CONTAINER -> Material.CHEST
        LandPermission.REDSTONE -> Material.LEVER
        LandPermission.DOORS -> Material.OAK_DOOR
        LandPermission.INTERACT -> Material.RED_BED
        LandPermission.ENTITIES -> Material.LEAD
        LandPermission.MANAGE_MEMBERS -> Material.PLAYER_HEAD
        LandPermission.MANAGE_FLAGS -> Material.RED_BANNER
        LandPermission.MANAGE_SETTINGS -> Material.COMPARATOR
    }

    fun material(role: LandRole): Material = when (role) {
        LandRole.MANAGER -> Material.GOLDEN_HELMET
        LandRole.MEMBER -> Material.IRON_HELMET
        else -> Material.LEATHER_HELMET
    }

    fun roleName(locale: Locale, role: LandRole): Component = messages.render(locale, "names.role.${role.name}")

    fun permissionName(locale: Locale, permission: LandPermission): Component =
        messages.render(locale, "names.permission.${permission.name}")

    fun yesNo(locale: Locale, value: Boolean): Component = messages.render(locale, if (value) "names.yes" else "names.no")

    fun stateName(locale: Locale, value: Boolean?): Component {
        val key = when (value) {
            true -> "names.allowed"
            false -> "names.denied"
            null -> "names.default"
        }
        return messages.render(locale, key)
    }
}
