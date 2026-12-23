//! Unified random-access byte-range reader supporting standard Telegram files,
//! >2 GiB [`ChunkManifest`] split files, and encrypted `TDV1` Vault streams.

use std::collections::HashMap;
use std::sync::Mutex;

use crate::crypto::session::VaultSession;
use crate::crypto::vault::{decrypt_chunk, read_header_from_slice, VaultHeader, HEADER_SIZE, TAG_SIZE};
use crate::db::Database;
use crate::error::DriveError;
use crate::gateway::TelegramGateway;
use crate::models::{ChunkManifest, FileNode};

/// Reads an arbitrary logical byte range `[offset .. offset + limit)` across `ChunkManifest` parts.
pub async fn read_manifest_range(
    gateway: &dyn TelegramGateway,
    chat_id: i64,
    manifest: &ChunkManifest,
    offset: u64,
    limit: u64,
) -> Result<Vec<u8>, DriveError> {
    if limit == 0 || offset >= manifest.original_size {
        return Ok(Vec::new());
    }

    let end = offset.saturating_add(limit).min(manifest.original_size);
    let total_wanted = (end - offset) as usize;
    let mut out = Vec::with_capacity(total_wanted);

    let mut part_start: u64 = 0;
    for part in &manifest.parts {
        let part_end = part_start.saturating_add(part.size_bytes);
        if part_end <= offset {
            part_start = part_end;
            continue;
        }
        if part_start >= end {
            break;
        }

        let read_start_in_part = offset.max(part_start) - part_start;
        let read_end_in_part = end.min(part_end) - part_start;
        let want = read_end_in_part - read_start_in_part;

        let chunk = gateway
            .download_range(chat_id, part.message_id, read_start_in_part, want)
            .await?;
        let chunk_len = chunk.len() as u64;
        if chunk_len == 0 {
            break;
        }
        let take = chunk_len.min(want) as usize;
        out.extend_from_slice(&chunk[..take]);
        if chunk_len < want {
            break;
        }

        part_start = part_end;
    }

    Ok(out)
}

/// Random-access streaming reader with an in-memory cache of parsed `TDV1` [`VaultHeader`]s.
///
/// Headers contain only non-secret framing metadata (chunk size, salt, nonce prefix) and are
/// cleared whenever [`VaultSession::lock`] runs.
#[derive(Default)]
pub struct MediaStreamReader {
    header_cache: Mutex<HashMap<String, VaultHeader>>,
}

impl MediaStreamReader {
    pub fn new() -> Self {
        Self::default()
    }

    /// Drops all cached `TDV1` headers (called whenever the Vault locks).
    pub fn clear_header_cache(&self) {
        if let Ok(mut cache) = self.header_cache.lock() {
            cache.clear();
        }
    }

    /// Reads up to `length` plaintext bytes starting at `offset` from any indexed file:
    /// standard Telegram message, multi-part `ChunkManifest`, or encrypted `TDV1` Vault file.
    pub async fn read_range(
        &self,
        db: &Database,
        gateway: &dyn TelegramGateway,
        vault: &VaultSession,
        file_id: &str,
        offset: u64,
        length: u64,
    ) -> Result<Vec<u8>, DriveError> {
        if length == 0 {
            return Ok(Vec::new());
        }

        let file = db
            .get_file(file_id)?
            .ok_or_else(|| DriveError::NotFound(format!("file not found: {file_id}")))?;

        let manifest = parse_manifest(&file)?;

        if !file.is_encrypted {
            return fetch_raw_range(gateway, &file, manifest.as_ref(), offset, length).await;
        }

        // Fail fast if Vault is locked before touching network.
        let key = vault.key_copy()?;

        let plaintext_size = file.size_bytes;
        if offset >= plaintext_size {
            return Ok(Vec::new());
        }

        let header = self
            .load_or_fetch_header(gateway, &file, manifest.as_ref())
            .await?;

        let chunk_size = u64::from(header.chunk_size);
        let num_chunks = plaintext_size.div_ceil(chunk_size);
        let end = offset.saturating_add(length).min(plaintext_size);
        let first_chunk = offset / chunk_size;
        let last_chunk = (end - 1) / chunk_size;

        let mut out = Vec::with_capacity((end - offset) as usize);

        for idx in first_chunk..=last_chunk {
            let chunk_index = u32::try_from(idx)
                .map_err(|_| DriveError::Crypto("vault chunk index overflow".into()))?;
            let chunk_plain_start = idx
                .checked_mul(chunk_size)
                .ok_or_else(|| DriveError::Crypto("vault offset overflow".into()))?;
            let chunk_plain_len = (plaintext_size - chunk_plain_start).min(chunk_size);
            let enc_offset = header
                .encrypted_chunk_offset(chunk_index)
                .ok_or_else(|| DriveError::Crypto("encrypted chunk offset overflow".into()))?;
            let enc_len = chunk_plain_len
                .checked_add(TAG_SIZE as u64)
                .ok_or_else(|| DriveError::Crypto("encrypted chunk size overflow".into()))?;
            let is_final = idx + 1 == num_chunks;

            let ciphertext =
                fetch_raw_range(gateway, &file, manifest.as_ref(), enc_offset, enc_len).await?;
            if ciphertext.len() as u64 != enc_len {
                return Err(DriveError::Crypto(format!(
                    "truncated encrypted chunk {chunk_index}: expected {enc_len} bytes, got {}",
                    ciphertext.len()
                )));
            }

            let plaintext_chunk =
                decrypt_chunk(&header, key.as_bytes(), chunk_index, is_final, &ciphertext)?;

            let slice_start = (offset.max(chunk_plain_start) - chunk_plain_start) as usize;
            let slice_end =
                (end.min(chunk_plain_start + chunk_plain_len) - chunk_plain_start) as usize;
            out.extend_from_slice(&plaintext_chunk[slice_start..slice_end]);
        }

        Ok(out)
    }

    async fn load_or_fetch_header(
        &self,
        gateway: &dyn TelegramGateway,
        file: &FileNode,
        manifest: Option<&ChunkManifest>,
    ) -> Result<VaultHeader, DriveError> {
        if let Ok(cache) = self.header_cache.lock() {
            if let Some(header) = cache.get(&file.id) {
                return Ok(header.clone());
            }
        }

        let header_bytes =
            fetch_raw_range(gateway, file, manifest, 0, HEADER_SIZE as u64).await?;
        let header = read_header_from_slice(&header_bytes)?;

        if let Ok(mut cache) = self.header_cache.lock() {
            cache.insert(file.id.clone(), header.clone());
        }
        Ok(header)
    }
}

fn parse_manifest(file: &FileNode) -> Result<Option<ChunkManifest>, DriveError> {
    match file.manifest_json.as_deref() {
        Some(raw) if !raw.trim().is_empty() => {
            let manifest: ChunkManifest = serde_json::from_str(raw)?;
            Ok(Some(manifest))
        }
        _ => Ok(None),
    }
}

async fn fetch_raw_range(
    gateway: &dyn TelegramGateway,
    file: &FileNode,
    manifest: Option<&ChunkManifest>,
    offset: u64,
    length: u64,
) -> Result<Vec<u8>, DriveError> {
    match manifest {
        Some(m) => read_manifest_range(gateway, file.telegram_chat_id, m, offset, length).await,
        None => {
            gateway
                .download_range(file.telegram_chat_id, file.telegram_message_id, offset, length)
                .await
        }
    }
}
