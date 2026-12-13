package de.quadrixyt.landclaim.claim

import java.util.UUID

data class Actor(val uuid: UUID?, val name: String) {
    companion object {
        val CONSOLE = Actor(null, "Console")
        val SYSTEM = Actor(null, "#landclaim")
    }
}
