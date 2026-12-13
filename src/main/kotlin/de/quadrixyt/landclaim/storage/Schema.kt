package de.quadrixyt.landclaim.storage

import de.quadrixyt.qavlen.storage.Database
import de.quadrixyt.qavlen.storage.Migrations

object Schema {
    private const val TABLE_OPTIONS = "ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin"

    fun migrate(database: Database, dialect: SqlDialect): List<Int> =
        if (dialect == SqlDialect.SQLITE) SqliteSchema.migrate(database) else migrateMariaDb(database)

    // applied MariaDB migrations must never change (checksums); add new versions instead
    private fun migrateMariaDb(database: Database): List<Int> = Migrations(database, "lc_schema_history")
        .add(
            1,
            "lands and chunks",
            """
            CREATE TABLE IF NOT EXISTS lc_lands (
                id CHAR(36) NOT NULL PRIMARY KEY,
                owner CHAR(36) NOT NULL,
                world CHAR(36) NOT NULL,
                name VARCHAR(64) NOT NULL,
                anchor_x INT NOT NULL,
                anchor_z INT NOT NULL,
                created_at BIGINT NOT NULL,
                INDEX idx_lands_owner (owner)
            ) $TABLE_OPTIONS
            """.trimIndent(),
            """
            CREATE TABLE IF NOT EXISTS lc_chunks (
                world CHAR(36) NOT NULL,
                x INT NOT NULL,
                z INT NOT NULL,
                land_id CHAR(36) NOT NULL,
                claimed_at BIGINT NOT NULL,
                PRIMARY KEY (world, x, z),
                INDEX idx_chunks_land (land_id),
                CONSTRAINT fk_chunks_land FOREIGN KEY (land_id) REFERENCES lc_lands (id) ON DELETE RESTRICT
            ) $TABLE_OPTIONS
            """.trimIndent(),
        )
        .add(
            2,
            "members, roles, permissions, flags and settings",
            """
            CREATE TABLE IF NOT EXISTS lc_members (
                land_id CHAR(36) NOT NULL,
                player CHAR(36) NOT NULL,
                role VARCHAR(16) NOT NULL,
                PRIMARY KEY (land_id, player),
                INDEX idx_members_player (player),
                CONSTRAINT fk_members_land FOREIGN KEY (land_id) REFERENCES lc_lands (id) ON DELETE CASCADE
            ) $TABLE_OPTIONS
            """.trimIndent(),
            """
            CREATE TABLE IF NOT EXISTS lc_role_permissions (
                land_id CHAR(36) NOT NULL,
                role VARCHAR(16) NOT NULL,
                permission VARCHAR(32) NOT NULL,
                PRIMARY KEY (land_id, role, permission),
                CONSTRAINT fk_role_permissions_land FOREIGN KEY (land_id) REFERENCES lc_lands (id) ON DELETE CASCADE
            ) $TABLE_OPTIONS
            """.trimIndent(),
            """
            CREATE TABLE IF NOT EXISTS lc_roles (
                land_id CHAR(36) NOT NULL,
                role VARCHAR(16) NOT NULL,
                customized BOOLEAN NOT NULL,
                PRIMARY KEY (land_id, role),
                CONSTRAINT fk_roles_land FOREIGN KEY (land_id) REFERENCES lc_lands (id) ON DELETE CASCADE
            ) $TABLE_OPTIONS
            """.trimIndent(),
            """
            CREATE TABLE IF NOT EXISTS lc_member_permissions (
                land_id CHAR(36) NOT NULL,
                player CHAR(36) NOT NULL,
                permission VARCHAR(32) NOT NULL,
                allowed BOOLEAN NOT NULL,
                PRIMARY KEY (land_id, player, permission),
                CONSTRAINT fk_member_permissions_land FOREIGN KEY (land_id) REFERENCES lc_lands (id) ON DELETE CASCADE
            ) $TABLE_OPTIONS
            """.trimIndent(),
            """
            CREATE TABLE IF NOT EXISTS lc_flags (
                land_id CHAR(36) NOT NULL,
                flag VARCHAR(32) NOT NULL,
                value BOOLEAN NOT NULL,
                PRIMARY KEY (land_id, flag),
                CONSTRAINT fk_flags_land FOREIGN KEY (land_id) REFERENCES lc_lands (id) ON DELETE CASCADE
            ) $TABLE_OPTIONS
            """.trimIndent(),
            """
            CREATE TABLE IF NOT EXISTS lc_settings (
                land_id CHAR(36) NOT NULL,
                setting VARCHAR(32) NOT NULL,
                value BOOLEAN NOT NULL,
                PRIMARY KEY (land_id, setting),
                CONSTRAINT fk_settings_land FOREIGN KEY (land_id) REFERENCES lc_lands (id) ON DELETE CASCADE
            ) $TABLE_OPTIONS
            """.trimIndent(),
        )
        .add(
            3,
            "audit log and rollback jobs",
            """
            CREATE TABLE IF NOT EXISTS lc_audit (
                id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
                created_at BIGINT NOT NULL,
                actor CHAR(36) NULL,
                actor_name VARCHAR(64) NOT NULL,
                action VARCHAR(24) NOT NULL,
                world CHAR(36) NULL,
                x INT NOT NULL,
                y INT NOT NULL,
                z INT NOT NULL,
                land_id CHAR(36) NULL,
                before_data TEXT NULL,
                after_data TEXT NULL,
                item_data MEDIUMTEXT NULL,
                amount INT NOT NULL,
                restorability VARCHAR(8) NOT NULL,
                details VARCHAR(1024) NULL,
                rolled_back_by BIGINT NULL,
                INDEX idx_audit_time (created_at),
                INDEX idx_audit_actor (actor, created_at),
                INDEX idx_audit_position (world, x, z, y),
                INDEX idx_audit_land (land_id, created_at)
            ) $TABLE_OPTIONS
            """.trimIndent(),
            """
            CREATE TABLE IF NOT EXISTS lc_rollback_jobs (
                id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
                kind VARCHAR(16) NOT NULL,
                status VARCHAR(16) NOT NULL,
                created_at BIGINT NOT NULL,
                finished_at BIGINT NULL,
                creator CHAR(36) NULL,
                creator_name VARCHAR(64) NOT NULL,
                parameters VARCHAR(1024) NOT NULL,
                undo_of BIGINT NULL,
                total INT NOT NULL,
                applied INT NOT NULL DEFAULT 0,
                skipped INT NOT NULL DEFAULT 0,
                failed INT NOT NULL DEFAULT 0,
                error VARCHAR(1024) NULL,
                INDEX idx_jobs_status (status),
                INDEX idx_jobs_created (created_at)
            ) $TABLE_OPTIONS
            """.trimIndent(),
            """
            CREATE TABLE IF NOT EXISTS lc_rollback_entries (
                job_id BIGINT NOT NULL,
                audit_id BIGINT NOT NULL,
                state VARCHAR(16) NOT NULL,
                world CHAR(36) NOT NULL,
                x INT NOT NULL,
                y INT NOT NULL,
                z INT NOT NULL,
                target_data TEXT NULL,
                expected_data TEXT NULL,
                previous_data TEXT NULL,
                item_data MEDIUMTEXT NULL,
                amount INT NOT NULL,
                container_mode VARCHAR(16) NULL,
                reason VARCHAR(64) NULL,
                PRIMARY KEY (job_id, audit_id),
                INDEX idx_entries_state (job_id, state, world, x, z, y, audit_id),
                CONSTRAINT fk_entries_job FOREIGN KEY (job_id) REFERENCES lc_rollback_jobs (id) ON DELETE CASCADE
            ) $TABLE_OPTIONS
            """.trimIndent(),
        )
        .add(
            4,
            "block entity data, entity rollback, multi-server sync",
            "ALTER TABLE lc_audit ADD COLUMN IF NOT EXISTS before_tile MEDIUMTEXT NULL",
            "ALTER TABLE lc_rollback_entries ADD COLUMN IF NOT EXISTS kind VARCHAR(16) NOT NULL DEFAULT 'BLOCK'",
            "ALTER TABLE lc_rollback_entries ADD COLUMN IF NOT EXISTS target_tile MEDIUMTEXT NULL",
            "ALTER TABLE lc_rollback_entries ADD COLUMN IF NOT EXISTS previous_tile MEDIUMTEXT NULL",
            "ALTER TABLE lc_rollback_entries MODIFY COLUMN target_data MEDIUMTEXT NULL",
            "ALTER TABLE lc_rollback_entries MODIFY COLUMN previous_data MEDIUMTEXT NULL",
            "ALTER TABLE lc_audit MODIFY COLUMN before_data MEDIUMTEXT NULL",
            "ALTER TABLE lc_rollback_jobs ADD COLUMN IF NOT EXISTS server_id VARCHAR(64) NOT NULL DEFAULT 'default'",
            "ALTER TABLE lc_lands ADD COLUMN IF NOT EXISTS version BIGINT NOT NULL DEFAULT 1",
            """
            CREATE TABLE IF NOT EXISTS lc_sync_log (
                id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
                land_id CHAR(36) NOT NULL,
                server_id VARCHAR(64) NOT NULL,
                created_at BIGINT NOT NULL,
                INDEX idx_sync_created (created_at)
            ) $TABLE_OPTIONS
            """.trimIndent(),
        )
        .add(
            5,
            "land homes and ban lists",
            "ALTER TABLE lc_lands ADD COLUMN IF NOT EXISTS home_x DOUBLE NULL",
            "ALTER TABLE lc_lands ADD COLUMN IF NOT EXISTS home_y DOUBLE NULL",
            "ALTER TABLE lc_lands ADD COLUMN IF NOT EXISTS home_z DOUBLE NULL",
            "ALTER TABLE lc_lands ADD COLUMN IF NOT EXISTS home_yaw FLOAT NULL",
            "ALTER TABLE lc_lands ADD COLUMN IF NOT EXISTS home_pitch FLOAT NULL",
            """
            CREATE TABLE IF NOT EXISTS lc_bans (
                land_id CHAR(36) NOT NULL,
                player CHAR(36) NOT NULL,
                PRIMARY KEY (land_id, player),
                CONSTRAINT fk_bans_land FOREIGN KEY (land_id) REFERENCES lc_lands (id) ON DELETE CASCADE
            ) $TABLE_OPTIONS
            """.trimIndent(),
        )
        .add(
            6,
            "player activity",
            """
            CREATE TABLE IF NOT EXISTS lc_players (
                player CHAR(36) NOT NULL PRIMARY KEY,
                name VARCHAR(32) NOT NULL,
                last_seen BIGINT NOT NULL,
                INDEX idx_players_seen (last_seen)
            ) $TABLE_OPTIONS
            """.trimIndent(),
        )
        .migrate()
}
