//! Local-first SQLite index, FTS5 search engine, and persistent transfer queue.

pub mod schema;

use std::collections::HashSet;
use std::path::Path;
use std::sync::{Arc, Mutex, MutexGuard};
use std::time::Duration;

use rusqlite::types::Type;
use rusqlite::{params, Connection, OptionalExtension, Row};

use crate::error::DriveError;
use crate::models::{
    current_timestamp_secs, ContinueWatchingEntry, FileNode, FileSortField, FolderDeleteSummary,
    FolderNode, MediaFilter, PlaybackPosition, SortOrder, StorageBreakdown, StorageSource,
    TransferDirection, TransferStatus, TransferTask,
};

const BUSY_TIMEOUT_MS: u64 = 5000;

const FOLDER_COLUMNS: &str =
    "id, parent_id, name, source_kind, source_chat_id, source_topic_id, created_at, updated_at";

const FILE_COLUMNS: &str =
    "id, folder_id, name, mime_type, size_bytes, telegram_chat_id, telegram_message_id, \
     telegram_file_unique_id, sha256, is_encrypted, encrypted_size_bytes, manifest_json, \
     created_at, updated_at";

const TRANSFER_COLUMNS: &str =
    "id, direction, status, local_path, target_folder_id, file_id, file_name, total_bytes, \
     transferred_bytes, priority, retry_count, next_retry_at, last_error, encrypt_vault, \
     created_at, updated_at";

/// Thread-safe handle to the local SQLite database.
///
/// Connections are guarded by a `Mutex` and never held across `.await` points.
#[derive(Clone)]
pub struct Database {
    conn: Arc<Mutex<Connection>>,
}

impl Database {
    /// Opens (or creates) a file-backed SQLite database with WAL mode and runs migrations.
    pub fn open(path: impl AsRef<Path>) -> Result<Self, DriveError> {
        let mut conn = Connection::open(path)?;
        configure_and_migrate(&mut conn)?;
        Ok(Self {
            conn: Arc::new(Mutex::new(conn)),
        })
    }

    /// Opens an isolated in-memory SQLite database with all migrations applied (ideal for tests).
    pub fn open_in_memory() -> Result<Self, DriveError> {
        let mut conn = Connection::open_in_memory()?;
        configure_and_migrate(&mut conn)?;
        Ok(Self {
            conn: Arc::new(Mutex::new(conn)),
        })
    }

    /// Returns the active SQLite `journal_mode` pragma value (e.g., `"wal"` or `"memory"`).
    pub fn journal_mode(&self) -> Result<String, DriveError> {
        let conn = self.lock_conn()?;
        let mode: String = conn.query_row("PRAGMA journal_mode;", [], |row| row.get(0))?;
        Ok(mode)
    }

    /// Returns the highest applied schema migration version.
    pub fn schema_version(&self) -> Result<i64, DriveError> {
        let conn = self.lock_conn()?;
        let version: i64 =
            conn.query_row("SELECT COALESCE(MAX(version), 0) FROM schema_migrations", [], |row| {
                row.get(0)
            })?;
        Ok(version)
    }

    /// Returns total count of indexed folders.
    pub fn count_folders(&self) -> Result<u64, DriveError> {
        let conn = self.lock_conn()?;
        let count: i64 = conn.query_row("SELECT COUNT(*) FROM folders", [], |row| row.get(0))?;
        Ok(u64::try_from(count).unwrap_or(0))
    }

    /// Returns total count of indexed files.
    pub fn count_files(&self) -> Result<u64, DriveError> {
        let conn = self.lock_conn()?;
        let count: i64 = conn.query_row("SELECT COUNT(*) FROM files", [], |row| row.get(0))?;
        Ok(u64::try_from(count).unwrap_or(0))
    }

    /// Returns count of queued, running, paused, or rate-limited transfers.
    pub fn count_pending_transfers(&self) -> Result<u64, DriveError> {
        let conn = self.lock_conn()?;
        let count: i64 = conn.query_row(
            "SELECT COUNT(*) FROM transfer_queue
             WHERE status IN ('queued', 'running', 'paused', 'rate_limited')",
            [],
            |row| row.get(0),
        )?;
        Ok(u64::try_from(count).unwrap_or(0))
    }

    // -------------------------------------------------------------------------
    // Folders
    // -------------------------------------------------------------------------

