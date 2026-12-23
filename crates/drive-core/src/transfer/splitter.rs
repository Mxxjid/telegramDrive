//! Streaming >2 GiB file splitter and reassembler producing SHA-256-verified [`ChunkManifest`]s.

use std::path::{Path, PathBuf};
use std::sync::Arc;

use sha2::{Digest, Sha256};
use tokio::io::{AsyncReadExt, AsyncWriteExt};
use uuid::Uuid;

use crate::error::DriveError;
use crate::gateway::{ProgressCallback, TelegramGateway};
use crate::models::{
    current_timestamp_secs, ChunkManifest, ChunkPart, StorageSource, TransferDirection,
    TransferStatus, TransferTask,
};

/// Safe margin below Telegram's 2 GiB per-file limit.
pub const DEFAULT_MAX_PART_BYTES: u64 = 1_950_000_000;

/// Fixed streaming copy/hash buffer size (512 KiB).
pub const STREAM_BUFFER_SIZE: usize = 512 * 1024;

/// Streaming splitter/reassembler for files exceeding Telegram's per-message size cap.
pub struct ChunkSplitter;

impl ChunkSplitter {
    /// Streams `source_path` in bounded 512 KiB chunks into temporary part files of at most
    /// `max_part_bytes`, computing per-part and full-file SHA-256 in a single pass and uploading
    /// each part via `gateway`.
    #[allow(clippy::too_many_arguments)]
    pub async fn split_and_upload(
        source_path: &Path,
        file_name: &str,
        max_part_bytes: u64,
        gateway: &dyn TelegramGateway,
        source: &StorageSource,
        temp_dir: &Path,
        on_progress: Option<ProgressCallback>,
    ) -> Result<ChunkManifest, DriveError> {
        if max_part_bytes == 0 {
            return Err(DriveError::InvalidInput(
                "max_part_bytes must be greater than zero".into(),
            ));
        }
        if file_name.trim().is_empty() {
            return Err(DriveError::InvalidInput(
                "file_name must not be empty".into(),
            ));
        }

        let mut input = tokio::fs::File::open(source_path).await?;
        let original_size = input.metadata().await?.len();
        if original_size == 0 {
            return Err(DriveError::InvalidInput(
                "cannot split and upload an empty file".into(),
            ));
        }

        tokio::fs::create_dir_all(temp_dir).await?;

        let mut buffer = vec![0u8; STREAM_BUFFER_SIZE];
        let mut full_hasher = Sha256::new();
        let mut parts = Vec::new();
        let mut part_index: u32 = 0;
        let mut total_uploaded_before_part: u64 = 0;

        loop {
            let mut part_len: u64 = 0;
            let mut part_hasher = Sha256::new();
            let part_path = temp_dir.join(format!(
                "td-part-{}-{}.tmp",
                Uuid::new_v4(),
                part_index
            ));
            let mut part_file: Option<tokio::fs::File> = None;

            while part_len < max_part_bytes {
                let want = (max_part_bytes - part_len).min(buffer.len() as u64) as usize;
                let n = read_retry_interrupted(&mut input, &mut buffer[..want]).await?;
                if n == 0 {
                    break;
                }

                let file = match part_file.as_mut() {
                    Some(f) => f,
                    None => {
                        let created = tokio::fs::File::create(&part_path).await?;
                        part_file = Some(created);
                        part_file.as_mut().unwrap()
                    }
                };

                let slice = &buffer[..n];
                file.write_all(slice).await?;
                part_hasher.update(slice);
                full_hasher.update(slice);
                part_len = part_len.saturating_add(n as u64);
            }

            let Some(mut file) = part_file else {
                break;
            };

            file.flush().await?;
            drop(file);

            let part_sha256 = hex_encode(&part_hasher.finalize());
            let now = current_timestamp_secs();
            let part_task = TransferTask {
                id: Uuid::new_v4().to_string(),
                direction: TransferDirection::Upload,
                status: TransferStatus::Running,
                local_path: part_path.to_string_lossy().to_string(),
                target_folder_id: None,
                file_id: None,
                file_name: format!("{file_name}.part{:03}", part_index + 1),
                total_bytes: part_len,
                transferred_bytes: 0,
                priority: 0,
                retry_count: 0,
                next_retry_at: None,
                last_error: None,
                encrypt_vault: false,
                created_at: now,
                updated_at: now,
            };

            let progress_cb: ProgressCallback = match on_progress.as_ref() {
                Some(cb) => {
                    let cb = Arc::clone(cb);
                    let base = total_uploaded_before_part;
                    Arc::new(move |bytes| cb(base.saturating_add(bytes)))
                }
                None => Arc::new(|_| {}),
            };

            let upload_result = gateway.upload_file(&part_task, source, progress_cb).await;
            let _ = tokio::fs::remove_file(&part_path).await;
            let uploaded = upload_result?;

            parts.push(ChunkPart {
                index: part_index,
                message_id: uploaded.telegram_message_id,
                size_bytes: part_len,
                sha256: part_sha256,
            });

            total_uploaded_before_part = total_uploaded_before_part.saturating_add(part_len);
            part_index = part_index
                .checked_add(1)
                .ok_or_else(|| DriveError::Internal("manifest part index overflow".into()))?;
        }

        if total_uploaded_before_part != original_size {
            return Err(DriveError::Storage(format!(
                "file size changed during split upload: expected {original_size}, read {total_uploaded_before_part}"
            )));
        }

        Ok(ChunkManifest {
            version: 1,
            original_size,
            original_sha256: hex_encode(&full_hasher.finalize()),
            chunk_size: max_part_bytes,
            parts,
        })
    }

