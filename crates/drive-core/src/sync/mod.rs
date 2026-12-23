//! Virtual folder path caption codec and local-first Telegram source reconciliation.

use std::collections::HashSet;

use uuid::Uuid;

use crate::db::Database;
use crate::error::DriveError;
use crate::gateway::TelegramGateway;
use crate::models::{current_timestamp_secs, FileNode, FolderNode, StorageSource};

const PATH_TAG_PREFIX: &str = "[td:path=";

/// Summary of a [`SyncEngine::sync_source`] reconciliation pass.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Default)]
pub struct SyncReport {
    pub added_or_updated: usize,
    pub folders_created: usize,
    pub removed_stale: usize,
}

/// Encodes a virtual folder path (e.g., `"/Work/Invoices"`) into a Telegram message caption
/// while preserving any user-supplied caption text.
pub fn encode_virtual_path_caption(user_caption: Option<&str>, virtual_path: &str) -> String {
    let base = user_caption.map(str::trim).unwrap_or("");
    let segments = normalize_path_segments(virtual_path);
    if segments.is_empty() {
        return base.to_string();
    }

    let normalized = format!("/{}", segments.join("/"));
    let escaped = escape_tag_value(&normalized);
    let tag = format!("{PATH_TAG_PREFIX}{escaped}]");

    if base.is_empty() {
        tag
    } else {
        format!("{base}\n{tag}")
    }
}

/// Extracts an optional virtual folder path tag from a Telegram caption and returns
/// `(virtual_path, remaining_user_caption)`. Plain messages without tags pass through unchanged.
pub fn decode_virtual_path_caption(caption: &str) -> (Option<String>, String) {
    let mut found_path: Option<String> = None;
    let mut kept_lines = Vec::new();

    for line in caption.lines() {
        let trimmed = line.trim();
        if found_path.is_none() {
            if let Some(raw_value) = parse_tag_line(trimmed) {
                let unescaped = unescape_tag_value(raw_value);
                let segments = normalize_path_segments(&unescaped);
                if !segments.is_empty() {
                    found_path = Some(format!("/{}", segments.join("/")));
                }
                continue;
            }
        }
        kept_lines.push(line);
    }

    if found_path.is_none() && kept_lines.len() == caption.lines().count() {
        return (None, caption.to_string());
    }

    (found_path, kept_lines.join("\n").trim().to_string())
}

/// Reconciles remote Telegram media/documents into the local SQLite index and FTS5 table.
pub struct SyncEngine;