    /// Inserts or updates a folder record, guarding against empty fields and hierarchy cycles.
    pub fn upsert_folder(&self, folder: &FolderNode) -> Result<(), DriveError> {
        if folder.id.trim().is_empty() {
            return Err(DriveError::InvalidInput("folder id must not be empty".into()));
        }
        if folder.name.trim().is_empty() {
            return Err(DriveError::InvalidInput("folder name must not be empty".into()));
        }

        let conn = self.lock_conn()?;

        if let Some(ref parent_id) = folder.parent_id {
            if parent_id.trim().is_empty() {
                return Err(DriveError::InvalidInput(
                    "parent_id must not be empty when specified".into(),
                ));
            }
            if parent_id == &folder.id {
                return Err(DriveError::InvalidInput(
                    "folder cannot be its own parent".into(),
                ));
            }
            ensure_no_folder_cycle(&conn, &folder.id, parent_id)?;
        }

        let (source_kind, source_chat_id, source_topic_id) = encode_storage_source(&folder.source);

        conn.execute(
            "INSERT INTO folders (
                id, parent_id, name, source_kind, source_chat_id, source_topic_id, created_at, updated_at
             ) VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7, ?8)
             ON CONFLICT(id) DO UPDATE SET
                parent_id = excluded.parent_id,
                name = excluded.name,
                source_kind = excluded.source_kind,
                source_chat_id = excluded.source_chat_id,
                source_topic_id = excluded.source_topic_id,
                updated_at = excluded.updated_at",
            params![
                folder.id,
                folder.parent_id,
                folder.name,
                source_kind,
                source_chat_id,
                source_topic_id,
                folder.created_at,
                folder.updated_at,
            ],
        )?;
        Ok(())
    }

    /// Fetches a folder by ID.
    pub fn get_folder(&self, id: &str) -> Result<Option<FolderNode>, DriveError> {
        let conn = self.lock_conn()?;
        let sql = format!("SELECT {FOLDER_COLUMNS} FROM folders WHERE id = ?1");
        let folder = conn
            .query_row(&sql, params![id], row_to_folder)
            .optional()?;
        Ok(folder)
    }

    /// Lists direct child folders under `parent_id` (or root folders when `None`).
    pub fn list_folders(&self, parent_id: Option<&str>) -> Result<Vec<FolderNode>, DriveError> {
        let conn = self.lock_conn()?;
        match parent_id {
            None => {
                let sql = format!(
                    "SELECT {FOLDER_COLUMNS} FROM folders WHERE parent_id IS NULL ORDER BY name COLLATE NOCASE ASC, id ASC"
                );
                let mut stmt = conn.prepare(&sql)?;
                let rows = stmt.query_map([], row_to_folder)?;
                collect_rows(rows)
            }
            Some(pid) => {
                let sql = format!(
                    "SELECT {FOLDER_COLUMNS} FROM folders WHERE parent_id = ?1 ORDER BY name COLLATE NOCASE ASC, id ASC"
                );
                let mut stmt = conn.prepare(&sql)?;
                let rows = stmt.query_map(params![pid], row_to_folder)?;
                collect_rows(rows)
            }
        }
    }

    /// Lists all folders across the entire hierarchy sorted by name.
    pub fn list_all_folders(&self) -> Result<Vec<FolderNode>, DriveError> {
        let conn = self.lock_conn()?;
        let sql = format!(
            "SELECT {FOLDER_COLUMNS} FROM folders ORDER BY name COLLATE NOCASE ASC, id ASC"
        );
        let mut stmt = conn.prepare(&sql)?;
        let rows = stmt.query_map([], row_to_folder)?;
        collect_rows(rows)
    }

    /// Moves a file into `target_folder_id` (or back to root when `None`), validating existence.
    pub fn move_file(
        &self,
        file_id: &str,
        target_folder_id: Option<&str>,
    ) -> Result<FileNode, DriveError> {
        let cleaned_target = target_folder_id
            .map(str::trim)
            .filter(|s| !s.is_empty());
        let conn = self.lock_conn()?;

        if let Some(tid) = cleaned_target {
            let exists: Option<i64> = conn
                .query_row(
                    "SELECT 1 FROM folders WHERE id = ?1",
                    params![tid],
                    |r| r.get(0),
                )
                .optional()?;
            if exists.is_none() {
                return Err(DriveError::NotFound(format!("folder not found: {tid}")));
            }
        }

        let now = current_timestamp_secs();
        let changed = conn.execute(
            "UPDATE files SET folder_id = ?2, updated_at = ?3 WHERE id = ?1",
            params![file_id, cleaned_target, now],
        )?;
        if changed == 0 {
            return Err(DriveError::NotFound(format!("file not found: {file_id}")));
        }

        let sql = format!("SELECT {FILE_COLUMNS} FROM files WHERE id = ?1");
        conn.query_row(&sql, params![file_id], row_to_file)
            .map_err(DriveError::from)
    }

    /// Deletes a folder by ID (subfolders cascade; files in the folder revert to root).
    pub fn delete_folder(&self, id: &str) -> Result<bool, DriveError> {
        let conn = self.lock_conn()?;
        let changed = conn.execute("DELETE FROM folders WHERE id = ?1", params![id])?;
        Ok(changed > 0)
    }

    /// Renames a virtual folder after validating name characters and sibling uniqueness.
    pub fn rename_folder(&self, folder_id: &str, new_name: &str) -> Result<FolderNode, DriveError> {
        let trimmed = validate_folder_name(new_name)?;
        let conn = self.lock_conn()?;

        let sql = format!("SELECT {FOLDER_COLUMNS} FROM folders WHERE id = ?1");
        let existing = conn
            .query_row(&sql, params![folder_id], row_to_folder)
            .optional()?
            .ok_or_else(|| DriveError::NotFound(format!("folder not found: {folder_id}")))?;

        ensure_unique_sibling_name(&conn, existing.parent_id.as_deref(), &trimmed, Some(folder_id))?;

        let now = current_timestamp_secs();
        conn.execute(
            "UPDATE folders SET name = ?2, updated_at = ?3 WHERE id = ?1",
            params![folder_id, trimmed, now],
        )?;

        conn.query_row(&sql, params![folder_id], row_to_folder)
            .map_err(DriveError::from)
    }

    /// Moves a folder under `target_parent_id` (or root when `None`), rejecting cycles and
    /// duplicate sibling names in the destination parent.
    pub fn move_folder(
        &self,
        folder_id: &str,
        target_parent_id: Option<&str>,
    ) -> Result<FolderNode, DriveError> {
        let cleaned_target = target_parent_id
            .map(str::trim)
            .filter(|s| !s.is_empty());
        let conn = self.lock_conn()?;

        let sql = format!("SELECT {FOLDER_COLUMNS} FROM folders WHERE id = ?1");
        let existing = conn
            .query_row(&sql, params![folder_id], row_to_folder)
            .optional()?
            .ok_or_else(|| DriveError::NotFound(format!("folder not found: {folder_id}")))?;

        if let Some(tid) = cleaned_target {
            if tid == folder_id {
                return Err(DriveError::InvalidInput(
                    "cannot move a folder into itself".into(),
                ));
            }
            ensure_no_folder_cycle(&conn, folder_id, tid)?;
        }

        if existing.parent_id.as_deref() != cleaned_target {
            ensure_unique_sibling_name(&conn, cleaned_target, &existing.name, Some(folder_id))?;
            let now = current_timestamp_secs();
            conn.execute(
                "UPDATE folders SET parent_id = ?2, updated_at = ?3 WHERE id = ?1",
                params![folder_id, cleaned_target, now],
            )?;
        }

        conn.query_row(&sql, params![folder_id], row_to_folder)
            .map_err(DriveError::from)
    }

    /// Returns all folder IDs in the subtree rooted at `folder_id` (inclusive) and all files
    /// contained anywhere within that subtree.
    pub fn collect_folder_subtree(
        &self,
        folder_id: &str,
    ) -> Result<(Vec<String>, Vec<FileNode>), DriveError> {
        let conn = self.lock_conn()?;
        let exists: Option<i64> = conn
            .query_row(
                "SELECT 1 FROM folders WHERE id = ?1",
                params![folder_id],
                |r| r.get(0),
            )
            .optional()?;
        if exists.is_none() {
            return Err(DriveError::NotFound(format!("folder not found: {folder_id}")));
        }

        let mut folder_stmt = conn.prepare(
            "WITH RECURSIVE subtree(id) AS (
                SELECT id FROM folders WHERE id = ?1
                UNION ALL
                SELECT f.id FROM folders f INNER JOIN subtree s ON f.parent_id = s.id
             )
             SELECT id FROM subtree",
        )?;
        let folder_ids: Vec<String> =
            collect_rows(folder_stmt.query_map(params![folder_id], |r| r.get(0))?)?;

        let files_sql = format!(
            "WITH RECURSIVE subtree(id) AS (
                SELECT id FROM folders WHERE id = ?1
                UNION ALL
                SELECT f.id FROM folders f INNER JOIN subtree s ON f.parent_id = s.id
             )
             SELECT {FILE_COLUMNS} FROM files
             WHERE folder_id IN (SELECT id FROM subtree)"
        );
        let mut files_stmt = conn.prepare(&files_sql)?;
        let files = collect_rows(files_stmt.query_map(params![folder_id], row_to_file)?)?;

        Ok((folder_ids, files))
    }

    /// Computes exact folder and file counts inside the subtree rooted at `folder_id` (inclusive).
    pub fn folder_stats(&self, folder_id: &str) -> Result<FolderDeleteSummary, DriveError> {
        let conn = self.lock_conn()?;
        let exists: Option<i64> = conn
            .query_row(
                "SELECT 1 FROM folders WHERE id = ?1",
                params![folder_id],
                |r| r.get(0),
            )
            .optional()?;
        if exists.is_none() {
            return Err(DriveError::NotFound(format!("folder not found: {folder_id}")));
        }

        let folder_count: i64 = conn.query_row(
            "WITH RECURSIVE subtree(id) AS (
                SELECT id FROM folders WHERE id = ?1
                UNION ALL
                SELECT f.id FROM folders f INNER JOIN subtree s ON f.parent_id = s.id
             )
             SELECT COUNT(*) FROM subtree",
            params![folder_id],
            |r| r.get(0),
        )?;
        let file_count: i64 = conn.query_row(
            "WITH RECURSIVE subtree(id) AS (
                SELECT id FROM folders WHERE id = ?1
                UNION ALL
                SELECT f.id FROM folders f INNER JOIN subtree s ON f.parent_id = s.id
             )
             SELECT COUNT(*) FROM files WHERE folder_id IN (SELECT id FROM subtree)",
            params![folder_id],
            |r| r.get(0),
        )?;

        Ok(FolderDeleteSummary {
            deleted_folders: u32::try_from(folder_count).unwrap_or(u32::MAX),
            deleted_files: u32::try_from(file_count).unwrap_or(u32::MAX),
        })
    }

    /// Recursively deletes all files (and FTS5 entries via triggers) and all folders inside
    /// `folder_id` within a single atomic SQLite transaction.
    pub fn delete_folder_recursive(
        &self,
        folder_id: &str,
    ) -> Result<FolderDeleteSummary, DriveError> {
        let mut conn = self.lock_conn()?;
        let tx = conn.transaction()?;

        let exists: Option<i64> = tx
            .query_row(
                "SELECT 1 FROM folders WHERE id = ?1",
                params![folder_id],
                |r| r.get(0),
            )
            .optional()?;
        if exists.is_none() {
            return Err(DriveError::NotFound(format!("folder not found: {folder_id}")));
        }

        let folder_count: i64 = tx.query_row(
            "WITH RECURSIVE subtree(id) AS (
                SELECT id FROM folders WHERE id = ?1
                UNION ALL
                SELECT f.id FROM folders f INNER JOIN subtree s ON f.parent_id = s.id
             )
             SELECT COUNT(*) FROM subtree",
            params![folder_id],
            |r| r.get(0),
        )?;

        // Delete contained files first so ON DELETE SET NULL never orphans them at root.
        let deleted_files = tx.execute(
            "WITH RECURSIVE subtree(id) AS (
                SELECT id FROM folders WHERE id = ?1
                UNION ALL
                SELECT f.id FROM folders f INNER JOIN subtree s ON f.parent_id = s.id
             )
             DELETE FROM files WHERE folder_id IN (SELECT id FROM subtree)",
            params![folder_id],
        )?;

        // Foreign key ON DELETE CASCADE cleans up all descendant folders cleanly.
        tx.execute("DELETE FROM folders WHERE id = ?1", params![folder_id])?;
        tx.commit()?;

        Ok(FolderDeleteSummary {
            deleted_folders: u32::try_from(folder_count).unwrap_or(u32::MAX),
            deleted_files: u32::try_from(deleted_files).unwrap_or(u32::MAX),
        })
    }

    /// Computes exact cloud storage usage grouped by category in a single SQLite query.
    pub fn storage_breakdown(&self) -> Result<StorageBreakdown, DriveError> {
        let conn = self.lock_conn()?;
        let mut stmt = conn.prepare("SELECT name, mime_type, size_bytes, is_encrypted FROM files")?;
        let mut breakdown = StorageBreakdown::default();

        let rows = stmt.query_map([], |row| {
            let name: String = row.get(0)?;
            let mime: String = row.get(1)?;
            let size_raw: i64 = row.get(2)?;
            let is_encrypted: i64 = row.get(3)?;
            Ok((name, mime, i64_to_u64(2, size_raw)?, is_encrypted != 0))
        })?;

        for row in rows {
            let (name, mime, size, is_encrypted) = row?;
            breakdown.total_files = breakdown.total_files.saturating_add(1);
            breakdown.total_bytes = breakdown.total_bytes.saturating_add(size);

            if is_encrypted {
                breakdown.vault_bytes = breakdown.vault_bytes.saturating_add(size);
                continue;
            }

            match classify_storage_bucket(&name, &mime) {
                StorageBucket::Photos => {
                    breakdown.photos_bytes = breakdown.photos_bytes.saturating_add(size);
                }
                StorageBucket::Videos => {
                    breakdown.videos_bytes = breakdown.videos_bytes.saturating_add(size);
                }
                StorageBucket::Audio => {
                    breakdown.audio_bytes = breakdown.audio_bytes.saturating_add(size);
                }
                StorageBucket::Docs => {
                    breakdown.docs_bytes = breakdown.docs_bytes.saturating_add(size);
                }
                StorageBucket::Other => {
                    breakdown.other_bytes = breakdown.other_bytes.saturating_add(size);
                }
            }
        }

        Ok(breakdown)
    }

    /// Resolves breadcrumb path from root down to `folder_id` inclusive.
    pub fn resolve_folder_path(&self, folder_id: &str) -> Result<Vec<FolderNode>, DriveError> {
        let conn = self.lock_conn()?;
        let sql = format!("SELECT {FOLDER_COLUMNS} FROM folders WHERE id = ?1");
        let mut stmt = conn.prepare(&sql)?;

        let mut path = Vec::new();
        let mut visited = HashSet::new();
        let mut current_id = Some(folder_id.to_string());

        while let Some(id) = current_id {
            if !visited.insert(id.clone()) {
                return Err(DriveError::Storage(format!(
                    "folder hierarchy cycle detected at '{id}'"
                )));
            }
            let node = stmt
                .query_row(params![id], row_to_folder)
                .optional()?
                .ok_or_else(|| DriveError::NotFound(format!("folder not found: {id}")))?;
            current_id = node.parent_id.clone();
            path.push(node);
        }

        path.reverse();
        Ok(path)
    }

    // -------------------------------------------------------------------------
    // Files & FTS5 search
    // -------------------------------------------------------------------------

    /// Inserts or updates a file entry; triggers keep `files_fts` synchronized.
    pub fn upsert_file(&self, file: &FileNode) -> Result<(), DriveError> {
        if file.id.trim().is_empty() {
            return Err(DriveError::InvalidInput("file id must not be empty".into()));
        }
        if file.name.trim().is_empty() {
            return Err(DriveError::InvalidInput("file name must not be empty".into()));
        }
        let size_i64 = u64_to_i64(file.size_bytes, "size_bytes")?;
        let enc_size_i64 = match file.encrypted_size_bytes {
            Some(v) => Some(u64_to_i64(v, "encrypted_size_bytes")?),
            None => None,
        };

        let conn = self.lock_conn()?;
        conn.execute(
            "INSERT INTO files (
                id, folder_id, name, mime_type, size_bytes,
                telegram_chat_id, telegram_message_id, telegram_file_unique_id,
                sha256, is_encrypted, encrypted_size_bytes, manifest_json, created_at, updated_at
             ) VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7, ?8, ?9, ?10, ?11, ?12, ?13, ?14)
             ON CONFLICT(id) DO UPDATE SET
                folder_id = excluded.folder_id,
                name = excluded.name,
                mime_type = excluded.mime_type,
                size_bytes = excluded.size_bytes,
                telegram_chat_id = excluded.telegram_chat_id,
                telegram_message_id = excluded.telegram_message_id,
                telegram_file_unique_id = excluded.telegram_file_unique_id,
                sha256 = excluded.sha256,
                is_encrypted = excluded.is_encrypted,
                encrypted_size_bytes = excluded.encrypted_size_bytes,
                manifest_json = excluded.manifest_json,
                updated_at = excluded.updated_at",
            params![
                file.id,
                file.folder_id,
                file.name,
                file.mime_type,
                size_i64,
                file.telegram_chat_id,
                file.telegram_message_id,
                file.telegram_file_unique_id,
                file.sha256,
                i64::from(file.is_encrypted),
                enc_size_i64,
                file.manifest_json,
                file.created_at,
                file.updated_at,
            ],
        )?;
        Ok(())
    }

    /// Fetches a file entry by ID.
    pub fn get_file(&self, id: &str) -> Result<Option<FileNode>, DriveError> {
        let conn = self.lock_conn()?;
        let sql = format!("SELECT {FILE_COLUMNS} FROM files WHERE id = ?1");
        let file = conn.query_row(&sql, params![id], row_to_file).optional()?;
        Ok(file)
    }

    /// Finds an indexed file matching a Telegram `(chat_id, message_id)` pair.
    pub fn find_file_by_telegram_ref(
        &self,
        telegram_chat_id: i64,
        telegram_message_id: i64,
    ) -> Result<Option<FileNode>, DriveError> {
        let conn = self.lock_conn()?;
        let sql = format!(
            "SELECT {FILE_COLUMNS} FROM files
             WHERE telegram_chat_id = ?1 AND telegram_message_id = ?2
             LIMIT 1"
        );
        let file = conn
            .query_row(&sql, params![telegram_chat_id, telegram_message_id], row_to_file)
            .optional()?;
        Ok(file)
    }

    /// Lists all indexed files belonging to a Telegram chat ID (used during source sync reconciliation).
    pub fn list_files_by_chat(&self, telegram_chat_id: i64) -> Result<Vec<FileNode>, DriveError> {
        let conn = self.lock_conn()?;
        let sql = format!("SELECT {FILE_COLUMNS} FROM files WHERE telegram_chat_id = ?1");
        let mut stmt = conn.prepare(&sql)?;
        let rows = stmt.query_map(params![telegram_chat_id], row_to_file)?;
        collect_rows(rows)
    }

    /// Lists files inside a folder (or root when `folder_id` is `None`) with pagination and sorting.
    pub fn list_files_in_folder(
        &self,
        folder_id: Option<&str>,
        sort_by: FileSortField,
        sort_order: SortOrder,
        limit: usize,
        offset: usize,
    ) -> Result<Vec<FileNode>, DriveError> {
        if limit == 0 {
            return Ok(Vec::new());
        }
        let limit_i64 = usize_to_i64(limit, "limit")?;
        let offset_i64 = usize_to_i64(offset, "offset")?;
        let order_col = sort_by.sql_expr();
        let order_dir = sort_order.sql_keyword();

        let conn = self.lock_conn()?;
        match folder_id {
            None => {
                let sql = format!(
                    "SELECT {FILE_COLUMNS} FROM files
                     WHERE folder_id IS NULL AND is_encrypted = 0
                     ORDER BY {order_col} {order_dir}, id ASC
                     LIMIT ?1 OFFSET ?2"
                );
                let mut stmt = conn.prepare(&sql)?;
                let rows = stmt.query_map(params![limit_i64, offset_i64], row_to_file)?;
                collect_rows(rows)
            }
            Some(fid) => {
                let sql = format!(
                    "SELECT {FILE_COLUMNS} FROM files
                     WHERE folder_id = ?1 AND is_encrypted = 0
                     ORDER BY {order_col} {order_dir}, id ASC
                     LIMIT ?2 OFFSET ?3"
                );
                let mut stmt = conn.prepare(&sql)?;
                let rows = stmt.query_map(params![fid, limit_i64, offset_i64], row_to_file)?;
                collect_rows(rows)
            }
        }
    }

    /// Deletes a file entry by ID; triggers remove it from `files_fts`.
    pub fn delete_file(&self, id: &str) -> Result<bool, DriveError> {
        let conn = self.lock_conn()?;
        let changed = conn.execute("DELETE FROM files WHERE id = ?1", params![id])?;
        Ok(changed > 0)
    }

    /// Searches indexed non-encrypted Drive files using FTS5 prefix matching with safe query escaping.
    pub fn search_files(&self, query: &str, limit: usize) -> Result<Vec<FileNode>, DriveError> {
        if limit == 0 {
            return Ok(Vec::new());
        }
        let Some(fts_query) = build_fts5_prefix_query(query) else {
            return Ok(Vec::new());
        };
        let limit_i64 = usize_to_i64(limit, "limit")?;

        let conn = self.lock_conn()?;
        let mut stmt = conn.prepare(
            "SELECT f.id, f.folder_id, f.name, f.mime_type, f.size_bytes,
                    f.telegram_chat_id, f.telegram_message_id, f.telegram_file_unique_id,
                    f.sha256, f.is_encrypted, f.encrypted_size_bytes, f.manifest_json,
                    f.created_at, f.updated_at
             FROM files_fts
             INNER JOIN files f ON f.rowid = files_fts.rowid
             WHERE files_fts MATCH ?1 AND f.is_encrypted = 0
             ORDER BY bm25(files_fts), f.updated_at DESC
             LIMIT ?2",
        )?;
        let rows = stmt.query_map(params![fts_query, limit_i64], row_to_file)?;
        collect_rows(rows)
    }

    /// Lists non-encrypted video, photo, or audio files for the Media timeline.
    pub fn list_media_files(
        &self,
        filter: MediaFilter,
        limit: usize,
        offset: usize,
    ) -> Result<Vec<FileNode>, DriveError> {
        if limit == 0 {
            return Ok(Vec::new());
        }
        let limit_i64 = usize_to_i64(limit, "limit")?;
        let offset_i64 = usize_to_i64(offset, "offset")?;
        let mime_clause = match filter {
            MediaFilter::All => {
                "(mime_type LIKE 'video/%' OR mime_type LIKE 'image/%' OR mime_type LIKE 'audio/%')"
            }
            MediaFilter::Video => "mime_type LIKE 'video/%'",
            MediaFilter::Photo => "mime_type LIKE 'image/%'",
            MediaFilter::Audio => "mime_type LIKE 'audio/%'",
        };

        let conn = self.lock_conn()?;
        let sql = format!(
            "SELECT {FILE_COLUMNS} FROM files
             WHERE is_encrypted = 0 AND {mime_clause}
             ORDER BY updated_at DESC, id ASC
             LIMIT ?1 OFFSET ?2"
        );
        let mut stmt = conn.prepare(&sql)?;
        let rows = stmt.query_map(params![limit_i64, offset_i64], row_to_file)?;
        collect_rows(rows)
    }

    /// Lists encrypted Vault files (`is_encrypted = 1`) ordered newest first.
    pub fn list_vault_files(&self, limit: usize, offset: usize) -> Result<Vec<FileNode>, DriveError> {
        if limit == 0 {
            return Ok(Vec::new());
        }
        let limit_i64 = usize_to_i64(limit, "limit")?;
        let offset_i64 = usize_to_i64(offset, "offset")?;

        let conn = self.lock_conn()?;
        let sql = format!(
            "SELECT {FILE_COLUMNS} FROM files
             WHERE is_encrypted = 1
             ORDER BY updated_at DESC, id ASC
             LIMIT ?1 OFFSET ?2"
        );
        let mut stmt = conn.prepare(&sql)?;
        let rows = stmt.query_map(params![limit_i64, offset_i64], row_to_file)?;
        collect_rows(rows)
    }

    /// Lists all non-encrypted Drive files across root and all nested folders, newest first.
    pub fn list_all_drive_files(
        &self,
        limit: usize,
        offset: usize,
    ) -> Result<Vec<FileNode>, DriveError> {
        if limit == 0 {
            return Ok(Vec::new());
        }
        let limit_i64 = usize_to_i64(limit, "limit")?;
        let offset_i64 = usize_to_i64(offset, "offset")?;

        let conn = self.lock_conn()?;
        let sql = format!(
            "SELECT {FILE_COLUMNS} FROM files
             WHERE is_encrypted = 0
             ORDER BY updated_at DESC, id ASC
             LIMIT ?1 OFFSET ?2"
        );
        let mut stmt = conn.prepare(&sql)?;
        let rows = stmt.query_map(params![limit_i64, offset_i64], row_to_file)?;
        collect_rows(rows)
    }

    // -------------------------------------------------------------------------
    // Playback positions (Continue Watching)
    // -------------------------------------------------------------------------

    /// Inserts or updates the saved playback position for a media file.
    pub fn save_playback_position(
        &self,
        file_id: &str,
        position_ms: i64,
        duration_ms: i64,
    ) -> Result<(), DriveError> {
        if file_id.trim().is_empty() {
            return Err(DriveError::InvalidInput("file_id must not be empty".into()));
        }
        let safe_pos = position_ms.max(0);
        let safe_dur = duration_ms.max(0);
        let now = current_timestamp_secs();

        let conn = self.lock_conn()?;
        conn.execute(
            "INSERT INTO playback_positions (file_id, position_ms, duration_ms, updated_at)
             VALUES (?1, ?2, ?3, ?4)
             ON CONFLICT(file_id) DO UPDATE SET
                position_ms = excluded.position_ms,
                duration_ms = excluded.duration_ms,
                updated_at = excluded.updated_at",
            params![file_id, safe_pos, safe_dur, now],
        )?;
        Ok(())
    }

    /// Reads the saved playback position for `file_id`, if any.
    pub fn get_playback_position(
        &self,
        file_id: &str,
    ) -> Result<Option<PlaybackPosition>, DriveError> {
        let conn = self.lock_conn()?;
        let pos = conn
            .query_row(
                "SELECT file_id, position_ms, duration_ms, updated_at
                 FROM playback_positions
                 WHERE file_id = ?1",
                params![file_id],
                |row| {
                    Ok(PlaybackPosition {
                        file_id: row.get(0)?,
                        position_ms: row.get(1)?,
                        duration_ms: row.get(2)?,
                        updated_at: row.get(3)?,
                    })
                },
            )
            .optional()?;
        Ok(pos)
    }

    /// Lists unfinished non-encrypted videos and audio tracks ordered by most recently watched.
    pub fn list_continue_watching(
        &self,
        limit: usize,
    ) -> Result<Vec<ContinueWatchingEntry>, DriveError> {
        if limit == 0 {
            return Ok(Vec::new());
        }
        let limit_i64 = usize_to_i64(limit, "limit")?;
        let conn = self.lock_conn()?;
        let mut stmt = conn.prepare(
            "SELECT f.id, f.folder_id, f.name, f.mime_type, f.size_bytes,
                    f.telegram_chat_id, f.telegram_message_id, f.telegram_file_unique_id,
                    f.sha256, f.is_encrypted, f.encrypted_size_bytes, f.manifest_json,
                    f.created_at, f.updated_at,
                    p.position_ms, p.duration_ms, p.updated_at
             FROM playback_positions p
             INNER JOIN files f ON f.id = p.file_id
             WHERE f.is_encrypted = 0
               AND (f.mime_type LIKE 'video/%' OR f.mime_type LIKE 'audio/%')
               AND p.position_ms > 0
               AND (p.duration_ms = 0 OR p.position_ms * 100 < p.duration_ms * 95)
             ORDER BY p.updated_at DESC, f.id ASC
             LIMIT ?1",
        )?;
        let rows = stmt.query_map(params![limit_i64], |row| {
            Ok(ContinueWatchingEntry {
                file: row_to_file(row)?,
                position_ms: row.get(14)?,
                duration_ms: row.get(15)?,
                updated_at: row.get(16)?,
            })
        })?;
        collect_rows(rows)
    }

    // -------------------------------------------------------------------------
    // Transfer Queue
    // -------------------------------------------------------------------------

    /// Inserts a transfer task into the persistent queue.
    pub fn enqueue_transfer(&self, task: &TransferTask) -> Result<(), DriveError> {
        if task.id.trim().is_empty() {
            return Err(DriveError::InvalidInput("transfer id must not be empty".into()));
        }
        if task.file_name.trim().is_empty() {
            return Err(DriveError::InvalidInput(
                "transfer file_name must not be empty".into(),
            ));
        }
        let total_i64 = u64_to_i64(task.total_bytes, "total_bytes")?;
        let transferred_i64 = u64_to_i64(task.transferred_bytes, "transferred_bytes")?;

        let conn = self.lock_conn()?;
        conn.execute(
            "INSERT INTO transfer_queue (
                id, direction, status, local_path, target_folder_id, file_id, file_name,
                total_bytes, transferred_bytes, priority, retry_count, next_retry_at,
                last_error, encrypt_vault, created_at, updated_at
             ) VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7, ?8, ?9, ?10, ?11, ?12, ?13, ?14, ?15, ?16)",
            params![
                task.id,
                task.direction.as_str(),
                task.status.as_str(),
                task.local_path,
                task.target_folder_id,
                task.file_id,
                task.file_name,
                total_i64,
                transferred_i64,
                task.priority,
                i64::from(task.retry_count),
                task.next_retry_at,
                task.last_error,
                i64::from(task.encrypt_vault),
                task.created_at,
                task.updated_at,
            ],
        )?;
        Ok(())
    }

    /// Fetches a transfer task by ID.
    pub fn get_transfer(&self, id: &str) -> Result<Option<TransferTask>, DriveError> {
        let conn = self.lock_conn()?;
        let sql = format!("SELECT {TRANSFER_COLUMNS} FROM transfer_queue WHERE id = ?1");
        let task = conn
            .query_row(&sql, params![id], row_to_transfer)
            .optional()?;
        Ok(task)
    }

    /// Lists all transfers ordered by priority (descending) then creation time (ascending).
    pub fn list_transfers(&self) -> Result<Vec<TransferTask>, DriveError> {
        let conn = self.lock_conn()?;
        let sql = format!(
            "SELECT {TRANSFER_COLUMNS} FROM transfer_queue ORDER BY priority DESC, created_at ASC, id ASC"
        );
        let mut stmt = conn.prepare(&sql)?;
        let rows = stmt.query_map([], row_to_transfer)?;
        collect_rows(rows)
    }

    /// Fetches the next eligible queued or expired rate-limited transfers for `direction`.
    pub fn fetch_next_eligible_transfers(
        &self,
        direction: TransferDirection,
        now: i64,
        limit: usize,
    ) -> Result<Vec<TransferTask>, DriveError> {
        if limit == 0 {
            return Ok(Vec::new());
        }
        let limit_i64 = usize_to_i64(limit, "limit")?;
        let conn = self.lock_conn()?;
        let sql = format!(
            "SELECT {TRANSFER_COLUMNS} FROM transfer_queue
             WHERE direction = ?1
               AND (
                   (status = 'queued' AND (next_retry_at IS NULL OR next_retry_at <= ?2))
                   OR (status = 'rate_limited' AND next_retry_at IS NOT NULL AND next_retry_at <= ?2)
               )
             ORDER BY priority DESC, created_at ASC, id ASC
             LIMIT ?3"
        );
        let mut stmt = conn.prepare(&sql)?;
        let rows = stmt.query_map(params![direction.as_str(), now, limit_i64], row_to_transfer)?;
        collect_rows(rows)
    }

    /// Atomically transitions an eligible transfer into `Running`. Returns `true` if claimed.
    pub fn claim_transfer(&self, id: &str, now: i64) -> Result<bool, DriveError> {
        let conn = self.lock_conn()?;
        let changed = conn.execute(
            "UPDATE transfer_queue
             SET status = 'running',
                 next_retry_at = NULL,
                 updated_at = ?2
             WHERE id = ?1
               AND (
                   (status = 'queued' AND (next_retry_at IS NULL OR next_retry_at <= ?2))
                   OR (status = 'rate_limited' AND next_retry_at IS NOT NULL AND next_retry_at <= ?2)
               )",
            params![id, now],
        )?;
        Ok(changed > 0)
    }

    /// Updates transferred byte progress for a task.
    pub fn update_transfer_progress(
        &self,
        id: &str,
        transferred_bytes: u64,
        updated_at: i64,
    ) -> Result<(), DriveError> {
        let transferred_i64 = u64_to_i64(transferred_bytes, "transferred_bytes")?;
        let conn = self.lock_conn()?;
        conn.execute(
            "UPDATE transfer_queue
             SET transferred_bytes = ?2,
                 updated_at = ?3
             WHERE id = ?1",
            params![id, transferred_i64, updated_at],
        )?;
        Ok(())
    }

    /// Updates status, retry metadata, and optional error message for a task.
    pub fn update_transfer_status(
        &self,
        id: &str,
        status: TransferStatus,
        transferred_bytes: Option<u64>,
        retry_count: Option<u32>,
        next_retry_at: Option<i64>,
        last_error: Option<&str>,
        updated_at: i64,
    ) -> Result<(), DriveError> {
        let conn = self.lock_conn()?;
        let transferred_i64 = match transferred_bytes {
            Some(bytes) => Some(u64_to_i64(bytes, "transferred_bytes")?),
            None => None,
        };
        let retry_i64 = retry_count.map(i64::from);

        conn.execute(
            "UPDATE transfer_queue
             SET status = ?2,
                 transferred_bytes = COALESCE(?3, transferred_bytes),
                 retry_count = COALESCE(?4, retry_count),
                 next_retry_at = ?5,
                 last_error = ?6,
                 updated_at = ?7
             WHERE id = ?1",
            params![
                id,
                status.as_str(),
                transferred_i64,
                retry_i64,
                next_retry_at,
                last_error,
                updated_at,
            ],
        )?;
        Ok(())
    }

    /// Resets any `Running` tasks left behind after a crash back to `Queued`,
    /// preserving `transferred_bytes` so transfers can resume cleanly.
    pub fn recover_interrupted_transfers(&self) -> Result<usize, DriveError> {
        let conn = self.lock_conn()?;
        let changed = conn.execute(
            "UPDATE transfer_queue
             SET status = 'queued',
                 updated_at = ?1
             WHERE status = 'running'",
            params![current_timestamp_secs()],
        )?;
        Ok(changed)
    }

    /// Returns the earliest pending `next_retry_at` timestamp among `RateLimited` or delayed `Queued` tasks.
    pub fn earliest_retry_at(&self) -> Result<Option<i64>, DriveError> {
        let conn = self.lock_conn()?;
        let ts: Option<i64> = conn.query_row(
            "SELECT MIN(next_retry_at) FROM transfer_queue
             WHERE status IN ('queued', 'rate_limited') AND next_retry_at IS NOT NULL",
            [],
            |row| row.get(0),
        )?;
        Ok(ts)
    }

    /// Deletes all completed transfer records from the persistent queue.
    pub fn clear_completed_transfers(&self) -> Result<usize, DriveError> {
        let conn = self.lock_conn()?;
        let changed = conn.execute(
            "DELETE FROM transfer_queue WHERE status = 'completed'",
            [],
        )?;
        Ok(changed)
    }

    /// Deletes a single transfer record by ID.
    pub fn delete_transfer(&self, id: &str) -> Result<bool, DriveError> {
        let conn = self.lock_conn()?;
        let changed = conn.execute("DELETE FROM transfer_queue WHERE id = ?1", params![id])?;
        Ok(changed > 0)
    }

    /// Reads persisted resumable upload checkpoint (`upload_file_id`, completed part indices, `next_part_index`).
    pub fn get_upload_resume_state(
        &self,
        task_id: &str,
    ) -> Result<Option<(i64, Vec<i32>, i32)>, DriveError> {
        let conn = self.lock_conn()?;
        let row: Option<(Option<i64>, Option<String>, i64)> = conn
            .query_row(
                "SELECT upload_file_id, uploaded_parts_json, next_part_index
                 FROM transfer_queue WHERE id = ?1",
                params![task_id],
                |r| Ok((r.get(0)?, r.get(1)?, r.get(2)?)),
            )
            .optional()?;
        let Some((Some(file_id), parts_json, next_part)) = row else {
            return Ok(None);
        };
        let parts: Vec<i32> = parts_json
            .as_deref()
            .and_then(|s| serde_json::from_str::<Vec<i32>>(s).ok())
            .unwrap_or_default();
        Ok(Some((file_id, parts, i32::try_from(next_part).unwrap_or(0))))
    }

    /// Persists resumable upload checkpoint for a queued/running/paused upload task.
    pub fn save_upload_resume_state(
        &self,
        task_id: &str,
        upload_file_id: i64,
        uploaded_parts: &[i32],
        next_part_index: i32,
        transferred_bytes: u64,
    ) -> Result<(), DriveError> {
        let parts_json = serde_json::to_string(uploaded_parts)?;
        let transferred_i64 = u64_to_i64(transferred_bytes, "transferred_bytes")?;
        let conn = self.lock_conn()?;
        conn.execute(
            "UPDATE transfer_queue
             SET upload_file_id = ?2,
                 uploaded_parts_json = ?3,
                 next_part_index = ?4,
                 transferred_bytes = ?5,
                 updated_at = ?6
             WHERE id = ?1",
            params![
                task_id,
                upload_file_id,
                parts_json,
                i64::from(next_part_index),
                transferred_i64,
                current_timestamp_secs(),
            ],
        )?;
        Ok(())
    }

    /// Clears persisted upload resume checkpoint (e.g., after completion or Telegram part expiration).
    pub fn clear_upload_resume_state(&self, task_id: &str) -> Result<(), DriveError> {
        let conn = self.lock_conn()?;
        conn.execute(
            "UPDATE transfer_queue
             SET upload_file_id = NULL,
                 uploaded_parts_json = NULL,
                 next_part_index = 0,
                 updated_at = ?2
             WHERE id = ?1",
            params![task_id, current_timestamp_secs()],
        )?;
        Ok(())
    }

    /// Lists all files inside a folder with configurable sort field and order.
    pub fn list_files_sorted(
        &self,
        folder_id: Option<&str>,
        sort_by: FileSortField,
        sort_order: SortOrder,
        limit: usize,
        offset: usize,
    ) -> Result<Vec<FileNode>, DriveError> {
        self.list_files_in_folder(folder_id, sort_by, sort_order, limit, offset)
    }

    // -------------------------------------------------------------------------
    // Settings
    // -------------------------------------------------------------------------

    /// Reads a setting value by key.
    pub fn get_setting(&self, key: &str) -> Result<Option<String>, DriveError> {
        let conn = self.lock_conn()?;
        let value = conn
            .query_row(
                "SELECT value FROM settings WHERE key = ?1",
                params![key],
                |row| row.get(0),
            )
            .optional()?;
        Ok(value)
    }

    /// Inserts or updates a setting key-value pair.
    pub fn set_setting(&self, key: &str, value: &str) -> Result<(), DriveError> {
        if key.trim().is_empty() {
            return Err(DriveError::InvalidInput("setting key must not be empty".into()));
        }
        let conn = self.lock_conn()?;
        conn.execute(
            "INSERT INTO settings (key, value, updated_at)
             VALUES (?1, ?2, ?3)
             ON CONFLICT(key) DO UPDATE SET
                value = excluded.value,
                updated_at = excluded.updated_at",
            params![key, value, current_timestamp_secs()],
        )?;
        Ok(())
    }

    fn lock_conn(&self) -> Result<MutexGuard<'_, Connection>, DriveError> {
        self.conn
            .lock()
            .map_err(|_| DriveError::Internal("database mutex poisoned".into()))
    }
}

