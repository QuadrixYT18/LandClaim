package de.quadrixyt.landclaim.claim.limit

import java.util.UUID
import java.util.concurrent.CompletableFuture

fun interface OfflinePermissionLookup {
    fun permissions(uuid: UUID): CompletableFuture<Map<String, Boolean>>
}
