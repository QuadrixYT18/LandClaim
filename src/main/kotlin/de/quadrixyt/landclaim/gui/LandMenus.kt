package de.quadrixyt.landclaim.gui

import de.quadrixyt.landclaim.claim.LandService
import de.quadrixyt.landclaim.command.LandActions
import de.quadrixyt.landclaim.command.Replies
import de.quadrixyt.landclaim.config.LandClaimConfig
import de.quadrixyt.landclaim.message.Messages
import de.quadrixyt.landclaim.model.ChunkPos
import de.quadrixyt.landclaim.model.Land
import de.quadrixyt.landclaim.model.LandFlag
import de.quadrixyt.landclaim.model.LandPermission
import de.quadrixyt.landclaim.model.LandRole
import de.quadrixyt.landclaim.model.LandSetting
import de.quadrixyt.landclaim.permission.LandPermissionService
import de.quadrixyt.qavlen.paper.ItemBuilder
import de.quadrixyt.qavlen.menu.MenuButton
import de.quadrixyt.qavlen.menu.MenuClickContext
import de.quadrixyt.qavlen.menu.menu
import de.quadrixyt.qavlen.menu.paper.PaperMenus
import de.quadrixyt.qavlen.paper.PaperScheduler
import net.kyori.adventure.text.Component
import org.bukkit.Material
import org.bukkit.Server
import org.bukkit.entity.Player
import org.bukkit.inventory.ItemStack
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.UUID
import java.util.concurrent.CompletableFuture

private typealias Click = MenuClickContext<Player, ItemStack>