fn configure_and_migrate(conn: &mut Connection) -> Result<(), DriveError> {
    conn.busy_timeout(Duration::from_millis(BUSY_TIMEOUT_MS))?;
    // PRAGMA journal_mode returns a row; query_row prevents ExecuteReturnedResults.
    let _: String = conn.query_row("PRAGMA journal_mode = WAL;", [], |row| row.get(0))?;
    conn.execute_batch(
        "PRAGMA synchronous = NORMAL;
         PRAGMA foreign_keys = ON;
         PRAGMA temp_store = MEMORY;",
    )?;
    schema::run_migrations(conn)?;
    Ok(())
}

/// Converts arbitrary user input into a safe FTS5 prefix query.
///
/// Splits on non-alphanumeric boundaries so quotes, hyphens, parentheses, wildcards,
/// and FTS5 keywords (`AND`, `OR`, `NOT`, `NEAR`) never trigger SQL syntax errors.
fn build_fts5_prefix_query(raw: &str) -> Option<String> {
    let mut terms = Vec::new();
    for token in raw.split(|c: char| !c.is_alphanumeric()) {
        if token.is_empty() {
            continue;
        }
        let escaped = token.replace('"', "\"\"");
        terms.push(format!("\"{escaped}\"*"));
    }
    if terms.is_empty() {
        None
    } else {
        Some(terms.join(" AND "))
    }
}

