//! SQLite schema definitions and versioned migrations for `drive-core`.

use rusqlite::{Connection, TransactionBehavior};

use crate::error::DriveError;
use crate::models::current_timestamp_secs;

pub const LATEST_SCHEMA_VERSION: i64 = 3;

const MIGRATIONS_TABLE_SQL: &str = r#"
CREATE TABLE IF NOT EXISTS schema_migrations (
    version    INTEGER PRIMARY KEY,
    applied_at INTEGER NOT NULL
);
"#;

const V1_SCHEMA_SQL: &str = r#"
CREATE TABLE IF NOT EXISTS folders (
    id              TEXT PRIMARY KEY,
    parent_id       TEXT REFERENCES folders(id) ON DELETE CASCADE,
    name            TEXT NOT NULL,
    source_kind     TEXT NOT NULL,
    source_chat_id  INTEGER,
    source_topic_id INTEGER,
    created_at      INTEGER NOT NULL,
    updated_at      INTEGER NOT NULL
);

CREATE INDEX IF NOT EXISTS idx_folders_parent_id
    ON folders(parent_id);

-- Enforce unique sibling folder names, handling root (parent_id IS NULL) cleanly.
CREATE UNIQUE INDEX IF NOT EXISTS idx_folders_root_name
    ON folders(name) WHERE parent_id IS NULL;

CREATE UNIQUE INDEX IF NOT EXISTS idx_folders_child_name
    ON folders(parent_id, name) WHERE parent_id IS NOT NULL;

CREATE TABLE IF NOT EXISTS files (
    id                      TEXT PRIMARY KEY,
    folder_id               TEXT REFERENCES folders(id) ON DELETE SET NULL,
    name                    TEXT NOT NULL,
    mime_type               TEXT NOT NULL,
    size_bytes              INTEGER NOT NULL CHECK (size_bytes >= 0),
    telegram_chat_id        INTEGER NOT NULL,
    telegram_message_id     INTEGER NOT NULL,
    telegram_file_unique_id TEXT,
    sha256                  TEXT,
    is_encrypted            INTEGER NOT NULL DEFAULT 0 CHECK (is_encrypted IN (0, 1)),
    manifest_json           TEXT,
    created_at              INTEGER NOT NULL,
    updated_at              INTEGER NOT NULL
);

CREATE INDEX IF NOT EXISTS idx_files_folder_id
    ON files(folder_id);

CREATE INDEX IF NOT EXISTS idx_files_updated_at
    ON files(updated_at DESC);

CREATE INDEX IF NOT EXISTS idx_files_telegram_ref
    ON files(telegram_chat_id, telegram_message_id);

CREATE VIRTUAL TABLE IF NOT EXISTS files_fts USING fts5(
    name,
    mime_type,
    content='files',
    content_rowid='rowid'
);

CREATE TRIGGER IF NOT EXISTS files_ai AFTER INSERT ON files BEGIN
    INSERT INTO files_fts(rowid, name, mime_type)
    VALUES (new.rowid, new.name, new.mime_type);
END;

CREATE TRIGGER IF NOT EXISTS files_ad AFTER DELETE ON files BEGIN
    INSERT INTO files_fts(files_fts, rowid, name, mime_type)
    VALUES ('delete', old.rowid, old.name, old.mime_type);
END;

CREATE TRIGGER IF NOT EXISTS files_au AFTER UPDATE OF name, mime_type ON files BEGIN
    INSERT INTO files_fts(files_fts, rowid, name, mime_type)
    VALUES ('delete', old.rowid, old.name, old.mime_type);
    INSERT INTO files_fts(rowid, name, mime_type)
    VALUES (new.rowid, new.name, new.mime_type);
END;