    /// Downloads every part in `manifest`, verifies per-part and full-file SHA-256 digests,
    /// and atomically commits the reassembled file to `dest_path`.
    pub async fn download_and_reassemble(
        manifest: &ChunkManifest,
        chat_id: i64,
        dest_path: &Path,
        download_chunk_size: u64,
        gateway: &dyn TelegramGateway,
        on_progress: Option<ProgressCallback>,
    ) -> Result<(), DriveError> {
        validate_manifest(manifest)?;
        let chunk_size = download_chunk_size.max(1);

        if let Some(parent) = dest_path.parent() {
            if !parent.as_os_str().is_empty() {
                tokio::fs::create_dir_all(parent).await?;
            }
        }

        let mut tmp_os = dest_path.as_os_str().to_os_string();
        tmp_os.push(".part");
        let tmp_path = PathBuf::from(tmp_os);

        let result = reassemble_into_temp(
            manifest,
            chat_id,
            &tmp_path,
            chunk_size,
            gateway,
            on_progress,
        )
        .await;

        if let Err(err) = result {
            let _ = tokio::fs::remove_file(&tmp_path).await;
            return Err(err);
        }

        tokio::fs::rename(&tmp_path, dest_path).await?;
        Ok(())
    }
}

async fn reassemble_into_temp(
    manifest: &ChunkManifest,
    chat_id: i64,
    tmp_path: &Path,
    chunk_size: u64,
    gateway: &dyn TelegramGateway,
    on_progress: Option<ProgressCallback>,
) -> Result<(), DriveError> {
    let mut out = tokio::fs::File::create(tmp_path).await?;
    let mut full_hasher = Sha256::new();
    let mut total_written: u64 = 0;

    for part in &manifest.parts {
        let mut part_hasher = Sha256::new();
        let mut offset: u64 = 0;

        while offset < part.size_bytes {
            let remaining = part.size_bytes - offset;
            let limit = remaining.min(chunk_size);
            let chunk = gateway
                .download_range(chat_id, part.message_id, offset, limit)
                .await?;

            if chunk.is_empty() {
                return Err(DriveError::Network(format!(
                    "unexpected EOF while downloading manifest part {}",
                    part.index
                )));
            }
            let chunk_len = chunk.len() as u64;
            if chunk_len > remaining {
                return Err(DriveError::Network(format!(
                    "gateway returned more bytes than expected for manifest part {}",
                    part.index
                )));
            }

            out.write_all(&chunk).await?;
            part_hasher.update(&chunk);
            full_hasher.update(&chunk);

            offset = offset.saturating_add(chunk_len);
            total_written = total_written.saturating_add(chunk_len);
            if let Some(ref cb) = on_progress {
                cb(total_written);
            }
        }

        let actual_part_hash = hex_encode(&part_hasher.finalize());
        if !actual_part_hash.eq_ignore_ascii_case(&part.sha256) {
            return Err(DriveError::Crypto(format!(
                "SHA-256 mismatch for manifest part {}",
                part.index
            )));
        }
    }

    if total_written != manifest.original_size {
        return Err(DriveError::Crypto(format!(
            "reassembled size mismatch: expected {}, got {total_written}",
            manifest.original_size
        )));
    }

    let actual_full_hash = hex_encode(&full_hasher.finalize());
    if !actual_full_hash.eq_ignore_ascii_case(&manifest.original_sha256) {
        return Err(DriveError::Crypto(
            "SHA-256 mismatch for reassembled file".into(),
        ));
    }

    out.flush().await?;
    out.sync_all().await?;
    Ok(())
}

fn validate_manifest(manifest: &ChunkManifest) -> Result<(), DriveError> {
    if manifest.version != 1 {
        return Err(DriveError::InvalidInput(format!(
            "unsupported manifest version: {}",
            manifest.version
        )));
    }
    if manifest.parts.is_empty() {
        return Err(DriveError::InvalidInput(
            "chunk manifest contains no parts".into(),
        ));
    }
    let mut expected_total: u64 = 0;
    for (idx, part) in manifest.parts.iter().enumerate() {
        if part.index as usize != idx {
            return Err(DriveError::InvalidInput(format!(
                "manifest part index out of order: expected {idx}, found {}",
                part.index
            )));
        }
        expected_total = expected_total
            .checked_add(part.size_bytes)
            .ok_or_else(|| DriveError::InvalidInput("manifest size overflow".into()))?;
    }
    if expected_total != manifest.original_size {
        return Err(DriveError::InvalidInput(format!(
            "manifest part sizes sum to {expected_total}, expected {}",
            manifest.original_size
        )));
    }
    Ok(())
}

async fn read_retry_interrupted(
    file: &mut tokio::fs::File,
    buf: &mut [u8],
) -> Result<usize, DriveError> {
    loop {
        match file.read(buf).await {
            Ok(n) => return Ok(n),
            Err(ref e) if e.kind() == std::io::ErrorKind::Interrupted => continue,
            Err(e) => return Err(DriveError::from(e)),
        }
    }
}

fn hex_encode(bytes: &[u8]) -> String {
    const HEX: &[u8; 16] = b"0123456789abcdef";
    let mut out = String::with_capacity(bytes.len() * 2);
    for &b in bytes {
        out.push(HEX[(b >> 4) as usize] as char);
        out.push(HEX[(b & 0x0f) as usize] as char);
    }
    out
}