/// Validates and trims a virtual folder name, rejecting empty names, path separators, and `..`.
pub fn validate_folder_name(raw: &str) -> Result<String, DriveError> {
    let trimmed = raw.trim();
    if trimmed.is_empty() {
        return Err(DriveError::InvalidInput(
            "folder name must not be empty".into(),
        ));
    }
    if trimmed == "." || trimmed.contains("..") {
        return Err(DriveError::InvalidInput(
            "folder name cannot contain '..' or be '.'".into(),
        ));
    }
    if trimmed.contains('/') || trimmed.contains('\\') {
        return Err(DriveError::InvalidInput(
            "folder name cannot contain path separators".into(),
        ));
    }
    Ok(trimmed.to_string())
}

fn ensure_unique_sibling_name(
    conn: &Connection,
    parent_id: Option<&str>,
    name: &str,
    exclude_folder_id: Option<&str>,
) -> Result<(), DriveError> {
    let conflict: Option<String> = match (parent_id, exclude_folder_id) {
        (None, Some(ex)) => conn
            .query_row(
                "SELECT id FROM folders WHERE parent_id IS NULL AND LOWER(name) = LOWER(?1) AND id != ?2 LIMIT 1",
                params![name, ex],
                |r| r.get(0),
            )
            .optional()?,
        (None, None) => conn
            .query_row(
                "SELECT id FROM folders WHERE parent_id IS NULL AND LOWER(name) = LOWER(?1) LIMIT 1",
                params![name],
                |r| r.get(0),
            )
            .optional()?,
        (Some(pid), Some(ex)) => conn
            .query_row(
                "SELECT id FROM folders WHERE parent_id = ?1 AND LOWER(name) = LOWER(?2) AND id != ?3 LIMIT 1",
                params![pid, name, ex],
                |r| r.get(0),
            )
            .optional()?,
        (Some(pid), None) => conn
            .query_row(
                "SELECT id FROM folders WHERE parent_id = ?1 AND LOWER(name) = LOWER(?2) LIMIT 1",
                params![pid, name],
                |r| r.get(0),
            )
            .optional()?,
    };
    if conflict.is_some() {
        return Err(DriveError::InvalidInput(format!(
            "a folder named \"{name}\" already exists here"
        )));
    }
    Ok(())
}

