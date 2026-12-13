package de.quadrixyt.landclaim.gui

import de.quadrixyt.landclaim.claim.LandService
import de.quadrixyt.landclaim.command.LandActions
import de.quadrixyt.landclaim.command.Replies
import de.quadrixyt.landclaim.command.Teleports
import de.quadrixyt.landclaim.config.LandClaimConfig
import de.quadrixyt.landclaim.message.Messages
import de.quadrixyt.landclaim.model.ChunkKey
import de.quadrixyt.landclaim.model.ChunkPos
import de.quadrixyt.landclaim.model.Land
import de.quadrixyt.landclaim.model.LandFlag
import de.quadrixyt.landclaim.model.LandPermission
import de.quadrixyt.landclaim.model.LandRole
import de.quadrixyt.landclaim.model.LandSetting
import de.quadrixyt.landclaim.permission.LandPermissionService
import de.quadrixyt.qavlen.menu.MenuButton
import de.quadrixyt.qavlen.menu.MenuClickContext
import de.quadrixyt.qavlen.menu.menu
import de.quadrixyt.qavlen.menu.paper.PaperMenus
import de.quadrixyt.qavlen.paper.ItemBuilder
import de.quadrixyt.qavlen.paper.PaperScheduler
import de.quadrixyt.qavlen.paper.SafeTeleport
import io.papermc.paper.datacomponent.DataComponentTypes
import net.kyori.adventure.text.Component
import org.bukkit.Material
import org.bukkit.Server
import org.bukkit.Sound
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
    private val teleports: Teleports,
    private val visualizer: ClaimVisualizer,
    private val config: () -> LandClaimConfig,
) {
    private val dates = DateTimeFormatter.ofPattern("dd.MM.yyyy").withZone(ZoneId.systemDefault())

    fun openMain(player: Player, landId: UUID) {
        val land = lands.land(landId) ?: return messages.send(player, "land.not-found")
        val locale = messages.locale(player)
        val sheet = Sheet(locale, messages.render(locale, "gui.main.title", "land" to land.name), 6, accentFor(player, land))
        sheet.set(
            4,
            head(
                land.owner,
            ).name(
                messages.render(locale, "gui.main.info", "land" to land.name),
            ).lore(messages.lines(locale, "gui.main.info-lore", *info(land, player))).build(),
        )

        sheet.button(19, icon(locale, Material.PLAYER_HEAD, "gui.main.members", "gui.main.members-lore", "count" to land.members.size)) {
            openMembers(it.player, landId)
        }
        sheet.button(21, icon(locale, Material.NAME_TAG, "gui.main.roles", "gui.main.roles-lore")) { openRoles(it.player, landId) }
        sheet.button(
            23,
            icon(
                locale,
                Material.RED_BANNER,
                "gui.main.flags",
                "gui.main.flags-lore",
                "active" to LandFlag.entries.count { permissions.flag(land, it) },
                "total" to LandFlag.entries.size,
            ),
        ) {
            openFlags(it.player, landId)
        }
        sheet.button(25, icon(locale, Material.COMPARATOR, "gui.main.settings", "gui.main.settings-lore")) {
            openSettings(it.player, landId)
        }

        sheet.button(28, icon(locale, Material.SPYGLASS, "gui.main.borders", "gui.main.borders-lore")) { click ->
            closeMenu(click.player)
            visualizer.show(click.player, config().visualization.duration)
        }
        sheet.button(30, icon(locale, Material.ENDER_PEARL, "gui.main.teleport", "gui.main.teleport-lore")) { click ->
            closeMenu(click.player)
            teleports.teleport(click.player, land)
        }
        sheet.button(32, icon(locale, Material.OAK_SIGN, "gui.main.rename", "gui.main.rename-lore", "land" to land.name)) { click ->
            ask(click.player, "gui.input.rename") { name ->
                run(click.player, actions.rename(click.player, landId, name)) {
                    messages.send(click.player, "rename.done", "land" to it.name)
                }
            }
        }
        sheet.button(34, icon(locale, Material.IRON_BARS, "gui.main.bans", "gui.main.bans-lore", "count" to land.bans.size)) {
            openBans(it.player, landId)
        }

        sheet.button(47, icon(locale, Material.BOOK, "gui.main.list", "gui.main.list-lore")) { openList(it.player) }
        sheet.button(49, icon(locale, Material.BARRIER, "gui.close", null), sound = Sound.BLOCK_WOODEN_TRAPDOOR_CLOSE) {
            closeMenu(it.player)
        }
        sheet.button(51, icon(locale, Material.COMPASS, "gui.main.visit", "gui.main.visit-lore")) { openVisits(it.player) }
        sheet.open(player)
    }

    private fun info(land: Land, viewer: Player): Array<Pair<String, Any?>> = arrayOf(
        "owner" to Messages.name(land.owner),
        "size" to land.size,
        "members" to land.members.size,
        "role" to roleName(messages.locale(viewer), land.role(viewer.uniqueId)),
        "created" to dates.format(land.createdAt),
        "world" to (server.getWorld(land.world)?.name ?: "?"),
        "x" to (ChunkPos.x(land.anchor) shl 4) + 8,
        "z" to (ChunkPos.z(land.anchor) shl 4) + 8,
    )

    fun openMembers(player: Player, landId: UUID, page: Int = 0) {
        val land = lands.land(landId) ?: return
        val locale = messages.locale(player)
        val members = land.members.entries.sortedWith(
            compareByDescending<Map.Entry<UUID, LandRole>> {
                it.value.rank
            }.thenBy { Messages.name(it.key) },
        )
        val sheet = Sheet(locale, messages.render(locale, "gui.members.title", "land" to land.name), 6, accentFor(player, land))
        sheet.paged(members, page, { openMembers(player, landId, it) }) { (uuid, role) ->
            head(uuid)
                .name(messages.render(locale, "gui.members.entry", "player" to Messages.name(uuid)))
                .lore(
                    messages.lines(
                        locale,
                        "gui.members.entry-lore",
                        "role" to roleName(locale, role),
                        "overrides" to land.memberPermissions[uuid].orEmpty().size,
                    ),
                )
                .build() to { click: Click -> openMember(click.player, landId, uuid) }
        }
        if (members.isEmpty()) sheet.set(22, icon(locale, Material.COBWEB, "gui.members.empty", "gui.members.empty-lore"))
        sheet.button(49, icon(locale, Material.EMERALD, "gui.members.add", "gui.members.add-lore")) { click ->
            ask(click.player, "gui.input.player") { name -> addMember(click.player, landId, name) }
        }
        sheet.back(45) { openMain(it.player, landId) }
        sheet.open(player)
    }

    private fun addMember(player: Player, landId: UUID, name: String) {
        val target = server.getPlayerExact(name) ?: server.getOfflinePlayerIfCached(name)
            ?: return messages.send(player, "player.unknown", "player" to name)
        run(player, actions.setMember(player, landId, target.uniqueId, LandRole.MEMBER)) {
            messages.send(
                player,
                "members.trusted",
                "player" to (target.name ?: name),
                "land" to it.name,
                "role" to LandRole.MEMBER.name.lowercase(),
            )
        }
    }

    fun openMember(player: Player, landId: UUID, member: UUID) {
        val land = lands.land(landId) ?: return
        val role = land.members[member] ?: return openMembers(player, landId)
        val locale = messages.locale(player)
        val sheet =
            Sheet(locale, messages.render(locale, "gui.member.title", "player" to Messages.name(member)), 6, accentFor(player, land))
        sheet.set(
            4,
            head(member).name(messages.render(locale, "gui.members.entry", "player" to Messages.name(member))).lore(
                messages.lines(
                    locale,
                    "gui.member.header-lore",
                    "role" to roleName(locale, role),
                ),
            ).build(),
        )

        val toggles = LandPermission.entries.map { permission ->
            val override = land.memberPermissions[member]?.get(permission)
            val effective = permissions.has(land, member, permission)
            val state = when (override) {
                true -> ToggleState.ON
                false -> ToggleState.OFF
                null -> if (effective) ToggleState.DEFAULT_ON else ToggleState.DEFAULT_OFF
            }
            Toggle(
                permissionIcon(
                    locale,
                    permission,
                    messages.lines(
                        locale,
                        "gui.member.permission-lore",
                        "state" to stateName(locale, override),
                        "effective" to yesNo(locale, effective),
                    ),
                ),
                state,
            ) { click ->
                // left allows, right denies, shift falls back to the role
                val value = when (click.button) {
                    MenuButton.SHIFT_LEFT, MenuButton.SHIFT_RIGHT -> null
                    MenuButton.RIGHT -> false
                    else -> true
                }
                run(click.player, actions.setMemberPermission(click.player, landId, member, permission, value)) {
                    openMember(click.player, landId, member)
                }
            }
        }
        sheet.toggles(toggles, firstRow = 1)

        LandRole.ASSIGNABLE.forEachIndexed { index, option ->
            val item = ItemBuilder.of(roleMaterial(option))
                .name(messages.render(locale, "gui.member.set-role", "role" to roleName(locale, option)))
                .lore(messages.lines(locale, if (option == role) "gui.member.role-current" else "gui.member.role-lore"))
                .glint(option == role)
                .hide(DataComponentTypes.ATTRIBUTE_MODIFIERS)
                .build()
            sheet.button(48 + index * 2, item) { click ->
                run(click.player, actions.setMember(click.player, landId, member, option)) { openMember(click.player, landId, member) }
            }
        }
        sheet.button(
            53,
            icon(locale, Material.TNT, "gui.member.remove", "gui.member.remove-lore"),
            sound = Sound.ENTITY_ITEM_BREAK,
        ) { click ->
            run(click.player, actions.setMember(click.player, landId, member, null)) { openMembers(click.player, landId) }
        }
        sheet.back(45) { openMembers(it.player, landId) }
        sheet.open(player)
    }

    fun openBans(player: Player, landId: UUID, page: Int = 0) {
        val land = lands.land(landId) ?: return
        val locale = messages.locale(player)
        val sheet = Sheet(locale, messages.render(locale, "gui.bans.title", "land" to land.name), 6, Material.RED_STAINED_GLASS_PANE)
        val banned = land.bans.sortedBy { Messages.name(it) }
        sheet.paged(banned, page, { openBans(player, landId, it) }) { uuid ->
            head(
                uuid,
            ).name(
                messages.render(locale, "gui.bans.entry", "player" to Messages.name(uuid)),
            ).lore(messages.lines(locale, "gui.bans.entry-lore")).build() to
                { click: Click ->
                    run(click.player, actions.setBan(click.player, landId, uuid, banned = false)) { openBans(click.player, landId, page) }
                }
        }
        if (banned.isEmpty()) sheet.set(22, icon(locale, Material.COBWEB, "gui.bans.empty", "gui.bans.empty-lore"))
        sheet.button(49, icon(locale, Material.IRON_BARS, "gui.bans.add", "gui.bans.add-lore")) { click ->
            ask(click.player, "gui.input.player") { name -> ban(click.player, landId, name) }
        }
        sheet.back(45) { openMain(it.player, landId) }
        sheet.open(player)
    }

    private fun ban(player: Player, landId: UUID, name: String) {
        val target = server.getPlayerExact(name) ?: server.getOfflinePlayerIfCached(name)
            ?: return messages.send(player, "player.unknown", "player" to name)
        run(player, actions.setBan(player, landId, target.uniqueId, banned = true)) { land ->
            messages.send(player, "bans.banned", "player" to (target.name ?: name), "land" to land.name)
            target.player?.let { online ->
                scheduler.entity(online, {
                    if (lands.landAt(ChunkKey.of(online.location))?.id == land.id) {
                        SafeTeleport.teleport(online, online.world.spawnLocation)
                        messages.send(online, "bans.you-were-banned", "land" to land.name)
                    }
                })
            }
        }
    }

    fun openRoles(player: Player, landId: UUID) {
        val land = lands.land(landId) ?: return
        val locale = messages.locale(player)
        val sheet = Sheet(locale, messages.render(locale, "gui.roles.title", "land" to land.name), 5, accentFor(player, land))
        LandRole.CONFIGURABLE.forEachIndexed { index, role ->
            val granted = permissions.rolePermissions(land, role)
            val lines = ArrayList<Component>()
            lines += messages.lines(locale, "gui.roles.entry-lore", "custom" to yesNo(locale, role in land.rolePermissions))
            LandPermission.entries.filter { role != LandRole.VISITOR || !it.management }.forEach { permission ->
                lines +=
                    messages.render(
                        locale,
                        if (permission in
                            granted
                        ) {
                            "gui.roles.allowed"
                        } else {
                            "gui.roles.denied"
                        },
                        "permission" to permissionName(locale, permission),
                    )
            }
            lines += Component.empty()
            lines += messages.render(locale, "gui.click-edit")
            val item = ItemBuilder.of(roleMaterial(role))
                .name(messages.render(locale, "gui.roles.entry", "role" to roleName(locale, role)))
                .lore(lines)
                .hide(DataComponentTypes.ATTRIBUTE_MODIFIERS)
                .build()
            sheet.button(20 + index * 2, item) { openRole(it.player, landId, role) }
        }
        sheet.back(36) { openMain(it.player, landId) }
        sheet.open(player)
    }

    fun openRole(player: Player, landId: UUID, role: LandRole) {
        val land = lands.land(landId) ?: return
        val locale = messages.locale(player)
        val sheet = Sheet(locale, messages.render(locale, "gui.role.title", "role" to roleName(locale, role)), 6, accentFor(player, land))
        val granted = permissions.rolePermissions(land, role)
        val toggles = LandPermission.entries.filter { role != LandRole.VISITOR || !it.management }.map { permission ->
            val allowed = permission in granted
            Toggle(
                permissionIcon(locale, permission, messages.lines(locale, "gui.toggle-lore")),
                if (allowed) ToggleState.ON else ToggleState.OFF,
            ) { click ->
                run(click.player, actions.setRolePermission(click.player, landId, role, permission, !allowed)) {
                    openRole(click.player, landId, role)
                }
            }
        }
        sheet.toggles(toggles, firstRow = 1)
        sheet.button(49, icon(locale, Material.WATER_BUCKET, "gui.role.reset", "gui.role.reset-lore")) { click ->
            run(click.player, actions.setRolePermission(click.player, landId, role, null, false, reset = true)) {
                openRole(click.player, landId, role)
            }
        }
        sheet.back(45) { openRoles(it.player, landId) }
        sheet.open(player)
    }

    fun openFlags(player: Player, landId: UUID) {
        val land = lands.land(landId) ?: return
        val locale = messages.locale(player)
        val sheet = Sheet(locale, messages.render(locale, "gui.flags.title", "land" to land.name), 6, accentFor(player, land))
        val toggles = LandFlag.entries.map { flag ->
            val value = permissions.flag(land, flag)
            val editable = config().flagEditable(flag) || actions.isAdmin(player)
            val item = ItemBuilder.of(flagMaterial(flag))
                .name(messages.render(locale, "gui.flags.entry", "flag" to messages.render(locale, "names.flag.${flag.name}")))
                .lore(
                    messages.lines(
                        locale,
                        if (editable) "gui.flags.entry-lore" else "gui.flags.locked-lore",
                        "description" to messages.render(locale, "names.flag-description.${flag.name}"),
                    ),
                )
                .hide(DataComponentTypes.ATTRIBUTE_MODIFIERS)
                .build()
            Toggle(
                item,
                if (!editable) {
                    ToggleState.LOCKED
                } else if (value) {
                    ToggleState.ON
                } else {
                    ToggleState.OFF
                },
            ) { click ->
                if (editable) run(click.player, actions.setFlag(click.player, landId, flag, !value)) { openFlags(click.player, landId) }
            }
        }
        sheet.toggles(toggles, firstRow = 1)
        sheet.back(45) { openMain(it.player, landId) }
        sheet.open(player)
    }

    fun openSettings(player: Player, landId: UUID) {
        val land = lands.land(landId) ?: return
        val locale = messages.locale(player)
        val sheet = Sheet(locale, messages.render(locale, "gui.settings.title", "land" to land.name), 6, accentFor(player, land))
        val toggles = LandSetting.entries.map { setting ->
            val value = land.setting(setting)
            val item = ItemBuilder.of(settingMaterial(setting))
                .name(messages.render(locale, "gui.settings.entry", "setting" to messages.render(locale, "names.setting.${setting.name}")))
                .lore(
                    messages.lines(
                        locale,
                        "gui.settings.entry-lore",
                        "description" to messages.render(locale, "names.setting-description.${setting.name}"),
                    ),
                )
                .build()
            Toggle(item, if (value) ToggleState.ON else ToggleState.OFF) { click ->
                run(click.player, actions.setSetting(click.player, landId, setting, !value)) { openSettings(click.player, landId) }
            }
        }
        sheet.toggles(toggles, firstRow = 1)
        sheet.button(40, icon(locale, Material.OAK_SIGN, "gui.main.rename", "gui.main.rename-lore", "land" to land.name)) { click ->
            ask(click.player, "gui.input.rename") { name ->
                run(click.player, actions.rename(click.player, landId, name)) {
                    messages.send(click.player, "rename.done", "land" to it.name)
                }
            }
        }
        sheet.button(42, icon(locale, Material.RED_BED, "gui.settings.sethome", "gui.settings.sethome-lore")) { click ->
            run(click.player, actions.setHome(click.player, landId, click.player.location)) {
                messages.send(click.player, "home.set", "land" to it.name)
                openSettings(click.player, landId)
            }
        }
        sheet.back(45) { openMain(it.player, landId) }
        sheet.open(player)
    }

    fun openList(player: Player, page: Int = 0) {
        val locale = messages.locale(player)
        val entries = lands.landsOf(player.uniqueId) + lands.landsWithMember(player.uniqueId)
        val sheet = Sheet(locale, messages.render(locale, "gui.list.title"), 6, Material.LIME_STAINED_GLASS_PANE)
        sheet.paged(entries, page, { openList(player, it) }) { land ->
            ItemBuilder.of(if (land.owner == player.uniqueId) Material.GRASS_BLOCK else Material.OAK_SAPLING)
                .name(messages.render(locale, "gui.list.entry", "land" to land.name))
                .lore(messages.lines(locale, "gui.list.entry-lore", *info(land, player)))
                .build() to { click: Click ->
                if (click.button == MenuButton.RIGHT) {
                    closeMenu(click.player)
                    teleports.teleport(click.player, land)
                } else {
                    openMain(click.player, land.id)
                }
            }
        }
        if (entries.isEmpty()) sheet.set(22, icon(locale, Material.COBWEB, "gui.list.empty", "gui.list.empty-lore"))
        sheet.button(49, icon(locale, Material.COMPASS, "gui.main.visit", "gui.main.visit-lore")) { openVisits(it.player) }
        sheet.button(53, icon(locale, Material.BARRIER, "gui.close", null), sound = Sound.BLOCK_WOODEN_TRAPDOOR_CLOSE) {
            closeMenu(it.player)
        }
        sheet.open(player)
    }
    fun visitable(player: Player): List<Land> = lands.all()
        .filter { it.owner != player.uniqueId && it.setting(LandSetting.PUBLIC_VISITS) && player.uniqueId !in it.bans }
        .filter { !it.setting(LandSetting.DENY_VISITOR_ENTRY) || it.role(player.uniqueId) != LandRole.VISITOR }
        .sortedWith(compareBy({ Messages.name(it.owner).lowercase() }, { it.name.lowercase() }))

    fun openVisits(player: Player, page: Int = 0) {
        val locale = messages.locale(player)
        val entries = visitable(player)
        val sheet = Sheet(locale, messages.render(locale, "gui.visit.title"), 6, Material.CYAN_STAINED_GLASS_PANE)
        sheet.paged(entries, page, { openVisits(player, it) }) { land ->
            head(land.owner)
                .name(messages.render(locale, "gui.visit.entry", "land" to land.name))
                .lore(
                    messages.lines(
                        locale,
                        "gui.visit.entry-lore",
                        "owner" to Messages.name(land.owner),
                        "size" to land.size,
                        "online" to yesNo(locale, server.getPlayer(land.owner) != null),
                    ),
                )
                .build() to { click: Click ->
                closeMenu(click.player)
                teleports.teleport(click.player, land)
            }
        }
        if (entries.isEmpty()) sheet.set(22, icon(locale, Material.COBWEB, "gui.visit.empty", "gui.visit.empty-lore"))
        sheet.button(53, icon(locale, Material.BARRIER, "gui.close", null), sound = Sound.BLOCK_WOODEN_TRAPDOOR_CLOSE) {
            closeMenu(it.player)
        }
        sheet.open(player)
    }

    private enum class ToggleState { ON, OFF, DEFAULT_ON, DEFAULT_OFF, LOCKED }

    private class Toggle(val icon: ItemStack, val state: ToggleState, val action: (Click) -> Unit)

    private inner class Sheet(
        private val locale: Locale,
        private val title: Component,
        private val rows: Int,
        private val accent: Material,
    ) {
        private val slots = LinkedHashMap<Int, Pair<ItemStack, ((Click) -> Unit)?>>()

        fun set(slot: Int, item: ItemStack, handler: ((Click) -> Unit)? = null) {
            slots[slot] = item to handler
        }

        fun button(slot: Int, item: ItemStack, sound: Sound = Sound.UI_BUTTON_CLICK, handler: (Click) -> Unit) {
            set(slot, item) { click ->
                click.player.playSound(click.player.location, sound, 0.6f, 1.0f)
                handler(click)
            }
        }

        fun back(slot: Int, handler: (Click) -> Unit) {
            button(slot, icon(locale, Material.ARROW, "gui.back", null), Sound.ITEM_BOOK_PAGE_TURN, handler)
        }

        // icon row with its switch right below; up to seven per row pair, centred, with gaps when there are few
        fun toggles(toggles: List<Toggle>, firstRow: Int) {
            toggles.chunked(7).forEachIndexed { pair, group ->
                val row = firstRow + pair * 2
                val step = if (group.size <= 4) 2 else 1
                val firstColumn = 4 - (group.size - 1) * step / 2
                group.forEachIndexed { index, toggle ->
                    val slot = row * 9 + firstColumn + index * step
                    val sound = if (toggle.state == ToggleState.LOCKED) Sound.BLOCK_NOTE_BLOCK_BASS else Sound.BLOCK_LEVER_CLICK
                    button(slot, toggle.icon, sound) { toggle.action(it) }
                    button(slot + 9, switch(locale, toggle.state), sound) { toggle.action(it) }
                }
            }
        }

        fun <T> paged(entries: List<T>, page: Int, open: (Int) -> Unit, render: (T) -> Pair<ItemStack, (Click) -> Unit>) {
            val content = (1 until rows - 1).flatMap { row -> (1..7).map { row * 9 + it } }
            val pages = maxOf(1, (entries.size + content.size - 1) / content.size)
            val current = page.coerceIn(0, pages - 1)
            entries.drop(current * content.size).take(content.size).forEachIndexed { index, entry ->
                val (item, action) = render(entry)
                button(content[index], item) { action(it) }
            }
            val bottom = (rows - 1) * 9
            if (current >
                0
            ) {
                button(
                    bottom + 3,
                    icon(locale, Material.ARROW, "gui.previous", null, "page" to current, "pages" to pages),
                    Sound.ITEM_BOOK_PAGE_TURN,
                ) {
                    open(
                        current - 1,
                    )
                }
            }
            if (current <
                pages - 1
            ) {
                button(
                    bottom + 5,
                    icon(locale, Material.ARROW, "gui.next", null, "page" to current + 2, "pages" to pages),
                    Sound.ITEM_BOOK_PAGE_TURN,
                ) {
                    open(
                        current + 1,
                    )
                }
            }
        }

        fun open(player: Player) {
            val frame = ItemBuilder.of(Material.BLACK_STAINED_GLASS_PANE).hideTooltip().build()
            val accentPane = ItemBuilder.of(accent).hideTooltip().build()
            val last = rows * 9 - 1
            val spec = menu<Player, ItemStack>("landclaim", title, rows) {
                for (slot in 0..last) {
                    val entry = slots[slot]
                    val column = slot % 9
                    val border = slot < 9 || slot > last - 9 || column == 0 || column == 8
                    val corner = (slot < 9 || slot > last - 9) && (column == 0 || column == 8)
                    when {
                        entry != null -> item(slot, entry.first) { click -> entry.second?.invoke(click) }
                        corner -> item(slot, accentPane)
                        border -> item(slot, frame)
                    }
                }
            }
            menus.open(player, spec)
        }
    }

    private fun switch(locale: Locale, state: ToggleState): ItemStack {
        val (material, key) = when (state) {
            ToggleState.ON -> Material.LIME_STAINED_GLASS_PANE to "gui.switch.on"
            ToggleState.OFF -> Material.RED_STAINED_GLASS_PANE to "gui.switch.off"
            ToggleState.DEFAULT_ON -> Material.GREEN_STAINED_GLASS_PANE to "gui.switch.default-on"
            ToggleState.DEFAULT_OFF -> Material.GRAY_STAINED_GLASS_PANE to "gui.switch.default-off"
            ToggleState.LOCKED -> Material.LIGHT_GRAY_STAINED_GLASS_PANE to "gui.switch.locked"
        }
        return ItemBuilder.of(material).name(messages.render(locale, key)).build()
    }
    private fun <T> run(player: Player, future: CompletableFuture<T>, then: (T) -> Unit) {
        future.whenComplete { value, error ->
            scheduler.entity(player, {
                if (!player.isOnline) return@entity
                if (error != null) {
                    player.playSound(player.location, Sound.BLOCK_NOTE_BLOCK_BASS, 0.7f, 0.8f)
                    replies.failure(player, error)
                } else {
                    then(value)
                }
            })
        }
    }

    // closing via the runtime ends the session; a plain closeInventory() in a click handler gets re-rendered
    private fun closeMenu(player: Player) {
        menus.runtime.close(player, closeInventory = true)
    }

    private fun ask(player: Player, promptKey: String, complete: (String) -> Unit) {
        closeMenu(player)
        // closing the menu cancels pending chat input, so ask only once it is really closed
        scheduler.entityLater(player, 2, {
            menus.requestText(player, messages.render(player, promptKey), { text ->
                val value = text.trim()
                if (value.isEmpty() || value.equals("cancel", true) || value.equals("abbrechen", true)) {
                    messages.send(player, "gui.input.cancelled")
                } else {
                    complete(value)
                }
            })
        })
    }

    private fun icon(
        locale: Locale,
        material: Material,
        nameKey: String,
        loreKey: String?,
        vararg placeholders: Pair<String, Any?>,
    ): ItemStack {
        val builder = ItemBuilder.of(material).name(messages.render(locale, nameKey, *placeholders))
        if (loreKey != null) builder.lore(messages.lines(locale, loreKey, *placeholders))
        return builder.hide(DataComponentTypes.ATTRIBUTE_MODIFIERS).build()
    }

    private fun head(player: UUID): ItemBuilder =
        ItemBuilder.of(Material.PLAYER_HEAD).profile(server.createProfile(player, server.getOfflinePlayer(player).name))

    private fun permissionIcon(locale: Locale, permission: LandPermission, lore: List<Component>): ItemStack =
        ItemBuilder.of(permissionMaterial(permission))
            .name(messages.render(locale, "gui.permission.name", "permission" to permissionName(locale, permission)))
            .lore(lore)
            .hide(DataComponentTypes.ATTRIBUTE_MODIFIERS)
            .build()

    private fun accentFor(player: Player, land: Land): Material = when {
        land.owner == player.uniqueId -> Material.LIME_STAINED_GLASS_PANE
        land.role(player.uniqueId) != LandRole.VISITOR -> Material.LIGHT_BLUE_STAINED_GLASS_PANE
        else -> Material.RED_STAINED_GLASS_PANE
    }

    private fun flagMaterial(flag: LandFlag): Material = when (flag) {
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

    private fun settingMaterial(setting: LandSetting): Material = when (setting) {
        LandSetting.ENTRY_NOTIFICATIONS -> Material.BELL
        LandSetting.PUBLIC_MEMBER_LIST -> Material.WRITABLE_BOOK
        LandSetting.INHERIT_MEMBERS_ON_SPLIT -> Material.SHEARS
        LandSetting.DENY_VISITOR_ENTRY -> Material.IRON_DOOR
        LandSetting.PUBLIC_VISITS -> Material.COMPASS
    }

    private fun permissionMaterial(permission: LandPermission): Material = when (permission) {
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

    private fun roleMaterial(role: LandRole): Material = when (role) {
        LandRole.MANAGER -> Material.GOLDEN_HELMET
        LandRole.MEMBER -> Material.IRON_HELMET
        else -> Material.LEATHER_HELMET
    }

    private fun roleName(locale: Locale, role: LandRole): Component = messages.render(locale, "names.role.${role.name}")

    private fun permissionName(locale: Locale, permission: LandPermission): Component = messages.render(
        locale,
        "names.permission.${permission.name}",
    )

    private fun yesNo(locale: Locale, value: Boolean): Component = messages.render(locale, if (value) "names.yes" else "names.no")

    private fun stateName(locale: Locale, value: Boolean?): Component =
        messages.render(
            locale,
            when (value) {
                true -> "names.allowed"
                false -> "names.denied"
                null -> "names.default"
            },
        )
}