CREATE TABLE IF NOT EXISTS transfer_queue (
    id                TEXT PRIMARY KEY,
    direction         TEXT NOT NULL CHECK (direction IN ('upload', 'download')),
    status            TEXT NOT NULL CHECK (
        status IN ('queued', 'running', 'paused', 'rate_limited', 'completed', 'failed', 'cancelled')
    ),
    local_path        TEXT NOT NULL,
    target_folder_id  TEXT,
    file_id           TEXT,
    file_name         TEXT NOT NULL,
    total_bytes       INTEGER NOT NULL CHECK (total_bytes >= 0),
    transferred_bytes INTEGER NOT NULL DEFAULT 0 CHECK (transferred_bytes >= 0),
    priority          INTEGER NOT NULL DEFAULT 0,
    retry_count       INTEGER NOT NULL DEFAULT 0 CHECK (retry_count >= 0),
    next_retry_at     INTEGER,
    last_error        TEXT,
    created_at        INTEGER NOT NULL,
    updated_at        INTEGER NOT NULL
);

CREATE INDEX IF NOT EXISTS idx_transfer_queue_dispatch
    ON transfer_queue(direction, status, next_retry_at, priority DESC, created_at ASC);

CREATE TABLE IF NOT EXISTS settings (
    key        TEXT PRIMARY KEY,
    value      TEXT NOT NULL,
    updated_at INTEGER NOT NULL
);
"#;

const V2_SCHEMA_SQL: &str = r#"
ALTER TABLE files ADD COLUMN encrypted_size_bytes INTEGER
    CHECK (encrypted_size_bytes IS NULL OR encrypted_size_bytes >= 0);

ALTER TABLE transfer_queue ADD COLUMN encrypt_vault INTEGER NOT NULL DEFAULT 0
    CHECK (encrypt_vault IN (0, 1));

CREATE TABLE IF NOT EXISTS playback_positions (
    file_id     TEXT PRIMARY KEY REFERENCES files(id) ON DELETE CASCADE,
    position_ms INTEGER NOT NULL CHECK (position_ms >= 0),
    duration_ms INTEGER NOT NULL CHECK (duration_ms >= 0),
    updated_at  INTEGER NOT NULL
);

CREATE INDEX IF NOT EXISTS idx_playback_positions_updated_at
    ON playback_positions(updated_at DESC);

CREATE INDEX IF NOT EXISTS idx_files_is_encrypted
    ON files(is_encrypted, updated_at DESC);
"#;

const V3_SCHEMA_SQL: &str = r#"
ALTER TABLE transfer_queue ADD COLUMN upload_file_id INTEGER;
ALTER TABLE transfer_queue ADD COLUMN uploaded_parts_json TEXT;
ALTER TABLE transfer_queue ADD COLUMN next_part_index INTEGER NOT NULL DEFAULT 0;
"#;

/// Applies pending schema migrations inside an immediate transaction.
pub fn run_migrations(conn: &mut Connection) -> Result<(), DriveError> {
    conn.execute_batch(MIGRATIONS_TABLE_SQL)?;

    let tx = conn.transaction_with_behavior(TransactionBehavior::Immediate)?;
    let current_version: i64 =
        tx.query_row("SELECT COALESCE(MAX(version), 0) FROM schema_migrations", [], |row| {
            row.get(0)
        })?;

    if current_version < 1 {
        tx.execute_batch(V1_SCHEMA_SQL)?;
        tx.execute(
            "INSERT INTO schema_migrations (version, applied_at) VALUES (?1, ?2)",
            rusqlite::params![1_i64, current_timestamp_secs()],
        )?;
    }

    if current_version < 2 {
        tx.execute_batch(V2_SCHEMA_SQL)?;
        tx.execute(
            "INSERT INTO schema_migrations (version, applied_at) VALUES (?1, ?2)",
            rusqlite::params![2_i64, current_timestamp_secs()],
        )?;
    }

    if current_version < 3 {
        tx.execute_batch(V3_SCHEMA_SQL)?;
        tx.execute(
            "INSERT INTO schema_migrations (version, applied_at) VALUES (?1, ?2)",
            rusqlite::params![3_i64, current_timestamp_secs()],
        )?;
    }

    tx.commit()?;
    Ok(())
}
