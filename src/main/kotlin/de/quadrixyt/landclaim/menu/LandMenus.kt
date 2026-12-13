package de.quadrixyt.landclaim.menu

import de.quadrixyt.landclaim.land.Land
import de.quadrixyt.landclaim.land.LandRole
import org.bukkit.entity.Player
import java.util.UUID

class LandMenus(context: MenuContext) {
    private val main = MainMenu(context, this)
    private val members = MemberMenu(context, this)
    private val bans = BanMenu(context, this)
    private val roles = RoleMenu(context, this)
    private val flags = FlagMenu(context, this)
    private val settings = SettingsMenu(context, this)
    private val list = LandListMenu(context, this)
    private val visits = VisitMenu(context)

    fun openMain(player: Player, landId: UUID) = main.open(player, landId)

    fun openMembers(player: Player, landId: UUID) = members.openList(player, landId)

    fun openMember(player: Player, landId: UUID, member: UUID) = members.openMember(player, landId, member)

    fun openBans(player: Player, landId: UUID) = bans.open(player, landId)

    fun openRoles(player: Player, landId: UUID) = roles.openRoles(player, landId)

    fun openRole(player: Player, landId: UUID, role: LandRole) = roles.openRole(player, landId, role)

    fun openFlags(player: Player, landId: UUID) = flags.open(player, landId)

    fun openSettings(player: Player, landId: UUID) = settings.open(player, landId)

    fun openList(player: Player) = list.open(player)

    fun openVisits(player: Player) = visits.open(player)

    fun visitable(player: Player): List<Land> = visits.visitable(player)

    fun rename(player: Player, landId: UUID) = main.rename(player, landId)
}