enum StorageBucket {
    Photos,
    Videos,
    Audio,
    Docs,
    Other,
}

fn classify_storage_bucket(name: &str, mime_type: &str) -> StorageBucket {
    let mime = mime_type.trim().to_ascii_lowercase();
    let ext = name
        .rsplit_once('.')
        .map(|(_, e)| e.trim().to_ascii_lowercase())
        .unwrap_or_default();

    if mime.starts_with("image/")
        || matches!(
            ext.as_str(),
            "jpg" | "jpeg" | "png" | "webp" | "gif" | "heic" | "heif" | "avif" | "bmp"
        )
    {
        return StorageBucket::Photos;
    }
    if mime.starts_with("video/")
        || matches!(
            ext.as_str(),
            "mp4" | "mkv" | "mov" | "webm" | "avi" | "m4v" | "3gp"
        )
    {
        return StorageBucket::Videos;
    }
    if mime.starts_with("audio/")
        || matches!(
            ext.as_str(),
            "mp3" | "flac" | "m4a" | "ogg" | "opus" | "wav" | "aac"
        )
    {
        return StorageBucket::Audio;
    }
    if mime == "application/pdf"
        || mime.starts_with("text/")
        || mime.contains("pdf")
        || mime.contains("word")
        || mime.contains("excel")
        || mime.contains("powerpoint")
        || mime.contains("officedocument")
        || mime.contains("opendocument")
        || mime.contains("epub")
        || matches!(
            ext.as_str(),
            "pdf"
                | "doc"
                | "docx"
                | "xls"
                | "xlsx"
                | "ppt"
                | "pptx"
                | "txt"
                | "md"
                | "rtf"
                | "csv"
                | "json"
                | "xml"
                | "html"
                | "htm"
                | "log"
                | "yaml"
                | "yml"
                | "toml"
                | "kt"
                | "java"
                | "rs"
                | "py"
                | "js"
                | "ts"
                | "c"
                | "cpp"
                | "h"
                | "odt"
                | "ods"
                | "odp"
                | "epub"
        )
    {
        return StorageBucket::Docs;
    }
    StorageBucket::Other
}

