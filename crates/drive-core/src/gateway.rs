//! Abstract Telegram transport boundary implemented by `grammers` in Phase 2.

use std::sync::Arc;

use async_trait::async_trait;

use crate::error::DriveError;
use crate::models::{StorageSource, TransferTask};

/// Thread-safe callback invoked with cumulative transferred bytes during an upload.
pub type ProgressCallback = Arc<dyn Fn(u64) + Send + Sync>;

/// Metadata returned by the Telegram transport after a successful upload.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct UploadedFile {
    pub telegram_chat_id: i64,
    pub telegram_message_id: i64,
    pub telegram_file_unique_id: Option<String>,
    pub size_bytes: u64,
}

/// Remote file descriptor returned when indexing a Telegram storage source.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct RemoteFileEntry {
    pub telegram_chat_id: i64,
    pub telegram_message_id: i64,
    pub telegram_file_unique_id: Option<String>,
    pub name: String,
    pub mime_type: String,
    pub size_bytes: u64,
    pub caption: Option<String>,
    pub created_at: i64,
}

/// Optional checkpoint hook for resumable parallel uploads backed by SQLite.
#[derive(Clone)]
pub struct UploadCheckpoint {
    pub initial_file_id: Option<i64>,
    pub completed_parts: Vec<i32>,
    pub on_part_saved: Arc<dyn Fn(i64, &[i32], i32, u64) + Send + Sync>,
    pub on_reset: Arc<dyn Fn() + Send + Sync>,
    pub should_pause: Arc<dyn Fn() -> bool + Send + Sync>,
}

/// Transport-agnostic gateway isolating `drive-core` from concrete MTProto implementations.
#[async_trait]
pub trait TelegramGateway: Send + Sync {
    /// Streams a file or chunk described by `task` to the target Telegram `source`.
    async fn upload_file(
        &self,
        task: &TransferTask,
        source: &StorageSource,
        on_progress: ProgressCallback,
    ) -> Result<UploadedFile, DriveError>;

    /// Streams a file with an optional Telegram caption (used for virtual folder tags).
    async fn upload_file_with_caption(
        &self,
        task: &TransferTask,
        source: &StorageSource,
        caption: Option<&str>,
        on_progress: ProgressCallback,
    ) -> Result<UploadedFile, DriveError> {
        let _ = caption;
        self.upload_file(task, source, on_progress).await
    }

    /// Streams a file with optional caption and resumable part-level checkpoint hook.
    async fn upload_file_resumable(
        &self,
        task: &TransferTask,
        source: &StorageSource,
        caption: Option<&str>,
        checkpoint: Option<UploadCheckpoint>,
        on_progress: ProgressCallback,
    ) -> Result<UploadedFile, DriveError> {
        let _ = checkpoint;
        self.upload_file_with_caption(task, source, caption, on_progress)
            .await
    }

    /// Requests pause of an in-flight transfer task, preserving uploaded/downloaded progress.
    fn pause_transfer(&self, task_id: &str) {
        let _ = task_id;
    }

    /// Requests cancellation of an in-flight transfer task, if supported by the transport.
    fn cancel_transfer(&self, task_id: &str) {
        let _ = task_id;
    }

    /// Downloads up to `limit` bytes starting at `offset` for the given Telegram message.
    async fn download_range(
        &self,
        chat_id: i64,
        message_id: i64,
        offset: u64,
        limit: u64,
    ) -> Result<Vec<u8>, DriveError>;

    /// Fetches a lightweight preview/thumbnail image up to `max_bytes`, when available.
    async fn fetch_preview(
        &self,
        chat_id: i64,
        message_id: i64,
        max_bytes: usize,
    ) -> Result<Option<Vec<u8>>, DriveError> {
        let _ = (chat_id, message_id, max_bytes);
        Ok(None)
    }

    /// Lists remote files available in `source`, optionally paging older than `offset_message_id`.
    async fn list_remote_files(
        &self,
        source: &StorageSource,
        limit: usize,
        offset_message_id: Option<i64>,
    ) -> Result<Vec<RemoteFileEntry>, DriveError>;

    /// Deletes a single Telegram message backing a file or chunk.
    async fn delete_message(&self, chat_id: i64, message_id: i64) -> Result<(), DriveError>;

    /// Deletes a batch of Telegram messages belonging to the same chat.
    async fn delete_messages(&self, chat_id: i64, message_ids: &[i64]) -> Result<(), DriveError> {
        for &msg_id in message_ids {
            self.delete_message(chat_id, msg_id).await?;
        }
        Ok(())
    }

    /// Updates a Telegram message's caption text (best-effort used when moving files between virtual folders).
    async fn update_message_caption(
        &self,
        chat_id: i64,
        message_id: i64,
        caption: Option<&str>,
    ) -> Result<(), DriveError> {
        let _ = (chat_id, message_id, caption);
        Ok(())
    }
}
