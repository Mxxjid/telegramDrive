//! Virtual folder path caption codec and local-first Telegram source reconciliation.

use std::collections::HashSet;

use uuid::Uuid;

use crate::db::Database;
use crate::error::DriveError;
use crate::gateway::TelegramGateway;
use crate::models::{current_timestamp_secs, FileNode, FolderNode, StorageSource};

const PATH_TAG_PREFIX: &str = "[td:path=";
const VAULT_TAG_PREFIX: &str = "[td:vault=1;";

/// Non-secret framing metadata stored in a Vault message caption so fresh syncs
/// reconstruct `is_encrypted`, plaintext size, MIME type, and original filename cleanly.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct VaultCaptionMeta {
    pub original_size: u64,
    pub mime_type: String,
    pub original_name: String,
}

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

/// Encodes a virtual folder path and optional Vault metadata into a Telegram caption.
pub fn encode_vault_caption(
    user_caption: Option<&str>,
    virtual_path: Option<&str>,
    meta: &VaultCaptionMeta,
) -> String {
    let mut parts = Vec::new();
    if let Some(base) = user_caption.map(str::trim).filter(|s| !s.is_empty()) {
        parts.push(base.to_string());
    }
    if let Some(vp) = virtual_path {
        let path_tag = encode_virtual_path_caption(None, vp);
        if !path_tag.is_empty() {
            parts.push(path_tag);
        }
    }
    let mime = escape_vault_field(meta.mime_type.trim());
    let name = escape_vault_field(meta.original_name.trim());
    parts.push(format!(
        "{VAULT_TAG_PREFIX}size={};mime={mime};name={name}]",
        meta.original_size
    ));
    parts.join("\n")
}

/// Extracts optional Vault metadata (`[td:vault=1;size=...;mime=...;name=...]`) from a caption.
pub fn decode_vault_caption(caption: &str) -> Option<VaultCaptionMeta> {
    for line in caption.lines() {
        let trimmed = line.trim();
        let Some(rest) = trimmed.strip_prefix(VAULT_TAG_PREFIX) else {
            continue;
        };
        let Some(inner) = rest.strip_suffix(']') else {
            continue;
        };
        let trailing_bs = inner.chars().rev().take_while(|&c| c == '\\').count();
        if trailing_bs % 2 == 1 {
            continue;
        }
        let mut original_size: Option<u64> = None;
        let mut mime_type: Option<String> = None;
        let mut original_name: Option<String> = None;

        for field in split_unescaped_semicolons(inner) {
            if let Some(v) = field.strip_prefix("size=") {
                original_size = v.trim().parse::<u64>().ok();
            } else if let Some(v) = field.strip_prefix("mime=") {
                let decoded = unescape_tag_value(v.trim());
                if !decoded.is_empty() {
                    mime_type = Some(decoded);
                }
            } else if let Some(v) = field.strip_prefix("name=") {
                let decoded = unescape_tag_value(v.trim());
                if !decoded.is_empty() {
                    original_name = Some(decoded);
                }
            }
        }

        if let (Some(size), Some(mime), Some(name)) = (original_size, mime_type, original_name) {
            return Some(VaultCaptionMeta {
                original_size: size,
                mime_type: mime,
                original_name: name,
            });
        }
    }
    None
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

/// Replaces or removes any `[td:path=...]` tag in `existing_caption` while preserving
/// user caption text and `[td:vault=1;...]` metadata tags.
pub fn update_caption_virtual_path(
    existing_caption: Option<&str>,
    new_virtual_path: Option<&str>,
) -> Option<String> {
    let (_, remainder) = decode_virtual_path_caption(existing_caption.unwrap_or(""));
    let updated = match new_virtual_path.map(str::trim).filter(|s| !s.is_empty()) {
        Some(path) => encode_virtual_path_caption(
            if remainder.is_empty() {
                None
            } else {
                Some(remainder.as_str())
            },
            path,
        ),
        None => remainder,
    };
    let trimmed = updated.trim();
    if trimmed.is_empty() {
        None
    } else {
        Some(trimmed.to_string())
    }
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

            let vault_meta = entry.caption.as_deref().and_then(decode_vault_caption);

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
            let is_encrypted =
                existing.as_ref().is_some_and(|f| f.is_encrypted) || vault_meta.is_some();

            let (name, mime_type, size_bytes, encrypted_size_bytes) = if is_encrypted {
                let preserved_name = existing
                    .as_ref()
                    .map(|f| f.name.clone())
                    .filter(|n| !n.ends_with(".tdv1"))
                    .or_else(|| vault_meta.as_ref().map(|m| m.original_name.clone()))
                    .unwrap_or_else(|| {
                        entry
                            .name
                            .strip_suffix(".tdv1")
                            .unwrap_or(&entry.name)
                            .to_string()
                    });

                let preserved_mime = existing
                    .as_ref()
                    .map(|f| f.mime_type.clone())
                    .filter(|m| !m.is_empty() && m != "application/octet-stream")
                    .or_else(|| vault_meta.as_ref().map(|m| m.mime_type.clone()))
                    .unwrap_or_else(|| entry.mime_type.clone());

                let preserved_plain_size = vault_meta
                    .as_ref()
                    .map(|m| m.original_size)
                    .or_else(|| existing.as_ref().map(|f| f.size_bytes))
                    .unwrap_or(entry.size_bytes);

                let preserved_enc_size = existing
                    .as_ref()
                    .and_then(|f| f.encrypted_size_bytes)
                    .or_else(|| (entry.size_bytes > 0).then_some(entry.size_bytes));

                (
                    preserved_name,
                    preserved_mime,
                    preserved_plain_size,
                    preserved_enc_size,
                )
            } else {
                (
                    entry.name,
                    entry.mime_type,
                    entry.size_bytes,
                    existing.as_ref().and_then(|f| f.encrypted_size_bytes),
                )
            };

            let file_node = FileNode {
                id: existing
                    .as_ref()
                    .map(|f| f.id.clone())
                    .unwrap_or_else(|| Uuid::new_v4().to_string()),
                folder_id: folder_id.or_else(|| existing.as_ref().and_then(|f| f.folder_id.clone())),
                name,
                mime_type,
                size_bytes,
                telegram_chat_id: entry.telegram_chat_id,
                telegram_message_id: entry.telegram_message_id,
                telegram_file_unique_id: entry.telegram_file_unique_id,
                sha256: existing.as_ref().and_then(|f| f.sha256.clone()),
                is_encrypted,
                encrypted_size_bytes,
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

fn escape_vault_field(value: &str) -> String {
    let mut out = String::with_capacity(value.len());
    for ch in value.chars() {
        match ch {
            '\\' => out.push_str("\\\\"),
            ']' => out.push_str("\\]"),
            ';' => out.push_str("\\;"),
            '\n' | '\r' => out.push(' '),
            other => out.push(other),
        }
    }
    out
}

fn split_unescaped_semicolons(raw: &str) -> Vec<String> {
    let mut fields = Vec::new();
    let mut current = String::new();
    let mut escaped = false;
    for ch in raw.chars() {
        if escaped {
            current.push('\\');
            current.push(ch);
            escaped = false;
        } else if ch == '\\' {
            escaped = true;
        } else if ch == ';' {
            fields.push(std::mem::take(&mut current));
        } else {
            current.push(ch);
        }
    }
    if escaped {
        current.push('\\');
    }
    fields.push(current);
    fields
}
