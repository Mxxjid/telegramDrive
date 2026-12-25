//! Domain models for Telegram Cloud Drive.

use std::fmt;
use std::time::{SystemTime, UNIX_EPOCH};

use serde::{Deserialize, Serialize};

use crate::error::DriveError;

/// Returns the current Unix timestamp in seconds.
pub fn current_timestamp_secs() -> i64 {
    SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .map(|d| i64::try_from(d.as_secs()).unwrap_or(i64::MAX))
        .unwrap_or(0)
}

/// Telegram backing destination for a logical folder.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(tag = "kind", rename_all = "snake_case")]
pub enum StorageSource {
    SavedMessages,
    PrivateChannel { chat_id: i64 },
    SupergroupTopic { chat_id: i64, topic_id: i32 },
}

/// Logical folder entry stored in the local SQLite index.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct FolderNode {
    pub id: String,
    pub parent_id: Option<String>,
    pub name: String,
    pub source: StorageSource,
    pub created_at: i64,
    pub updated_at: i64,
}

/// Logical file entry indexed locally and backed by one or more Telegram messages.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct FileNode {
    pub id: String,
    pub folder_id: Option<String>,
    pub name: String,
    pub mime_type: String,
    pub size_bytes: u64,
    pub telegram_chat_id: i64,
    pub telegram_message_id: i64,
    pub telegram_file_unique_id: Option<String>,
    pub sha256: Option<String>,
    pub is_encrypted: bool,
    pub encrypted_size_bytes: Option<u64>,
    pub manifest_json: Option<String>,
    pub created_at: i64,
    pub updated_at: i64,
}

/// Individual Telegram message part inside a split (>2 GiB) upload manifest.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct ChunkPart {
    pub index: u32,
    pub message_id: i64,
    pub size_bytes: u64,
    pub sha256: String,
}

/// Ordered manifest describing a file split across multiple Telegram messages.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct ChunkManifest {
    pub version: u32,
    pub original_size: u64,
    pub original_sha256: String,
    pub chunk_size: u64,
    pub parts: Vec<ChunkPart>,
}

/// Summary returned by folder stats and recursive folder deletion.
///
/// `deleted_folders` includes the target folder itself plus all descendant subfolders.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Default, Serialize, Deserialize)]
pub struct FolderDeleteSummary {
    pub deleted_folders: u32,
    pub deleted_files: u32,
}

/// Zero-network local SQLite storage breakdown grouped by file category.
///
/// Encrypted Vault files (`is_encrypted = 1`) are counted strictly inside `vault_bytes`.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Default, Serialize, Deserialize)]
pub struct StorageBreakdown {
    pub total_bytes: u64,
    pub total_files: u64,
    pub photos_bytes: u64,
    pub videos_bytes: u64,
    pub docs_bytes: u64,
    pub audio_bytes: u64,
    pub vault_bytes: u64,
    pub other_bytes: u64,
}

impl FileNode {
    /// Returns all Telegram message IDs backing this file (including split chunk parts).
    pub fn telegram_message_ids(&self) -> Vec<i64> {
        let mut ids = vec![self.telegram_message_id];
        if let Some(ref json) = self.manifest_json {
            if let Ok(manifest) = serde_json::from_str::<ChunkManifest>(json) {
                for part in manifest.parts {
                    if !ids.contains(&part.message_id) {
                        ids.push(part.message_id);
                    }
                }
            }
        }
        ids
    }
}

/// Direction of a queued transfer job.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
pub enum TransferDirection {
    Upload,
    Download,
}

impl TransferDirection {
    pub const fn as_str(self) -> &'static str {
        match self {
            Self::Upload => "upload",
            Self::Download => "download",
        }
    }

    pub fn from_db_str(value: &str) -> Result<Self, DriveError> {
        match value {
            "upload" => Ok(Self::Upload),
            "download" => Ok(Self::Download),
            other => Err(DriveError::Storage(format!(
                "unknown transfer direction: {other}"
            ))),
        }
    }
}

/// Persistent lifecycle state for a transfer job.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
pub enum TransferStatus {
    Queued,
    Running,
    Paused,
    RateLimited,
    Completed,
    Failed,
    Cancelled,
}

impl TransferStatus {
    pub const fn as_str(self) -> &'static str {
        match self {
            Self::Queued => "queued",
            Self::Running => "running",
            Self::Paused => "paused",
            Self::RateLimited => "rate_limited",
            Self::Completed => "completed",
            Self::Failed => "failed",
            Self::Cancelled => "cancelled",
        }
    }

    pub fn from_db_str(value: &str) -> Result<Self, DriveError> {
        match value {
            "queued" => Ok(Self::Queued),
            "running" => Ok(Self::Running),
            "paused" => Ok(Self::Paused),
            "rate_limited" => Ok(Self::RateLimited),
            "completed" => Ok(Self::Completed),
            "failed" => Ok(Self::Failed),
            "cancelled" => Ok(Self::Cancelled),
            other => Err(DriveError::Storage(format!(
                "unknown transfer status: {other}"
            ))),
        }
    }
}

/// Persisted upload/download task managed by the transfer queue and scheduler.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct TransferTask {
    pub id: String,
    pub direction: TransferDirection,
    pub status: TransferStatus,
    pub local_path: String,
    pub target_folder_id: Option<String>,
    pub file_id: Option<String>,
    pub file_name: String,
    pub total_bytes: u64,
    pub transferred_bytes: u64,
    pub priority: i32,
    pub retry_count: u32,
    pub next_retry_at: Option<i64>,
    pub last_error: Option<String>,
    pub encrypt_vault: bool,
    pub created_at: i64,
    pub updated_at: i64,
}

/// Optional SOCKS5 proxy configuration prepared for the Phase 2 MTProto transport.
#[derive(Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct ProxyConfig {
    pub host: String,
    pub port: u16,
    pub username: Option<String>,
    pub password: Option<String>,
}

impl fmt::Debug for ProxyConfig {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        f.debug_struct("ProxyConfig")
            .field("host", &self.host)
            .field("port", &self.port)
            .field("username", &self.username)
            .field("password", &self.password.as_ref().map(|_| "[REDACTED]"))
            .finish()
    }
}

/// Supported sort columns for listing files within a folder.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Default)]
pub enum FileSortField {
    Name,
    SizeBytes,
    #[default]
    UpdatedAt,
    CreatedAt,
}

impl FileSortField {
    pub(crate) const fn sql_expr(self) -> &'static str {
        match self {
            Self::Name => "name COLLATE NOCASE",
            Self::SizeBytes => "size_bytes",
            Self::UpdatedAt => "updated_at",
            Self::CreatedAt => "created_at",
        }
    }
}

/// Sort direction for paginated queries.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Default)]
pub enum SortOrder {
    Asc,
    #[default]
    Desc,
}

impl SortOrder {
    pub(crate) const fn sql_keyword(self) -> &'static str {
        match self {
            Self::Asc => "ASC",
            Self::Desc => "DESC",
        }
    }
}

/// Filter applied when listing non-encrypted media entries for the Media timeline.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Default)]
pub enum MediaFilter {
    #[default]
    All,
    Video,
    Photo,
    Audio,
}

/// Saved Media3 playback progress for resuming unfinished videos or audio tracks.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct PlaybackPosition {
    pub file_id: String,
    pub position_ms: i64,
    pub duration_ms: i64,
    pub updated_at: i64,
}

/// Joined Continue Watching record combining a media file with its saved position.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct ContinueWatchingEntry {
    pub file: FileNode,
    pub position_ms: i64,
    pub duration_ms: i64,
    pub updated_at: i64,
}