fn ensure_no_folder_cycle(
    conn: &Connection,
    folder_id: &str,
    new_parent_id: &str,
) -> Result<(), DriveError> {
    let mut stmt = conn.prepare("SELECT parent_id FROM folders WHERE id = ?1")?;
    let mut visited = HashSet::new();
    let mut cursor = Some(new_parent_id.to_string());

    while let Some(current) = cursor {
        if current == folder_id {
            return Err(DriveError::InvalidInput(
                "folder hierarchy cycle detected".into(),
            ));
        }
        if !visited.insert(current.clone()) {
            return Err(DriveError::Storage(
                "existing folder hierarchy contains a cycle".into(),
            ));
        }
        let parent: Option<Option<String>> = stmt
            .query_row(params![current], |row| row.get(0))
            .optional()?;
        match parent {
            Some(next) => cursor = next,
            None => {
                return Err(DriveError::NotFound(format!(
                    "parent folder not found: {current}"
                )));
            }
        }
    }
    Ok(())
}

fn encode_storage_source(source: &StorageSource) -> (&'static str, Option<i64>, Option<i32>) {
    match source {
        StorageSource::SavedMessages => ("saved_messages", None, None),
        StorageSource::PrivateChannel { chat_id } => ("private_channel", Some(*chat_id), None),
        StorageSource::SupergroupTopic { chat_id, topic_id } => {
            ("supergroup_topic", Some(*chat_id), Some(*topic_id))
        }
    }
}