impl SyncEngine {
    /// Fetches remote files from `source`, auto-creates missing virtual folder chains,
    /// upserts [`FileNode`] records, and removes local rows that were deleted remotely.
    pub async fn sync_source(
        db: &Database,
        gateway: &dyn TelegramGateway,
        source: &StorageSource,
        page_size: usize,
    ) -> Result<SyncReport, DriveError> {
        let page_limit = page_size.max(1);
        let chat_id = match source {
            StorageSource::SavedMessages => 0,
            StorageSource::PrivateChannel { chat_id }
            | StorageSource::SupergroupTopic { chat_id, .. } => *chat_id,
        };

        let mut all_entries = Vec::new();
        let mut offset_id: Option<i64> = None;

        loop {
            let page = gateway
                .list_remote_files(source, page_limit, offset_id)
                .await?;
            let count = page.len();
            if count == 0 {
                break;
            }

            let min_id = page.iter().map(|e| e.telegram_message_id).min();
            all_entries.extend(page);

            if count < page_limit {
                break;
            }
            match (min_id, offset_id) {
                (Some(next), Some(prev)) if next < prev => offset_id = Some(next),
                (Some(next), None) => offset_id = Some(next),
                _ => break,
            }
        }

        let now = current_timestamp_secs();
        let mut report = SyncReport::default();
        let mut remote_message_ids = HashSet::with_capacity(all_entries.len());

        for entry in all_entries {
            remote_message_ids.insert(entry.telegram_message_id);

            let (virtual_path, _) = entry
                .caption
                .as_deref()
                .map(decode_virtual_path_caption)
                .unwrap_or((None, String::new()));

            let folder_id = match virtual_path.as_deref() {
                Some(path) => {
                    let segments = normalize_path_segments(path);
                    let (id, created) = ensure_folder_chain(db, source, &segments, now)?;
                    report.folders_created += created;
                    id
                }
                None => None,
            };

            let existing =
                db.find_file_by_telegram_ref(entry.telegram_chat_id, entry.telegram_message_id)?;
            let file_node = FileNode {
                id: existing
                    .as_ref()
                    .map(|f| f.id.clone())
                    .unwrap_or_else(|| Uuid::new_v4().to_string()),
                folder_id,
                name: entry.name,
                mime_type: entry.mime_type,
                size_bytes: entry.size_bytes,
                telegram_chat_id: entry.telegram_chat_id,
                telegram_message_id: entry.telegram_message_id,
                telegram_file_unique_id: entry.telegram_file_unique_id,
                sha256: existing.as_ref().and_then(|f| f.sha256.clone()),
                is_encrypted: existing.as_ref().is_some_and(|f| f.is_encrypted),
                encrypted_size_bytes: existing.as_ref().and_then(|f| f.encrypted_size_bytes),
                manifest_json: existing.as_ref().and_then(|f| f.manifest_json.clone()),
                created_at: existing.as_ref().map(|f| f.created_at).unwrap_or(entry.created_at),
                updated_at: now,
            };

            db.upsert_file(&file_node)?;
            report.added_or_updated += 1;
        }

        // Remove local index entries whose Telegram messages no longer exist remotely.
        let local_files = db.list_files_by_chat(chat_id)?;
        for local in local_files {
            if !remote_message_ids.contains(&local.telegram_message_id)
                && db.delete_file(&local.id)?
            {
                report.removed_stale += 1;
            }
        }

        Ok(report)
    }
}

fn ensure_folder_chain(
    db: &Database,
    source: &StorageSource,
    segments: &[String],
    now: i64,
) -> Result<(Option<String>, usize), DriveError> {
    let mut parent_id: Option<String> = None;
    let mut created = 0usize;

    for segment in segments {
        let siblings = db.list_folders(parent_id.as_deref())?;
        if let Some(existing) = siblings.into_iter().find(|f| f.name == *segment) {
            parent_id = Some(existing.id);
        } else {
            let new_id = Uuid::new_v4().to_string();
            let node = FolderNode {
                id: new_id.clone(),
                parent_id: parent_id.clone(),
                name: segment.clone(),
                source: source.clone(),
                created_at: now,
                updated_at: now,
            };
            db.upsert_folder(&node)?;
            created += 1;
            parent_id = Some(new_id);
        }
    }

    Ok((parent_id, created))
}

fn normalize_path_segments(raw: &str) -> Vec<String> {
    raw.split('/')
        .map(str::trim)
        .filter(|s| !s.is_empty() && *s != ".")
        .map(|s| s.replace('\n', " ").replace('\r', " "))
        .collect()
}

fn escape_tag_value(value: &str) -> String {
    let mut out = String::with_capacity(value.len());
    for ch in value.chars() {
        match ch {
            '\\' => out.push_str("\\\\"),
            ']' => out.push_str("\\]"),
            '\n' | '\r' => out.push(' '),
            other => out.push(other),
        }
    }
    out
}

fn unescape_tag_value(value: &str) -> String {
    let mut out = String::with_capacity(value.len());
    let mut chars = value.chars();
    while let Some(ch) = chars.next() {
        if ch == '\\' {
            if let Some(next) = chars.next() {
                out.push(next);
            }
        } else {
            out.push(ch);
        }
    }
    out
}

fn parse_tag_line(trimmed: &str) -> Option<&str> {
    let rest = trimmed.strip_prefix(PATH_TAG_PREFIX)?;
    let inner = rest.strip_suffix(']')?;
    // Reject if the closing bracket itself was escaped (odd number of trailing backslashes).
    let trailing_backslashes = inner.chars().rev().take_while(|&c| c == '\\').count();
    if trailing_backslashes % 2 == 1 {
        return None;
    }
    Some(inner)
}
