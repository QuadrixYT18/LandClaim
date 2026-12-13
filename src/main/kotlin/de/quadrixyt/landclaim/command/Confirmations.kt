package de.quadrixyt.landclaim.command

import de.quadrixyt.landclaim.config.LandClaimConfig
import java.time.Instant
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/** Actions waiting for `/claim confirm`. One pending action per player; a new request replaces the previous one. */
class Confirmations(private val config: () -> LandClaimConfig) {
    private class Pending(val expires: Instant, val action: () -> Unit)

    private val pending = ConcurrentHashMap<UUID, Pending>()

    fun request(player: UUID, action: () -> Unit) {
        pending[player] = Pending(Instant.now().plus(config().claims.confirmationTimeout), action)
    }

    /** Runs and removes the pending action. Returns false if there is none or it expired. */
    fun confirm(player: UUID): Boolean {
        val entry = pending.remove(player) ?: return false
        if (entry.expires.isBefore(Instant.now())) return false
        entry.action()
        return true
    }

    /** Drops the pending action; returns whether there was one. */
    fun cancel(player: UUID): Boolean = pending.remove(player) != null

    fun forget(player: UUID) {
        pending.remove(player)
    }
}
