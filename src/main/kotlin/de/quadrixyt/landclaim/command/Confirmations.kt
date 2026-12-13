package de.quadrixyt.landclaim.command

import de.quadrixyt.landclaim.config.LandClaimConfig
import java.time.Instant
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

class Confirmations(private val config: () -> LandClaimConfig) {
    private class Pending(val expires: Instant, val action: () -> Unit)

    private val pending = ConcurrentHashMap<UUID, Pending>()

    fun request(player: UUID, action: () -> Unit) {
        pending[player] = Pending(Instant.now().plus(config().claims.confirmationTimeout), action)
    }

    fun confirm(player: UUID): Boolean {
        val entry = pending.remove(player) ?: return false
        if (entry.expires.isBefore(Instant.now())) return false
        entry.action()
        return true
    }

    fun cancel(player: UUID): Boolean = pending.remove(player) != null

    fun forget(player: UUID) {
        pending.remove(player)
    }
}
