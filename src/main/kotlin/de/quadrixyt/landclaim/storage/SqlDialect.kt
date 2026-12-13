package de.quadrixyt.landclaim.storage

import de.quadrixyt.qavlen.storage.DatabaseType

enum class SqlDialect {
    MARIADB,
    SQLITE,
    ;

    // SQLite has no DELETE ... LIMIT; it deletes in one go instead of in chunks
    fun deleteLimit(rows: Int): String = if (this == SQLITE) "" else " LIMIT $rows"

    fun insertIgnore(): String = if (this == SQLITE) "INSERT OR IGNORE" else "INSERT IGNORE"

    /** `INSERT` that replaces [update] columns of an existing row with the same [key]. */
    fun upsert(table: String, columns: List<String>, key: String, update: List<String>): String {
        val insert = "INSERT INTO $table (${columns.joinToString()}) VALUES (${columns.joinToString { "?" }})"
        return if (this == SQLITE) {
            "$insert ON CONFLICT($key) DO UPDATE SET ${update.joinToString { "$it = excluded.$it" }}"
        } else {
            "$insert ON DUPLICATE KEY UPDATE ${update.joinToString { "$it = VALUES($it)" }}"
        }
    }

    companion object {
        fun of(type: DatabaseType): SqlDialect = if (type == DatabaseType.SQLITE) SQLITE else MARIADB
    }
}
