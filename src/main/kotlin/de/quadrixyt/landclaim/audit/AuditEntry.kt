package de.quadrixyt.landclaim.audit

data class AuditEntry(val id: Long, val record: AuditRecord, val rolledBackBy: Long?)
