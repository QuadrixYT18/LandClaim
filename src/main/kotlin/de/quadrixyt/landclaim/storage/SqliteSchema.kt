package de.quadrixyt.landclaim.storage

import de.quadrixyt.qavlen.storage.Database
import de.quadrixyt.qavlen.storage.Migrations

// SQLite starts at the state of MariaDB migration 6; later changes get new versions in both schemas
object SqliteSchema {
    fun migrate(database: Database): List<Int> = Migrations(database, "lc_schema_history")
        .add(
            1,
            "initial schema",
            """
            CREATE TABLE IF NOT EXISTS lc_lands (
                id TEXT NOT NULL PRIMARY KEY,
                owner TEXT NOT NULL,
                world TEXT NOT NULL,
                name TEXT NOT NULL,
                anchor_x INTEGER NOT NULL,
                anchor_z INTEGER NOT NULL,
                created_at INTEGER NOT NULL,
                version INTEGER NOT NULL DEFAULT 1,
                home_x REAL NULL,
                home_y REAL NULL,
                home_z REAL NULL,
                home_yaw REAL NULL,
                home_pitch REAL NULL
            )
            """.trimIndent(),
            "CREATE INDEX IF NOT EXISTS idx_lands_owner ON lc_lands (owner)",
            """
            CREATE TABLE IF NOT EXISTS lc_chunks (
                world TEXT NOT NULL,
                x INTEGER NOT NULL,
                z INTEGER NOT NULL,
                land_id TEXT NOT NULL REFERENCES lc_lands (id) ON DELETE RESTRICT,
                claimed_at INTEGER NOT NULL,
                PRIMARY KEY (world, x, z)
            )
            """.trimIndent(),
            "CREATE INDEX IF NOT EXISTS idx_chunks_land ON lc_chunks (land_id)",
            """
            CREATE TABLE IF NOT EXISTS lc_members (
                land_id TEXT NOT NULL REFERENCES lc_lands (id) ON DELETE CASCADE,
                player TEXT NOT NULL,
                role TEXT NOT NULL,
                PRIMARY KEY (land_id, player)
            )
            """.trimIndent(),
            "CREATE INDEX IF NOT EXISTS idx_members_player ON lc_members (player)",
            """
            CREATE TABLE IF NOT EXISTS lc_role_permissions (
                land_id TEXT NOT NULL REFERENCES lc_lands (id) ON DELETE CASCADE,
                role TEXT NOT NULL,
                permission TEXT NOT NULL,
                PRIMARY KEY (land_id, role, permission)
            )
            """.trimIndent(),
            """
            CREATE TABLE IF NOT EXISTS lc_roles (
                land_id TEXT NOT NULL REFERENCES lc_lands (id) ON DELETE CASCADE,
                role TEXT NOT NULL,
                customized INTEGER NOT NULL,
                PRIMARY KEY (land_id, role)
            )
            """.trimIndent(),
            """
            CREATE TABLE IF NOT EXISTS lc_member_permissions (
                land_id TEXT NOT NULL REFERENCES lc_lands (id) ON DELETE CASCADE,
                player TEXT NOT NULL,
                permission TEXT NOT NULL,
                allowed INTEGER NOT NULL,
                PRIMARY KEY (land_id, player, permission)
            )
            """.trimIndent(),
            """
            CREATE TABLE IF NOT EXISTS lc_flags (
                land_id TEXT NOT NULL REFERENCES lc_lands (id) ON DELETE CASCADE,
                flag TEXT NOT NULL,
                value INTEGER NOT NULL,
                PRIMARY KEY (land_id, flag)
            )
            """.trimIndent(),
            """
            CREATE TABLE IF NOT EXISTS lc_settings (
                land_id TEXT NOT NULL REFERENCES lc_lands (id) ON DELETE CASCADE,
                setting TEXT NOT NULL,
                value INTEGER NOT NULL,
                PRIMARY KEY (land_id, setting)
            )
            """.trimIndent(),
            """
            CREATE TABLE IF NOT EXISTS lc_bans (
                land_id TEXT NOT NULL REFERENCES lc_lands (id) ON DELETE CASCADE,
                player TEXT NOT NULL,
                PRIMARY KEY (land_id, player)
            )
            """.trimIndent(),
            """
            CREATE TABLE IF NOT EXISTS lc_audit (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                created_at INTEGER NOT NULL,
                actor TEXT NULL,
                actor_name TEXT NOT NULL,
                action TEXT NOT NULL,
                world TEXT NULL,
                x INTEGER NOT NULL,
                y INTEGER NOT NULL,
                z INTEGER NOT NULL,
                land_id TEXT NULL,
                before_data TEXT NULL,
                after_data TEXT NULL,
                item_data TEXT NULL,
                amount INTEGER NOT NULL,
                restorability TEXT NOT NULL,
                details TEXT NULL,
                rolled_back_by INTEGER NULL,
                before_tile TEXT NULL
            )
            """.trimIndent(),
            "CREATE INDEX IF NOT EXISTS idx_audit_time ON lc_audit (created_at)",
            "CREATE INDEX IF NOT EXISTS idx_audit_actor ON lc_audit (actor, created_at)",
            "CREATE INDEX IF NOT EXISTS idx_audit_position ON lc_audit (world, x, z, y)",
            "CREATE INDEX IF NOT EXISTS idx_audit_land ON lc_audit (land_id, created_at)",
            """
            CREATE TABLE IF NOT EXISTS lc_rollback_jobs (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                kind TEXT NOT NULL,
                status TEXT NOT NULL,
                created_at INTEGER NOT NULL,
                finished_at INTEGER NULL,
                creator TEXT NULL,
                creator_name TEXT NOT NULL,
                parameters TEXT NOT NULL,
                undo_of INTEGER NULL,
                total INTEGER NOT NULL,
                applied INTEGER NOT NULL DEFAULT 0,
                skipped INTEGER NOT NULL DEFAULT 0,
                failed INTEGER NOT NULL DEFAULT 0,
                error TEXT NULL,
                server_id TEXT NOT NULL DEFAULT 'default'
            )
            """.trimIndent(),
            "CREATE INDEX IF NOT EXISTS idx_jobs_status ON lc_rollback_jobs (status)",
            "CREATE INDEX IF NOT EXISTS idx_jobs_created ON lc_rollback_jobs (created_at)",
            """
            CREATE TABLE IF NOT EXISTS lc_rollback_entries (
                job_id INTEGER NOT NULL REFERENCES lc_rollback_jobs (id) ON DELETE CASCADE,
                audit_id INTEGER NOT NULL,
                state TEXT NOT NULL,
                world TEXT NOT NULL,
                x INTEGER NOT NULL,
                y INTEGER NOT NULL,
                z INTEGER NOT NULL,
                target_data TEXT NULL,
                expected_data TEXT NULL,
                previous_data TEXT NULL,
                item_data TEXT NULL,
                amount INTEGER NOT NULL,
                container_mode TEXT NULL,
                reason TEXT NULL,
                kind TEXT NOT NULL DEFAULT 'BLOCK',
                target_tile TEXT NULL,
                previous_tile TEXT NULL,
                PRIMARY KEY (job_id, audit_id)
            )
            """.trimIndent(),
            "CREATE INDEX IF NOT EXISTS idx_entries_state ON lc_rollback_entries (job_id, state, world, x, z, y, audit_id)",
            """
            CREATE TABLE IF NOT EXISTS lc_sync_log (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                land_id TEXT NOT NULL,
                server_id TEXT NOT NULL,
                created_at INTEGER NOT NULL
            )
            """.trimIndent(),
            "CREATE INDEX IF NOT EXISTS idx_sync_created ON lc_sync_log (created_at)",
            """
            CREATE TABLE IF NOT EXISTS lc_players (
                player TEXT NOT NULL PRIMARY KEY,
                name TEXT NOT NULL,
                last_seen INTEGER NOT NULL
            )
            """.trimIndent(),
            "CREATE INDEX IF NOT EXISTS idx_players_seen ON lc_players (last_seen)",
        )
        .migrate()
}