fn decode_storage_source(
    kind: &str,
    chat_id: Option<i64>,
    topic_id: Option<i32>,
) -> rusqlite::Result<StorageSource> {
    match (kind, chat_id, topic_id) {
        ("saved_messages", _, _) => Ok(StorageSource::SavedMessages),
        ("private_channel", Some(cid), _) => Ok(StorageSource::PrivateChannel { chat_id: cid }),
        ("supergroup_topic", Some(cid), Some(tid)) => Ok(StorageSource::SupergroupTopic {
            chat_id: cid,
            topic_id: tid,
        }),
        _ => Err(rusqlite::Error::FromSqlConversionFailure(
            3,
            Type::Text,
            Box::new(DriveError::Storage(format!(
                "invalid storage source row: kind={kind}"
            ))),
        )),
    }
}

fn row_to_folder(row: &Row<'_>) -> rusqlite::Result<FolderNode> {
    let source_kind: String = row.get(3)?;
    let source_chat_id: Option<i64> = row.get(4)?;
    let source_topic_id: Option<i32> = row.get(5)?;
    let source = decode_storage_source(&source_kind, source_chat_id, source_topic_id)?;

    Ok(FolderNode {
        id: row.get(0)?,
        parent_id: row.get(1)?,
        name: row.get(2)?,
        source,
        created_at: row.get(6)?,
        updated_at: row.get(7)?,
    })
}