class LandMenus(
    private val server: Server,
    private val lands: LandService,
    private val actions: LandActions,
    private val permissions: LandPermissionService,
    private val messages: Messages,
    private val replies: Replies,
    private val scheduler: PaperScheduler,
    private val menus: PaperMenus,
    private val config: () -> LandClaimConfig,
) {
    private val dates = DateTimeFormatter.ofPattern("dd.MM.yyyy HH:mm").withZone(ZoneId.systemDefault())

    fun openMain(player: Player, landId: UUID) {
        val land = lands.land(landId) ?: return messages.send(player, "land.not-found")
        val locale = messages.locale(player)
        val menu = Sheet(messages.render(locale, "gui.main.title", "land" to land.name), 3)
        menu.set(4, icon(locale, Material.FILLED_MAP, "gui.main.info", "gui.main.info-lore", *info(land, player)))
        menu.set(10, icon(locale, Material.PLAYER_HEAD, "gui.main.members", "gui.main.members-lore", "count" to land.members.size)) {
            openMembers(it.player, landId)
        }
        menu.set(12, icon(locale, Material.NAME_TAG, "gui.main.roles", "gui.main.roles-lore")) { openRoles(it.player, landId) }
        menu.set(14, icon(locale, Material.WHITE_BANNER, "gui.main.flags", "gui.main.flags-lore")) { openFlags(it.player, landId) }
        menu.set(16, icon(locale, Material.COMPARATOR, "gui.main.settings", "gui.main.settings-lore")) { openSettings(it.player, landId) }
        menu.set(22, icon(locale, Material.BOOK, "gui.main.list", "gui.main.list-lore")) { openList(it.player) }
        menu.set(26, icon(locale, Material.BARRIER, "gui.close", null)) { it.player.closeInventory() }
        menu.fillEmpty(filler())
        menu.open(player)
    }

    private fun info(land: Land, viewer: Player): Array<Pair<String, Any?>> = arrayOf(
        "owner" to Messages.name(land.owner),
        "size" to land.size,
        "role" to roleName(messages.locale(viewer), land.role(viewer.uniqueId)),
        "created" to dates.format(land.createdAt),
        "world" to (server.getWorld(land.world)?.name ?: land.world.toString()),
        "anchor" to ChunkPos.format(land.anchor),
    )

    fun openMembers(player: Player, landId: UUID, page: Int = 0) {
        val land = lands.land(landId) ?: return
        val locale = messages.locale(player)
        val members = land.members.entries.sortedWith(compareByDescending<Map.Entry<UUID, LandRole>> { it.value.rank }.thenBy { Messages.name(it.key) })
        val menu = paged(locale, messages.render(locale, "gui.members.title", "land" to land.name), members, page) { (uuid, role) ->
            ItemBuilder.of(Material.PLAYER_HEAD)
                .profile(server.createProfile(uuid, server.getOfflinePlayer(uuid).name))
                .name(messages.render(locale, "gui.members.entry", "player" to Messages.name(uuid)))
                .lore(messages.lines(locale, "gui.members.entry-lore", "role" to roleName(locale, role)))
                .build() to { click: Click -> openMember(click.player, landId, uuid) }
        }
        menu.navigate { openMembers(player, landId, it) }
        menu.set(47, icon(locale, Material.WRITABLE_BOOK, "gui.members.add", "gui.members.add-lore"))
        menu.set(49, icon(locale, Material.OAK_DOOR, "gui.back", null)) { openMain(it.player, landId) }
        menu.open(player)
    }

    fun openMember(player: Player, landId: UUID, member: UUID) {
        val land = lands.land(landId) ?: return
        val role = land.members[member] ?: return openMembers(player, landId)
        val locale = messages.locale(player)
        val menu = Sheet(messages.render(locale, "gui.member.title", "player" to Messages.name(member)), 6)
        menu.set(
            4,
            ItemBuilder.of(Material.PLAYER_HEAD).profile(server.createProfile(member, server.getOfflinePlayer(member).name))
                .name(messages.render(locale, "gui.members.entry", "player" to Messages.name(member)))
                .lore(messages.lines(locale, "gui.members.entry-lore", "role" to roleName(locale, role)))
                .build(),
        )
        LandRole.ASSIGNABLE.forEachIndexed { index, option ->
            val item = ItemBuilder.of(if (option == LandRole.MANAGER) Material.GOLDEN_HELMET else Material.LEATHER_HELMET)
                .name(messages.render(locale, "gui.member.set-role", "role" to roleName(locale, option)))
                .glint(option == role)
                .build()
            menu.set(19 + index * 2, item) { click -> run(click, actions.setMember(click.player, landId, member, option)) { openMember(click.player, landId, member) } }
        }
        menu.set(25, icon(locale, Material.BARRIER, "gui.member.remove", "gui.member.remove-lore")) { click ->
            run(click, actions.setMember(click.player, landId, member, null)) { openMembers(click.player, landId) }
        }
        val slots = listOf(28, 29, 30, 31, 32, 33, 34, 37, 38, 39, 40, 41, 42, 43)
        LandPermission.entries.forEachIndexed { index, permission ->
            val override = land.memberPermissions[member]?.get(permission)
            val effective = permissions.has(land, member, permission)
            val material = when (override) {
                true -> Material.LIME_DYE
                false -> Material.RED_DYE
                null -> Material.GRAY_DYE
            }
            val item = ItemBuilder.of(material)
                .name(messages.render(locale, "gui.permission.name", "permission" to permissionName(locale, permission)))
                .lore(
                    messages.lines(
                        locale,
                        "gui.member.permission-lore",
                        "state" to stateName(locale, override),
                        "effective" to yesNo(locale, effective),
                    ),
                )
                .build()
            menu.set(slots[index], item) { click ->
                val value = when (click.button) {
                    MenuButton.SHIFT_LEFT, MenuButton.SHIFT_RIGHT -> null
                    MenuButton.RIGHT -> false
                    else -> true
                }
                run(click, actions.setMemberPermission(click.player, landId, member, permission, value)) { openMember(click.player, landId, member) }
            }
        }
        menu.set(49, icon(locale, Material.OAK_DOOR, "gui.back", null)) { openMembers(it.player, landId) }
        menu.fillEmpty(filler())
        menu.open(player)
    }

    fun openRoles(player: Player, landId: UUID) {
        val land = lands.land(landId) ?: return
        val locale = messages.locale(player)
        val menu = Sheet(messages.render(locale, "gui.roles.title", "land" to land.name), 3)
        val materials = mapOf(LandRole.MANAGER to Material.GOLDEN_HELMET, LandRole.MEMBER to Material.IRON_HELMET, LandRole.VISITOR to Material.LEATHER_HELMET)
        LandRole.CONFIGURABLE.forEachIndexed { index, role ->
            val item = ItemBuilder.of(materials.getValue(role))
                .name(messages.render(locale, "gui.roles.entry", "role" to roleName(locale, role)))
                .lore(
                    messages.lines(
                        locale,
                        "gui.roles.entry-lore",
                        "permissions" to permissions.rolePermissions(land, role).joinToString(", ") { plain(permissionName(locale, it)) }.ifEmpty { "-" },
                        "custom" to yesNo(locale, role in land.rolePermissions),
                    ),
                )
                .build()
            menu.set(11 + index * 2, item) { openRole(it.player, landId, role) }
        }
        menu.set(18, icon(locale, Material.OAK_DOOR, "gui.back", null)) { openMain(it.player, landId) }
        menu.fillEmpty(filler())
        menu.open(player)
    }

    fun openRole(player: Player, landId: UUID, role: LandRole) {
        val land = lands.land(landId) ?: return
        val locale = messages.locale(player)
        val menu = Sheet(messages.render(locale, "gui.role.title", "role" to roleName(locale, role)), 4)
        val granted = permissions.rolePermissions(land, role)
        val slots = listOf(10, 11, 12, 13, 14, 15, 16, 19, 20, 21, 22, 23, 24, 25)
        LandPermission.entries.filter { role != LandRole.VISITOR || !it.management }.forEachIndexed { index, permission ->
            val allowed = permission in granted
            val item = ItemBuilder.of(if (allowed) Material.LIME_DYE else Material.GRAY_DYE)
                .name(messages.render(locale, "gui.permission.name", "permission" to permissionName(locale, permission)))
                .lore(messages.lines(locale, "gui.role.permission-lore", "state" to yesNo(locale, allowed)))
                .build()
            menu.set(slots[index], item) { click ->
                run(click, actions.setRolePermission(click.player, landId, role, permission, !allowed)) { openRole(click.player, landId, role) }
            }
        }
        menu.set(31, icon(locale, Material.WATER_BUCKET, "gui.role.reset", "gui.role.reset-lore")) { click ->
            run(click, actions.setRolePermission(click.player, landId, role, null, false, reset = true)) { openRole(click.player, landId, role) }
        }
        menu.set(27, icon(locale, Material.OAK_DOOR, "gui.back", null)) { openRoles(it.player, landId) }
        menu.fillEmpty(filler())
        menu.open(player)
    }

    fun openFlags(player: Player, landId: UUID) {
        val land = lands.land(landId) ?: return
        val locale = messages.locale(player)
        val menu = Sheet(messages.render(locale, "gui.flags.title", "land" to land.name), 3)
        LandFlag.entries.forEachIndexed { index, flag ->
            val value = permissions.flag(land, flag)
            val editable = config().flagEditable(flag) || actions.isAdmin(player)
            val item = ItemBuilder.of(if (!editable) Material.BARRIER else if (value) Material.LIME_DYE else Material.GRAY_DYE)
                .name(messages.render(locale, "gui.flags.entry", "flag" to flagName(locale, flag)))
                .lore(
                    messages.lines(
                        locale,
                        if (editable) "gui.flags.entry-lore" else "gui.flags.locked-lore",
                        "state" to yesNo(locale, value),
                        "description" to messages.render(locale, "names.flag-description.${flag.name}"),
                    ),
                )
                .build()
            menu.set(index, item) { click ->
                if (editable) run(click, actions.setFlag(click.player, landId, flag, !value)) { openFlags(click.player, landId) }
            }
        }
        menu.set(22, icon(locale, Material.OAK_DOOR, "gui.back", null)) { openMain(it.player, landId) }
        menu.fillEmpty(filler())
        menu.open(player)
    }

    fun openSettings(player: Player, landId: UUID) {
        val land = lands.land(landId) ?: return
        val locale = messages.locale(player)
        val menu = Sheet(messages.render(locale, "gui.settings.title", "land" to land.name), 3)
        LandSetting.entries.forEachIndexed { index, setting ->
            val value = land.setting(setting)
            val item = ItemBuilder.of(if (value) Material.LIME_DYE else Material.GRAY_DYE)
                .name(messages.render(locale, "gui.settings.entry", "setting" to messages.render(locale, "names.setting.${setting.name}")))
                .lore(
                    messages.lines(
                        locale,
                        "gui.settings.entry-lore",
                        "state" to yesNo(locale, value),
                        "description" to messages.render(locale, "names.setting-description.${setting.name}"),
                    ),
                )
                .build()
            menu.set(10 + index * 2, item) { click -> run(click, actions.setSetting(click.player, landId, setting, !value)) { openSettings(click.player, landId) } }
        }
        menu.set(4, icon(locale, Material.NAME_TAG, "gui.settings.rename", "gui.settings.rename-lore", "land" to land.name))
        menu.set(22, icon(locale, Material.OAK_DOOR, "gui.back", null)) { openMain(it.player, landId) }
        menu.fillEmpty(filler())
        menu.open(player)
    }

    fun openList(player: Player, page: Int = 0) {
        val locale = messages.locale(player)
        val entries = lands.landsOf(player.uniqueId) + lands.landsWithMember(player.uniqueId)
        val menu = paged(locale, messages.render(locale, "gui.list.title"), entries, page) { land ->
            ItemBuilder.of(if (land.owner == player.uniqueId) Material.GRASS_BLOCK else Material.OAK_SAPLING)
                .name(messages.render(locale, "gui.list.entry", "land" to land.name))
                .lore(messages.lines(locale, "gui.list.entry-lore", *info(land, player)))
                .build() to { click: Click -> openMain(click.player, land.id) }
        }
        menu.navigate { openList(player, it) }
        menu.set(49, icon(locale, Material.BARRIER, "gui.close", null)) { it.player.closeInventory() }
        menu.open(player)
    }

    private inner class Sheet(private val title: Component, private val rows: Int) {
        private val slots = LinkedHashMap<Int, Pair<ItemStack, ((Click) -> Unit)?>>()
        private var fill: ItemStack? = null
        var navigation: (() -> Unit)? = null

        fun set(slot: Int, item: ItemStack, handler: ((Click) -> Unit)? = null) {
            slots[slot] = item to handler
        }

        fun fillEmpty(item: ItemStack) {
            fill = item
        }

        fun navigate(open: (Int) -> Unit) {
            pageOpener = open
            navigation?.invoke()
        }

        var pageOpener: ((Int) -> Unit)? = null

        fun open(player: Player) {
            val spec = menu<Player, ItemStack>("landclaim", title, rows) {
                for ((slot, entry) in slots) item(slot, entry.first) { click -> entry.second?.invoke(click) }
                fill?.let { filler -> (0 until rows * 9).filter { it !in slots }.forEach { item(it, filler) } }
            }
            menus.open(player, spec)
        }
    }

    private fun <T> paged(locale: Locale, title: Component, entries: List<T>, page: Int, render: (T) -> Pair<ItemStack, (Click) -> Unit>): Sheet {
        val pages = maxOf(1, (entries.size + 44) / 45)
        val current = page.coerceIn(0, pages - 1)
        val sheet = Sheet(title, 6)
        entries.drop(current * 45).take(45).forEachIndexed { index, entry ->
            val (icon, action) = render(entry)
            sheet.set(index, icon, action)
        }
        sheet.navigation = {
            val open = sheet.pageOpener
            if (open != null) {
                if (current > 0) sheet.set(45, icon(locale, Material.ARROW, "gui.previous", null)) { open(current - 1) }
                if (current < pages - 1) sheet.set(53, icon(locale, Material.ARROW, "gui.next", null)) { open(current + 1) }
            }
        }
        return sheet
    }

    private fun <T> run(click: Click, future: CompletableFuture<T>, reopen: () -> Unit) {
        val player = click.player
        replies.handle(player, future) { scheduler.entity(player, { if (player.isOnline) reopen() }) }
    }

    private fun icon(locale: Locale, material: Material, nameKey: String, loreKey: String?, vararg placeholders: Pair<String, Any?>): ItemStack {
        val builder = ItemBuilder.of(material).name(messages.render(locale, nameKey, *placeholders))
        if (loreKey != null) builder.lore(messages.lines(locale, loreKey, *placeholders))
        return builder.build()
    }

    private fun filler(): ItemStack = ItemBuilder.of(Material.GRAY_STAINED_GLASS_PANE).hideTooltip().build()

    private fun roleName(locale: Locale, role: LandRole): Component = messages.render(locale, "names.role.${role.name}")

    private fun permissionName(locale: Locale, permission: LandPermission): Component = messages.render(locale, "names.permission.${permission.name}")

    private fun flagName(locale: Locale, flag: LandFlag): Component = messages.render(locale, "names.flag.${flag.name}")

    private fun yesNo(locale: Locale, value: Boolean): Component = messages.render(locale, if (value) "names.yes" else "names.no")

    private fun stateName(locale: Locale, value: Boolean?): Component =
        messages.render(locale, when (value) { true -> "names.allowed"; false -> "names.denied"; null -> "names.default" })

    private fun plain(component: Component): String =
        net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer.plainText().serialize(component)
}
