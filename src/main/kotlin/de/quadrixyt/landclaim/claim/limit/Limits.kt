package de.quadrixyt.landclaim.claim.limit

data class Limits(val lands: Int, val chunks: Int, val bypass: Boolean = false) {
    fun allowsLands(count: Int): Boolean = bypass || lands < 0 || count <= lands

    fun allowsChunks(count: Int): Boolean = bypass || chunks < 0 || count <= chunks

    companion object {
        const val UNLIMITED = -1
    }
}