fn row_to_file(row: &Row<'_>) -> rusqlite::Result<FileNode> {
    let size_raw: i64 = row.get(4)?;
    let is_encrypted_raw: i64 = row.get(9)?;
    let enc_size_raw: Option<i64> = row.get(10)?;
    let encrypted_size_bytes = match enc_size_raw {
        Some(v) => Some(i64_to_u64(10, v)?),
        None => None,
    };

    Ok(FileNode {
        id: row.get(0)?,
        folder_id: row.get(1)?,
        name: row.get(2)?,
        mime_type: row.get(3)?,
        size_bytes: i64_to_u64(4, size_raw)?,
        telegram_chat_id: row.get(5)?,
        telegram_message_id: row.get(6)?,
        telegram_file_unique_id: row.get(7)?,
        sha256: row.get(8)?,
        is_encrypted: is_encrypted_raw != 0,
        encrypted_size_bytes,
        manifest_json: row.get(11)?,
        created_at: row.get(12)?,
        updated_at: row.get(13)?,
    })
}

fn row_to_transfer(row: &Row<'_>) -> rusqlite::Result<TransferTask> {
    let direction_raw: String = row.get(1)?;
    let status_raw: String = row.get(2)?;
    let total_raw: i64 = row.get(7)?;
    let transferred_raw: i64 = row.get(8)?;
    let retry_raw: i64 = row.get(10)?;
    let encrypt_vault_raw: i64 = row.get(13)?;

    let direction = TransferDirection::from_db_str(&direction_raw)
        .map_err(|e| rusqlite::Error::FromSqlConversionFailure(1, Type::Text, Box::new(e)))?;
    let status = TransferStatus::from_db_str(&status_raw)
        .map_err(|e| rusqlite::Error::FromSqlConversionFailure(2, Type::Text, Box::new(e)))?;
    let retry_count = u32::try_from(retry_raw).map_err(|_| {
        rusqlite::Error::FromSqlConversionFailure(
            10,
            Type::Integer,
            Box::new(DriveError::Storage(format!(
                "invalid retry_count in database: {retry_raw}"
            ))),
        )
    })?;

    Ok(TransferTask {
        id: row.get(0)?,
        direction,
        status,
        local_path: row.get(3)?,
        target_folder_id: row.get(4)?,
        file_id: row.get(5)?,
        file_name: row.get(6)?,
        total_bytes: i64_to_u64(7, total_raw)?,
        transferred_bytes: i64_to_u64(8, transferred_raw)?,
        priority: row.get(9)?,
        retry_count,
        next_retry_at: row.get(11)?,
        last_error: row.get(12)?,
        encrypt_vault: encrypt_vault_raw != 0,
        created_at: row.get(14)?,
        updated_at: row.get(15)?,
    })
}

fn collect_rows<T>(
    rows: rusqlite::MappedRows<'_, impl FnMut(&Row<'_>) -> rusqlite::Result<T>>,
) -> Result<Vec<T>, DriveError> {
    let mut items = Vec::new();
    for row in rows {
        items.push(row?);
    }
    Ok(items)
}

fn u64_to_i64(value: u64, field: &str) -> Result<i64, DriveError> {
    i64::try_from(value)
        .map_err(|_| DriveError::InvalidInput(format!("{field} exceeds i64::MAX")))
}

fn usize_to_i64(value: usize, field: &str) -> Result<i64, DriveError> {
    i64::try_from(value)
        .map_err(|_| DriveError::InvalidInput(format!("{field} exceeds i64::MAX")))
}

fn i64_to_u64(col: usize, value: i64) -> rusqlite::Result<u64> {
    u64::try_from(value).map_err(|_| {
        rusqlite::Error::FromSqlConversionFailure(
            col,
            Type::Integer,
            Box::new(DriveError::Storage(format!(
                "negative integer {value} for unsigned column"
            ))),
        )
    })
}
