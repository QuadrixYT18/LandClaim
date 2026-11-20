package de.quadrixyt.landclaim.command

import de.quadrixyt.landclaim.claim.LandRejection
import de.quadrixyt.landclaim.message.Messages
import de.quadrixyt.landclaim.storage.ConcurrentLandModificationException
import net.kyori.adventure.audience.Audience
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CompletionException
import java.util.logging.Level
import java.util.logging.Logger

/** Turns the outcome of an asynchronous land operation into messages. */
class Replies(private val messages: Messages, private val logger: Logger) {
    fun <T> handle(audience: Audience, future: CompletableFuture<T>, onSuccess: (T) -> Unit) {
        future.whenComplete { value, error ->
            if (error == null) {
                onSuccess(value)
            } else {
                failure(audience, error)
            }
        }
    }

    fun failure(audience: Audience, error: Throwable) {
        val cause = if (error is CompletionException && error.cause != null) error.cause!! else error
        when (cause) {
            is LandRejection -> messages.send(audience, cause.key, cause.placeholders)
            is ConcurrentLandModificationException -> {
                logger.warning("Land change rejected by the database: ${cause.message}")
                messages.send(audience, "error.conflict")
            }
            else -> {
                logger.log(Level.SEVERE, "Land operation failed; nothing was changed", cause)
                messages.send(audience, "error.database")
            }
        }
    }
}
