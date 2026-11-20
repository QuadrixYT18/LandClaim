package de.quadrixyt.landclaim.storage

import java.sql.ResultSet
import java.util.UUID

internal fun ResultSet.uuid(column: String): UUID = UUID.fromString(getString(column))

internal fun ResultSet.uuidOrNull(column: String): UUID? = getString(column)?.let(UUID::fromString)

internal fun ResultSet.longOrNull(column: String): Long? = getLong(column).takeUnless { wasNull() }

internal inline fun <reified E : Enum<E>> ResultSet.enumOrNull(column: String): E? =
    getString(column)?.let { value -> enumValues<E>().firstOrNull { it.name == value } }
