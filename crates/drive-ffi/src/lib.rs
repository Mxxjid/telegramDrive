//! Thin UniFFI proc-macro bridge exposing `drive-core` to Kotlin/Android.

use std::collections::HashMap;
use std::path::PathBuf;
use std::sync::{Arc, Mutex};
use std::time::{Duration, Instant};

use drive_core::{
    current_timestamp_secs, db::validate_folder_name, encode_vault_caption,
    update_caption_virtual_path, AppCredentials, AuthState, ClientConfig, ContinueWatchingEntry,
    Database, DriveChannel, DriveError, FileNode, FileSortField, FolderDeleteSummary, FolderNode,
    GrammersGateway, MediaFilter, MediaStreamReader, PlaybackPosition, ProxyConfig,
    SchedulerConfig, SortOrder, StorageBreakdown, StorageSource, SyncEngine, TelegramClient,
    TelegramGateway, TransferDirection, TransferEvent, TransferScheduler, TransferStatus,
    TransferTask, VaultCaptionMeta, VaultSession, VaultStatus, DEFAULT_MAX_PART_BYTES,
};
use thiserror::Error;
use tokio::sync::{watch, RwLock};
use tokio::task::JoinHandle;
use uuid::Uuid;

uniffi::setup_scaffolding!();

const PROGRESS_THROTTLE_INTERVAL: Duration = Duration::from_millis(150);
const PROGRESS_THROTTLE_BYTES: u64 = 512 * 1024;

// -----------------------------------------------------------------------------
// FFI Errors & DTOs (NOTE: NEVER name an uniffi::Error field `message`)
// -----------------------------------------------------------------------------

#[derive(Debug, Clone, Error, uniffi::Error)]
pub enum FfiDriveError {
    #[error("storage error: {detail}")]
    Storage { detail: String },

    #[error("crypto error: {detail}")]
    Crypto { detail: String },

    #[error("invalid input: {detail}")]
    InvalidInput { detail: String },

    #[error("not found: {detail}")]
    NotFound { detail: String },

    #[error("network error: {detail}")]
    Network { detail: String },

    #[error("authentication required")]
    AuthRequired,

    #[error("flood wait: retry after {seconds}s")]
    FloodWait { seconds: u32 },

    #[error("transfer cancelled")]
    TransferCancelled,

    #[error("transfer paused")]
    TransferPaused,

    #[error("internal error: {detail}")]
    Internal { detail: String },
}

impl From<DriveError> for FfiDriveError {
    fn from(err: DriveError) -> Self {
        match err {
            DriveError::Storage(detail) => Self::Storage { detail },
            DriveError::Crypto(detail) => Self::Crypto { detail },
            DriveError::InvalidInput(detail) => Self::InvalidInput { detail },
            DriveError::NotFound(detail) => Self::NotFound { detail },
            DriveError::Network(detail) => Self::Network { detail },
            DriveError::AuthRequired => Self::AuthRequired,
            DriveError::FloodWait { seconds } => Self::FloodWait { seconds },
            DriveError::TransferCancelled => Self::TransferCancelled,
            DriveError::TransferPaused => Self::TransferPaused,
            DriveError::Internal(detail) => Self::Internal { detail },
        }
    }
}

#[derive(Debug, Clone, uniffi::Record)]
pub struct FfiProxyConfig {
    pub host: String,
    pub port: u16,
    pub username: Option<String>,
    pub password: Option<String>,
}

impl From<FfiProxyConfig> for ProxyConfig {
    fn from(value: FfiProxyConfig) -> Self {
        Self {
            host: value.host,
            port: value.port,
            username: value.username,
            password: value.password,
        }
    }
}

impl From<ProxyConfig> for FfiProxyConfig {
    fn from(value: ProxyConfig) -> Self {
        Self {
            host: value.host,
            port: value.port,
            username: value.username,
            password: value.password,
        }
    }
}

#[derive(Debug, Clone, uniffi::Enum)]
pub enum FfiAuthState {
    SignedOut,
    AwaitingCode {
        phone: String,
    },
    AwaitingPassword {
        hint: Option<String>,
    },
    Authorized {
        user_id: i64,
        first_name: String,
        username: Option<String>,
        phone: Option<String>,
    },
}

impl From<AuthState> for FfiAuthState {
    fn from(value: AuthState) -> Self {
        match value {
            AuthState::SignedOut => Self::SignedOut,
            AuthState::AwaitingCode { phone } => Self::AwaitingCode { phone },
            AuthState::AwaitingPassword { hint } => Self::AwaitingPassword { hint },
            AuthState::Authorized {
                user_id,
                first_name,
                username,
                phone,
            } => Self::Authorized {
                user_id,
                first_name,
                username,
                phone,
            },
        }
    }
}

#[derive(Debug, Clone, uniffi::Enum)]
pub enum FfiStorageSource {
    SavedMessages,
    PrivateChannel { chat_id: i64 },
    SupergroupTopic { chat_id: i64, topic_id: i32 },
}

impl From<FfiStorageSource> for StorageSource {
    fn from(value: FfiStorageSource) -> Self {
        match value {
            FfiStorageSource::SavedMessages => Self::SavedMessages,
            FfiStorageSource::PrivateChannel { chat_id } => Self::PrivateChannel { chat_id },
            FfiStorageSource::SupergroupTopic { chat_id, topic_id } => {
                Self::SupergroupTopic { chat_id, topic_id }
            }
        }
    }
}

impl From<StorageSource> for FfiStorageSource {
    fn from(value: StorageSource) -> Self {
        match value {
            StorageSource::SavedMessages => Self::SavedMessages,
            StorageSource::PrivateChannel { chat_id } => Self::PrivateChannel { chat_id },
            StorageSource::SupergroupTopic { chat_id, topic_id } => {
                Self::SupergroupTopic { chat_id, topic_id }
            }
        }
    }
}

#[derive(Debug, Clone, Copy, uniffi::Enum)]
pub enum FfiFileSortField {
    Name,
    SizeBytes,
    UpdatedAt,
    CreatedAt,
}

impl From<FfiFileSortField> for FileSortField {
    fn from(value: FfiFileSortField) -> Self {
        match value {
            FfiFileSortField::Name => Self::Name,
            FfiFileSortField::SizeBytes => Self::SizeBytes,
            FfiFileSortField::UpdatedAt => Self::UpdatedAt,
            FfiFileSortField::CreatedAt => Self::CreatedAt,
        }
    }
}

#[derive(Debug, Clone, Copy, uniffi::Enum)]
pub enum FfiSortOrder {
    Asc,
    Desc,
}

impl From<FfiSortOrder> for SortOrder {
    fn from(value: FfiSortOrder) -> Self {
        match value {
            FfiSortOrder::Asc => Self::Asc,
            FfiSortOrder::Desc => Self::Desc,
        }
    }
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, uniffi::Enum)]
pub enum FfiVaultStatus {
    Uninitialized,
    Locked,
    Unlocked,
}

impl From<VaultStatus> for FfiVaultStatus {
    fn from(value: VaultStatus) -> Self {
        match value {
            VaultStatus::Uninitialized => Self::Uninitialized,
            VaultStatus::Locked => Self::Locked,
            VaultStatus::Unlocked => Self::Unlocked,
        }
    }
}

#[derive(Debug, Clone, Copy, uniffi::Enum)]
pub enum FfiMediaFilter {
    All,
    Video,
    Photo,
    Audio,
}

impl From<FfiMediaFilter> for MediaFilter {
    fn from(value: FfiMediaFilter) -> Self {
        match value {
            FfiMediaFilter::All => Self::All,
            FfiMediaFilter::Video => Self::Video,
            FfiMediaFilter::Photo => Self::Photo,
            FfiMediaFilter::Audio => Self::Audio,
        }
    }
}

#[derive(Debug, Clone, uniffi::Record)]
pub struct FfiPlaybackPosition {
    pub file_id: String,
    pub position_ms: i64,
    pub duration_ms: i64,
    pub updated_at: i64,
}

impl From<PlaybackPosition> for FfiPlaybackPosition {
    fn from(value: PlaybackPosition) -> Self {
        Self {
            file_id: value.file_id,
            position_ms: value.position_ms,
            duration_ms: value.duration_ms,
            updated_at: value.updated_at,
        }
    }
}

#[derive(Debug, Clone, uniffi::Record)]
pub struct FfiContinueWatchingItem {
    pub file: FfiFileNode,
    pub position_ms: i64,
    pub duration_ms: i64,
    pub updated_at: i64,
}

impl From<ContinueWatchingEntry> for FfiContinueWatchingItem {
    fn from(value: ContinueWatchingEntry) -> Self {
        Self {
            file: value.file.into(),
            position_ms: value.position_ms,
            duration_ms: value.duration_ms,
            updated_at: value.updated_at,
        }
    }
}

#[derive(Debug, Clone, uniffi::Record)]
pub struct FfiFolderNode {
    pub id: String,
    pub parent_id: Option<String>,
    pub name: String,
    pub source: FfiStorageSource,
    pub created_at: i64,
    pub updated_at: i64,
}

impl From<FolderNode> for FfiFolderNode {
    fn from(value: FolderNode) -> Self {
        Self {
            id: value.id,
            parent_id: value.parent_id,
            name: value.name,
            source: value.source.into(),
            created_at: value.created_at,
            updated_at: value.updated_at,
        }
    }
}

#[derive(Debug, Clone, Copy, uniffi::Record)]
pub struct FfiFolderDeleteSummary {
    pub deleted_folders: u32,
    pub deleted_files: u32,
}

impl From<FolderDeleteSummary> for FfiFolderDeleteSummary {
    fn from(value: FolderDeleteSummary) -> Self {
        Self {
            deleted_folders: value.deleted_folders,
            deleted_files: value.deleted_files,
        }
    }
}

#[derive(Debug, Clone, Copy, uniffi::Record)]
pub struct FfiStorageBreakdown {
    pub total_bytes: u64,
    pub total_files: u64,
    pub photos_bytes: u64,
    pub videos_bytes: u64,
    pub docs_bytes: u64,
    pub audio_bytes: u64,
    pub vault_bytes: u64,
    pub other_bytes: u64,
}

impl From<StorageBreakdown> for FfiStorageBreakdown {
    fn from(value: StorageBreakdown) -> Self {
        Self {
            total_bytes: value.total_bytes,
            total_files: value.total_files,
            photos_bytes: value.photos_bytes,
            videos_bytes: value.videos_bytes,
            docs_bytes: value.docs_bytes,
            audio_bytes: value.audio_bytes,
            vault_bytes: value.vault_bytes,
            other_bytes: value.other_bytes,
        }
    }
}

#[derive(Debug, Clone, uniffi::Record)]
pub struct FfiFileNode {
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

impl From<FileNode> for FfiFileNode {
    fn from(value: FileNode) -> Self {
        Self {
            id: value.id,
            folder_id: value.folder_id,
            name: value.name,
            mime_type: value.mime_type,
            size_bytes: value.size_bytes,
            telegram_chat_id: value.telegram_chat_id,
            telegram_message_id: value.telegram_message_id,
            telegram_file_unique_id: value.telegram_file_unique_id,
            sha256: value.sha256,
            is_encrypted: value.is_encrypted,
            encrypted_size_bytes: value.encrypted_size_bytes,
            manifest_json: value.manifest_json,
            created_at: value.created_at,
            updated_at: value.updated_at,
        }
    }
}

#[derive(Debug, Clone, Copy, uniffi::Enum)]
pub enum FfiTransferDirection {
    Upload,
    Download,
}

impl From<TransferDirection> for FfiTransferDirection {
    fn from(value: TransferDirection) -> Self {
        match value {
            TransferDirection::Upload => Self::Upload,
            TransferDirection::Download => Self::Download,
        }
    }
}

#[derive(Debug, Clone, Copy, uniffi::Enum)]
pub enum FfiTransferStatus {
    Queued,
    Running,
    Paused,
    RateLimited,
    Completed,
    Failed,
    Cancelled,
}

impl From<TransferStatus> for FfiTransferStatus {
    fn from(value: TransferStatus) -> Self {
        match value {
            TransferStatus::Queued => Self::Queued,
            TransferStatus::Running => Self::Running,
            TransferStatus::Paused => Self::Paused,
            TransferStatus::RateLimited => Self::RateLimited,
            TransferStatus::Completed => Self::Completed,
            TransferStatus::Failed => Self::Failed,
            TransferStatus::Cancelled => Self::Cancelled,
        }
    }
}

#[derive(Debug, Clone, uniffi::Record)]
pub struct FfiTransferTask {
    pub id: String,
    pub direction: FfiTransferDirection,
    pub status: FfiTransferStatus,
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
    pub created_at: i64,
    pub updated_at: i64,
}

impl From<TransferTask> for FfiTransferTask {
    fn from(value: TransferTask) -> Self {
        Self {
            id: value.id,
            direction: value.direction.into(),
            status: value.status.into(),
            local_path: value.local_path,
            target_folder_id: value.target_folder_id,
            file_id: value.file_id,
            file_name: value.file_name,
            total_bytes: value.total_bytes,
            transferred_bytes: value.transferred_bytes,
            priority: value.priority,
            retry_count: value.retry_count,
            next_retry_at: value.next_retry_at,
            last_error: value.last_error,
            created_at: value.created_at,
            updated_at: value.updated_at,
        }
    }
}

#[derive(Debug, Clone, uniffi::Enum)]
pub enum FfiTransferEvent {
    Enqueued {
        task_id: String,
        direction: FfiTransferDirection,
    },
    StatusChanged {
        task_id: String,
        direction: FfiTransferDirection,
        status: FfiTransferStatus,
        transferred_bytes: u64,
        total_bytes: u64,
        next_retry_at: Option<i64>,
        error: Option<String>,
    },
    Progress {
        task_id: String,
        direction: FfiTransferDirection,
        transferred_bytes: u64,
        total_bytes: u64,
    },
}

impl From<TransferEvent> for FfiTransferEvent {
    fn from(value: TransferEvent) -> Self {
        match value {
            TransferEvent::Enqueued { task_id, direction } => Self::Enqueued {
                task_id,
                direction: direction.into(),
            },
            TransferEvent::StatusChanged {
                task_id,
                direction,
                status,
                transferred_bytes,
                total_bytes,
                next_retry_at,
                error,
            } => Self::StatusChanged {
                task_id,
                direction: direction.into(),
                status: status.into(),
                transferred_bytes,
                total_bytes,
                next_retry_at,
                error,
            },
            TransferEvent::Progress {
                task_id,
                direction,
                transferred_bytes,
                total_bytes,
            } => Self::Progress {
                task_id,
                direction: direction.into(),
                transferred_bytes,
                total_bytes,
            },
        }
    }
}

#[derive(Debug, Clone, uniffi::Record)]
pub struct FfiEngineInfo {
    pub version: String,
    pub has_built_in_credentials: bool,
    pub has_saved_session: bool,
    pub folder_count: u64,
    pub file_count: u64,
    pub pending_transfer_count: u64,
}

#[derive(Debug, Clone, uniffi::Record)]
pub struct FfiRemoteChannel {
    pub chat_id: i64,
    pub title: String,
    pub is_broadcast: bool,
}

impl From<DriveChannel> for FfiRemoteChannel {
    fn from(value: DriveChannel) -> Self {
        Self {
            chat_id: value.chat_id,
            title: value.title,
            is_broadcast: value.is_broadcast,
        }
    }
}

/// Foreign callback interface receiving throttled live transfer events without UI polling.
#[uniffi::export(callback_interface)]
pub trait TransferEventListener: Send + Sync {
    fn on_event(&self, event: FfiTransferEvent);
}

// -----------------------------------------------------------------------------
// Progress event throttling (max once per 150ms or 512 KiB; state changes always immediate)
// -----------------------------------------------------------------------------

struct ProgressState {
    last_emit: Instant,
    last_bytes: u64,
}

#[derive(Default)]
struct ProgressThrottler {
    states: HashMap<String, ProgressState>,
    interval: Duration,
    byte_step: u64,
}

impl ProgressThrottler {
    fn new(interval: Duration, byte_step: u64) -> Self {
        Self {
            states: HashMap::new(),
            interval,
            byte_step,
        }
    }

    fn should_emit(&mut self, event: &TransferEvent, now: Instant) -> bool {
        match event {
            TransferEvent::Enqueued { .. } => true,
            TransferEvent::StatusChanged {
                task_id, status, ..
            } => {
                if matches!(
                    status,
                    TransferStatus::Completed | TransferStatus::Failed | TransferStatus::Cancelled
                ) {
                    self.states.remove(task_id);
                }
                true
            }
            TransferEvent::Progress {
                task_id,
                direction: _,
                transferred_bytes,
                total_bytes,
            } => {
                if *total_bytes > 0 && *transferred_bytes >= *total_bytes {
                    self.states.insert(
                        task_id.clone(),
                        ProgressState {
                            last_emit: now,
                            last_bytes: *transferred_bytes,
                        },
                    );
                    return true;
                }
                match self.states.get(task_id) {
                    None => {
                        self.states.insert(
                            task_id.clone(),
                            ProgressState {
                                last_emit: now,
                                last_bytes: *transferred_bytes,
                            },
                        );
                        true
                    }
                    Some(prev) => {
                        let time_ok = now.duration_since(prev.last_emit) >= self.interval;
                        let bytes_ok =
                            transferred_bytes.saturating_sub(prev.last_bytes) >= self.byte_step;
                        if time_ok || bytes_ok {
                            self.states.insert(
                                task_id.clone(),
                                ProgressState {
                                    last_emit: now,
                                    last_bytes: *transferred_bytes,
                                },
                            );
                            true
                        } else {
                            false
                        }
                    }
                }
            }
        }
    }
}

// -----------------------------------------------------------------------------
// DriveEngine
// -----------------------------------------------------------------------------

struct LiveConnection {
    tg: Arc<TelegramClient>,
    gateway: Arc<GrammersGateway>,
    scheduler: Arc<TransferScheduler>,
    shutdown_tx: watch::Sender<bool>,
    _scheduler_task: JoinHandle<()>,
    _forwarder_task: JoinHandle<()>,
}

/// Primary UniFFI entry point coordinating local SQLite state, MTProto transport, and transfers.
#[derive(uniffi::Object)]
pub struct DriveEngine {
    db: Database,
    session_path: PathBuf,
    temp_dir: PathBuf,
    vault: Arc<VaultSession>,
    stream_reader: Arc<MediaStreamReader>,
    // Kept in memory only so proxy credentials are never written to plain-text SQLite.
    proxy_config: Mutex<Option<ProxyConfig>>,
    listener: Arc<Mutex<Option<Box<dyn TransferEventListener>>>>,
    live: RwLock<Option<LiveConnection>>,
}

#[uniffi::export]
impl DriveEngine {
    /// Opens the local-first database inside `data_dir` and recovers interrupted transfers.
    #[uniffi::constructor]
    pub fn open(data_dir: String) -> Result<Arc<Self>, FfiDriveError> {
        let dir = PathBuf::from(data_dir.trim());
        if dir.as_os_str().is_empty() {
            return Err(FfiDriveError::InvalidInput {
                detail: "data_dir must not be empty".into(),
            });
        }
        std::fs::create_dir_all(&dir).map_err(|e| FfiDriveError::Storage {
            detail: e.to_string(),
        })?;

        let db_path = dir.join("drive.db");
        let session_path = dir.join("telegram.session");
        let temp_dir = dir.join("tmp_parts");
        let db = Database::open(&db_path)?;
        let _ = db.recover_interrupted_transfers()?;
        let vault = Arc::new(VaultSession::new(db.clone()));
        let stream_reader = Arc::new(MediaStreamReader::new());

        Ok(Arc::new(Self {
            db,
            session_path,
            temp_dir,
            vault,
            stream_reader,
            proxy_config: Mutex::new(None),
            listener: Arc::new(Mutex::new(None)),
            live: RwLock::new(None),
        }))
    }

    /// Returns core version, credential/session status, and live local SQLite counts.
    pub fn engine_info(&self) -> Result<FfiEngineInfo, FfiDriveError> {
        Ok(FfiEngineInfo {
            version: env!("CARGO_PKG_VERSION").to_string(),
            has_built_in_credentials: AppCredentials::from_build_env().is_some(),
            has_saved_session: self.session_path.exists(),
            folder_count: self.db.count_folders()?,
            file_count: self.db.count_files()?,
            pending_transfer_count: self.db.count_pending_transfers()?,
        })
    }

    /// Registers a foreign listener receiving throttled live transfer events.
    pub fn register_transfer_listener(&self, listener: Box<dyn TransferEventListener>) {
        if let Ok(mut guard) = self.listener.lock() {
            *guard = Some(listener);
        }
    }

    /// Clears the registered transfer event listener.
    pub fn clear_transfer_listener(&self) {
        if let Ok(mut guard) = self.listener.lock() {
            *guard = None;
        }
    }

    /// Legacy alias kept for compatibility with callers passing an optional listener.
    pub fn set_event_listener(&self, listener: Option<Box<dyn TransferEventListener>>) {
        if let Ok(mut guard) = self.listener.lock() {
            *guard = listener;
        }
    }

    /// Returns the currently configured in-memory SOCKS5 proxy, if any.
    pub fn get_proxy_config(&self) -> Option<FfiProxyConfig> {
        self.proxy_config
            .lock()
            .ok()
            .and_then(|g| g.clone().map(Into::into))
    }

    /// Updates the in-memory SOCKS5 proxy configuration (effective on the next `connect`).
    pub fn set_proxy_config(&self, config: Option<FfiProxyConfig>) -> Result<(), FfiDriveError> {
        if let Some(ref cfg) = config {
            if cfg.host.trim().is_empty() {
                return Err(FfiDriveError::InvalidInput {
                    detail: "proxy host must not be empty".into(),
                });
            }
            if cfg.port == 0 {
                return Err(FfiDriveError::InvalidInput {
                    detail: "proxy port must be greater than zero".into(),
                });
            }
        }
        let mut guard = self.proxy_config.lock().map_err(|_| FfiDriveError::Internal {
            detail: "proxy mutex poisoned".into(),
        })?;
        *guard = config.map(Into::into);
        Ok(())
    }

    /// Lists child folders under `parent_id` (or root folders when `None`).
    pub fn list_folders(
        &self,
        parent_id: Option<String>,
    ) -> Result<Vec<FfiFolderNode>, FfiDriveError> {
        let folders = self.db.list_folders(parent_id.as_deref())?;
        Ok(folders.into_iter().map(Into::into).collect())
    }

    /// Lists all virtual folders across the full hierarchy for move/picker UIs.
    pub fn list_all_folders(&self) -> Result<Vec<FfiFolderNode>, FfiDriveError> {
        let folders = self.db.list_all_folders()?;
        Ok(folders.into_iter().map(Into::into).collect())
    }

    /// Resolves breadcrumb folders from root down to `folder_id`.
    pub fn get_folder_breadcrumbs(
        &self,
        folder_id: String,
    ) -> Result<Vec<FfiFolderNode>, FfiDriveError> {
        let crumbs = self.db.resolve_folder_path(&folder_id)?;
        Ok(crumbs.into_iter().map(Into::into).collect())
    }

    /// Creates a new logical folder in the local SQLite index.
    pub fn create_folder(
        &self,
        parent_id: Option<String>,
        name: String,
        source: FfiStorageSource,
    ) -> Result<FfiFolderNode, FfiDriveError> {
        let trimmed = validate_folder_name(&name)?;
        let now = current_timestamp_secs();
        let node = FolderNode {
            id: Uuid::new_v4().to_string(),
            parent_id: parent_id.filter(|s| !s.trim().is_empty()),
            name: trimmed,
            source: source.into(),
            created_at: now,
            updated_at: now,
        };
        self.db.upsert_folder(&node)?;
        Ok(node.into())
    }

    /// Returns exact counts of folders (including `folder_id`) and files inside a folder subtree.
    pub fn folder_stats(&self, folder_id: String) -> Result<FfiFolderDeleteSummary, FfiDriveError> {
        Ok(self.db.folder_stats(&folder_id)?.into())
    }

    /// Computes exact zero-network storage usage grouped by category from SQLite.
    pub fn get_storage_breakdown(&self) -> Result<FfiStorageBreakdown, FfiDriveError> {
        Ok(self.db.storage_breakdown()?.into())
    }

    /// Lists all non-encrypted Drive files across root and nested folders, newest first.
    pub fn list_all_drive_files(
        &self,
        limit: u32,
        offset: u32,
    ) -> Result<Vec<FfiFileNode>, FfiDriveError> {
        let items = self
            .db
            .list_all_drive_files(limit as usize, offset as usize)?;
        Ok(items.into_iter().map(Into::into).collect())
    }

    /// Lists files inside `folder_id` (or root when `None`) with pagination.
    pub fn list_files(
        &self,
        folder_id: Option<String>,
        limit: u32,
        offset: u32,
    ) -> Result<Vec<FfiFileNode>, FfiDriveError> {
        let files = self.db.list_files_in_folder(
            folder_id.as_deref(),
            FileSortField::UpdatedAt,
            SortOrder::Desc,
            limit as usize,
            offset as usize,
        )?;
        Ok(files.into_iter().map(Into::into).collect())
    }

    /// Lists files inside `folder_id` with explicit sort column and order.
    pub fn list_files_sorted(
        &self,
        folder_id: Option<String>,
        sort_by: FfiFileSortField,
        sort_order: FfiSortOrder,
        limit: u32,
        offset: u32,
    ) -> Result<Vec<FfiFileNode>, FfiDriveError> {
        let files = self.db.list_files_sorted(
            folder_id.as_deref(),
            sort_by.into(),
            sort_order.into(),
            limit as usize,
            offset as usize,
        )?;
        Ok(files.into_iter().map(Into::into).collect())
    }

    /// Runs an instant local FTS5 prefix search across file names and MIME types.
    pub fn search_files(&self, query: String, limit: u32) -> Result<Vec<FfiFileNode>, FfiDriveError> {
        let files = self.db.search_files(&query, limit as usize)?;
        Ok(files.into_iter().map(Into::into).collect())
    }

    /// Lists all persisted transfer tasks ordered by priority and creation time.
    pub fn list_transfers(&self) -> Result<Vec<FfiTransferTask>, FfiDriveError> {
        let tasks = self.db.list_transfers()?;
        Ok(tasks.into_iter().map(Into::into).collect())
    }

    /// Clears completed transfer entries from SQLite.
    pub fn clear_completed_transfers(&self) -> Result<u64, FfiDriveError> {
        Ok(self.db.clear_completed_transfers()? as u64)
    }

    /// Returns whether the encrypted Vault is uninitialized, locked, or unlocked in memory.
    pub fn vault_status(&self) -> Result<FfiVaultStatus, FfiDriveError> {
        Ok(self.vault.status()?.into())
    }

    /// Immediately zeroes the in-memory Vault key and clears cached `TDV1` headers.
    pub fn lock_vault(&self) {
        self.vault.lock();
        self.stream_reader.clear_header_cache();
    }

    /// Lists non-encrypted video, photo, or audio entries for the Media timeline.
    pub fn list_media_files(
        &self,
        filter: FfiMediaFilter,
        limit: u32,
        offset: u32,
    ) -> Result<Vec<FfiFileNode>, FfiDriveError> {
        let items = self
            .db
            .list_media_files(filter.into(), limit as usize, offset as usize)?;
        Ok(items.into_iter().map(Into::into).collect())
    }

    /// Lists encrypted Vault files (`is_encrypted = true`).
    pub fn list_vault_files(
        &self,
        limit: u32,
        offset: u32,
    ) -> Result<Vec<FfiFileNode>, FfiDriveError> {
        let items = self.db.list_vault_files(limit as usize, offset as usize)?;
        Ok(items.into_iter().map(Into::into).collect())
    }

    /// Saves playback progress for resuming media later.
    pub fn save_playback_position(
        &self,
        file_id: String,
        position_ms: i64,
        duration_ms: i64,
    ) -> Result<(), FfiDriveError> {
        Ok(self
            .db
            .save_playback_position(&file_id, position_ms, duration_ms)?)
    }

    /// Reads the saved playback position for `file_id`, if present.
    pub fn get_playback_position(
        &self,
        file_id: String,
    ) -> Result<Option<FfiPlaybackPosition>, FfiDriveError> {
        Ok(self.db.get_playback_position(&file_id)?.map(Into::into))
    }

    /// Lists unfinished non-encrypted video/audio items for the Continue Watching rail.
    pub fn list_continue_watching(
        &self,
        limit: u32,
    ) -> Result<Vec<FfiContinueWatchingItem>, FfiDriveError> {
        let items = self.db.list_continue_watching(limit as usize)?;
        Ok(items.into_iter().map(Into::into).collect())
    }
}

#[uniffi::export(async_runtime = "tokio")]
impl DriveEngine {
    /// Connects to Telegram using optional custom API credentials or CI-injected build env values.
    pub async fn connect(
        &self,
        custom_api_id: Option<i32>,
        custom_api_hash: Option<String>,
    ) -> Result<FfiAuthState, FfiDriveError> {
        let custom_override = match (custom_api_id, custom_api_hash) {
            (Some(api_id), Some(api_hash)) => Some(AppCredentials { api_id, api_hash }),
            (None, None) => None,
            _ => {
                return Err(FfiDriveError::InvalidInput {
                    detail: "both custom_api_id and custom_api_hash must be supplied together"
                        .into(),
                });
            }
        };

        let credentials = AppCredentials::resolve(custom_override)?;
        let proxy = self.proxy_config.lock().ok().and_then(|g| g.clone());
        let config = ClientConfig {
            credentials,
            session_path: self.session_path.clone(),
            proxy,
            device_model: "Telegram Drive Android".to_string(),
            app_version: env!("CARGO_PKG_VERSION").to_string(),
        };

        let tg = Arc::new(TelegramClient::connect(config).await?);
        let gateway = Arc::new(GrammersGateway::new(Arc::clone(&tg)));
        let scheduler = Arc::new(
            TransferScheduler::new(
                self.db.clone(),
                gateway.clone(),
                SchedulerConfig::default(),
            )
            .with_split_settings(DEFAULT_MAX_PART_BYTES, self.temp_dir.clone())
            .with_vault_session(Arc::clone(&self.vault)),
        );

        let (shutdown_tx, shutdown_rx) = watch::channel(false);
        let scheduler_runner = Arc::clone(&scheduler);
        let scheduler_task = tokio::spawn(async move {
            scheduler_runner.run_until_shutdown(shutdown_rx).await;
        });

        let mut rx = scheduler.subscribe();
        let listener_ref = Arc::clone(&self.listener);
        let forwarder_task = tokio::spawn(async move {
            let mut throttler =
                ProgressThrottler::new(PROGRESS_THROTTLE_INTERVAL, PROGRESS_THROTTLE_BYTES);
            while let Ok(event) = rx.recv().await {
                if !throttler.should_emit(&event, Instant::now()) {
                    continue;
                }
                if let Ok(guard) = listener_ref.lock() {
                    if let Some(ref listener) = *guard {
                        listener.on_event(event.into());
                    }
                }
            }
        });

        let state = tg.auth_state().await?;

        let mut live_guard = self.live.write().await;
        if let Some(old) = live_guard.take() {
            let _ = old.shutdown_tx.send(true);
            old.tg.client().disconnect();
        }
        *live_guard = Some(LiveConnection {
            tg,
            gateway,
            scheduler,
            shutdown_tx,
            _scheduler_task: scheduler_task,
            _forwarder_task: forwarder_task,
        });

        Ok(state.into())
    }

    /// Returns the current Telegram authentication state (`SignedOut` when disconnected).
    pub async fn get_auth_state(&self) -> Result<FfiAuthState, FfiDriveError> {
        let live_guard = self.live.read().await;
        let Some(ref live) = *live_guard else {
            return Ok(FfiAuthState::SignedOut);
        };
        Ok(live.tg.auth_state().await?.into())
    }

    /// Requests a Telegram SMS/in-app login code for `phone`.
    pub async fn request_login_code(&self, phone: String) -> Result<FfiAuthState, FfiDriveError> {
        let live_guard = self.live.read().await;
        let live = require_live(&live_guard)?;
        Ok(live.tg.request_login_code(&phone).await?.into())
    }

    /// Completes login with `code`, transitioning to `AwaitingPassword` when 2FA is active.
    pub async fn sign_in_with_code(&self, code: String) -> Result<FfiAuthState, FfiDriveError> {
        let live_guard = self.live.read().await;
        let live = require_live(&live_guard)?;
        Ok(live.tg.sign_in_with_code(&code).await?.into())
    }

    /// Completes 2FA cloud password verification.
    pub async fn check_password(&self, password: String) -> Result<FfiAuthState, FfiDriveError> {
        let live_guard = self.live.read().await;
        let live = require_live(&live_guard)?;
        Ok(live.tg.check_password(&password).await?.into())
    }

    /// Signs out remotely, disconnects the MTProto pool, locks the Vault, and removes the session file.
    pub async fn sign_out(&self) -> Result<(), FfiDriveError> {
        self.vault.lock();
        self.stream_reader.clear_header_cache();
        let live_opt = self.live.write().await.take();
        if let Some(live) = live_opt {
            let _ = live.shutdown_tx.send(true);
            live.tg.sign_out().await?;
        }
        Ok(())
    }

    /// Deletes a file locally and optionally deletes its backing Telegram message.
    pub async fn delete_file(
        &self,
        file_id: String,
        delete_remote: bool,
    ) -> Result<bool, FfiDriveError> {
        let Some(file) = self.db.get_file(&file_id)? else {
            return Ok(false);
        };

        if delete_remote {
            let live_guard = self.live.read().await;
            let live = require_live(&live_guard)?;
            live.gateway
                .delete_message(file.telegram_chat_id, file.telegram_message_id)
                .await?;
        }

        Ok(self.db.delete_file(&file_id)?)
    }

    /// Moves a file into `target_folder_id` (or root when `None`), updating SQLite immediately
    /// and best-effort syncing the Telegram `[td:path=...]` caption while preserving Vault tags.
    pub async fn move_file(
        &self,
        file_id: String,
        target_folder_id: Option<String>,
    ) -> Result<FfiFileNode, FfiDriveError> {
        let moved = self.db.move_file(&file_id, target_folder_id.as_deref())?;
        let new_caption = self.build_caption_for_file(&moved);

        if let Some(live) = self.live.read().await.as_ref() {
            let _ = live
                .gateway
                .update_message_caption(
                    moved.telegram_chat_id,
                    moved.telegram_message_id,
                    new_caption.as_deref(),
                )
                .await;
        }

        Ok(moved.into())
    }

    /// Renames a virtual folder and best-effort updates Telegram `[td:path=...]` captions
    /// for all files inside the folder subtree (preserving any Vault tags).
    pub async fn rename_folder(
        &self,
        folder_id: String,
        new_name: String,
    ) -> Result<FfiFolderNode, FfiDriveError> {
        let updated = self.db.rename_folder(&folder_id, &new_name)?;
        self.sync_folder_subtree_captions(&updated.id).await;
        Ok(updated.into())
    }

    /// Moves a virtual folder under `target_parent_id` (or root when `None`), rejecting cycles,
    /// and best-effort updates Telegram `[td:path=...]` captions for all descendant files.
    pub async fn move_folder(
        &self,
        folder_id: String,
        target_parent_id: Option<String>,
    ) -> Result<FfiFolderNode, FfiDriveError> {
        let updated = self
            .db
            .move_folder(&folder_id, target_parent_id.as_deref())?;
        self.sync_folder_subtree_captions(&updated.id).await;
        Ok(updated.into())
    }

    /// Recursively deletes a folder, all descendant subfolders, and all contained files inside
    /// a single SQLite transaction. When `delete_remote` is true and connected, best-effort
    /// deletes corresponding Telegram messages (including split chunk parts) in batches.
    pub async fn delete_folder(
        &self,
        folder_id: String,
        delete_remote: bool,
    ) -> Result<FfiFolderDeleteSummary, FfiDriveError> {
        let (_folder_ids, files) = self.db.collect_folder_subtree(&folder_id)?;

        if delete_remote && !files.is_empty() {
            let mut by_chat: HashMap<i64, Vec<i64>> = HashMap::new();
            for file in &files {
                let entry = by_chat.entry(file.telegram_chat_id).or_default();
                for msg_id in file.telegram_message_ids() {
                    if !entry.contains(&msg_id) {
                        entry.push(msg_id);
                    }
                }
            }
            if let Some(live) = self.live.read().await.as_ref() {
                for (chat_id, msg_ids) in by_chat {
                    let _ = live.gateway.delete_messages(chat_id, &msg_ids).await;
                }
            }
        }

        let summary = self.db.delete_folder_recursive(&folder_id)?;
        Ok(summary.into())
    }

    /// Lists owned/administrated Telegram channels usable as Drive storage roots.
    pub async fn list_drive_channels(&self) -> Result<Vec<FfiRemoteChannel>, FfiDriveError> {
        let live_guard = self.live.read().await;
        let live = require_live(&live_guard)?;
        let channels = live.gateway.list_drive_channels().await?;
        Ok(channels.into_iter().map(Into::into).collect())
    }

    /// Creates a new private broadcast channel to act as a Drive folder root.
    pub async fn create_drive_channel(
        &self,
        title: String,
    ) -> Result<FfiRemoteChannel, FfiDriveError> {
        let live_guard = self.live.read().await;
        let live = require_live(&live_guard)?;
        let channel = live
            .gateway
            .create_drive_folder_channel(&title, "Telegram Cloud Drive storage channel")
            .await?;
        Ok(channel.into())
    }

    /// Synchronizes remote Telegram files and virtual folder captions into local SQLite + FTS5.
    pub async fn sync_source(&self, source: FfiStorageSource) -> Result<u64, FfiDriveError> {
        let live_guard = self.live.read().await;
        let live = require_live(&live_guard)?;
        let report =
            SyncEngine::sync_source(&self.db, live.gateway.as_ref(), &source.into(), 100).await?;
        Ok(report.added_or_updated as u64)
    }

    /// Initializes the zero-knowledge Vault verifier and unlocks the key in memory.
    pub async fn setup_vault(&self, passphrase: String) -> Result<(), FfiDriveError> {
        let vault = Arc::clone(&self.vault);
        tokio::task::spawn_blocking(move || vault.setup(&passphrase))
            .await
            .map_err(|e| FfiDriveError::Internal {
                detail: format!("vault setup task failed: {e}"),
            })??;
        Ok(())
    }

    /// Unlocks the Vault in memory after verifying `passphrase` via Argon2id.
    pub async fn unlock_vault(&self, passphrase: String) -> Result<(), FfiDriveError> {
        let vault = Arc::clone(&self.vault);
        tokio::task::spawn_blocking(move || vault.unlock(&passphrase))
            .await
            .map_err(|e| FfiDriveError::Internal {
                detail: format!("vault unlock task failed: {e}"),
            })??;
        Ok(())
    }

    /// Enqueues a local file upload into the persistent transfer queue.
    pub async fn enqueue_upload(
        &self,
        local_path: String,
        folder_id: Option<String>,
        encrypt_vault: bool,
    ) -> Result<FfiTransferTask, FfiDriveError> {
        if encrypt_vault && !self.vault.is_unlocked() {
            return Err(FfiDriveError::Crypto {
                detail: "Vault is locked — unlock before uploading encrypted files".into(),
            });
        }
        let path = PathBuf::from(local_path.trim());
        let meta = std::fs::metadata(&path).map_err(|e| FfiDriveError::Storage {
            detail: e.to_string(),
        })?;
        let file_name = path
            .file_name()
            .map(|n| n.to_string_lossy().to_string())
            .filter(|n| !n.is_empty())
            .unwrap_or_else(|| "file.bin".to_string());
        let now = current_timestamp_secs();
        let task = TransferTask {
            id: Uuid::new_v4().to_string(),
            direction: TransferDirection::Upload,
            status: TransferStatus::Queued,
            local_path: local_path.trim().to_string(),
            target_folder_id: folder_id,
            file_id: None,
            file_name,
            total_bytes: meta.len(),
            transferred_bytes: 0,
            priority: 0,
            retry_count: 0,
            next_retry_at: None,
            last_error: None,
            encrypt_vault,
            created_at: now,
            updated_at: now,
        };

        let live_guard = self.live.read().await;
        if let Some(ref live) = *live_guard {
            live.scheduler.enqueue(&task)?;
        } else {
            self.db.enqueue_transfer(&task)?;
            self.emit_listener_event(TransferEvent::Enqueued {
                task_id: task.id.clone(),
                direction: task.direction,
            });
        }
        Ok(task.into())
    }

    /// Enqueues a file download from Telegram into `dest_path`.
    pub async fn enqueue_download(
        &self,
        file_id: String,
        dest_path: String,
    ) -> Result<FfiTransferTask, FfiDriveError> {
        let file = self
            .db
            .get_file(&file_id)?
            .ok_or_else(|| FfiDriveError::NotFound {
                detail: format!("file not found: {file_id}"),
            })?;
        if file.is_encrypted && !self.vault.is_unlocked() {
            return Err(FfiDriveError::Crypto {
                detail: "Vault is locked — unlock before downloading encrypted files".into(),
            });
        }
        let now = current_timestamp_secs();
        let task = TransferTask {
            id: Uuid::new_v4().to_string(),
            direction: TransferDirection::Download,
            status: TransferStatus::Queued,
            local_path: dest_path.trim().to_string(),
            target_folder_id: file.folder_id,
            file_id: Some(file.id),
            file_name: file.name,
            total_bytes: file.size_bytes,
            transferred_bytes: 0,
            priority: 0,
            retry_count: 0,
            next_retry_at: None,
            last_error: None,
            encrypt_vault: false,
            created_at: now,
            updated_at: now,
        };

        let live_guard = self.live.read().await;
        if let Some(ref live) = *live_guard {
            live.scheduler.enqueue(&task)?;
        } else {
            self.db.enqueue_transfer(&task)?;
            self.emit_listener_event(TransferEvent::Enqueued {
                task_id: task.id.clone(),
                direction: task.direction,
            });
        }
        Ok(task.into())
    }

    /// Pauses an active or queued transfer while preserving byte progress.
    pub async fn pause_transfer(&self, task_id: String) -> Result<bool, FfiDriveError> {
        let live_guard = self.live.read().await;
        if let Some(ref live) = *live_guard {
            return Ok(live.scheduler.pause_transfer(&task_id)?);
        }
        let Some(task) = self.db.get_transfer(&task_id)? else {
            return Ok(false);
        };
        if matches!(task.status, TransferStatus::Completed | TransferStatus::Cancelled) {
            return Ok(false);
        }
        self.db.update_transfer_status(
            &task_id,
            TransferStatus::Paused,
            Some(task.transferred_bytes),
            Some(task.retry_count),
            None,
            None,
            current_timestamp_secs(),
        )?;
        self.emit_listener_event(TransferEvent::StatusChanged {
            task_id: task.id,
            direction: task.direction,
            status: TransferStatus::Paused,
            transferred_bytes: task.transferred_bytes,
            total_bytes: task.total_bytes,
            next_retry_at: None,
            error: None,
        });
        Ok(true)
    }

    /// Resumes a paused, rate-limited, or failed transfer.
    pub async fn resume_transfer(&self, task_id: String) -> Result<bool, FfiDriveError> {
        let live_guard = self.live.read().await;
        if let Some(ref live) = *live_guard {
            return Ok(live.scheduler.resume_transfer(&task_id)?);
        }
        let Some(task) = self.db.get_transfer(&task_id)? else {
            return Ok(false);
        };
        if matches!(task.status, TransferStatus::Completed | TransferStatus::Running) {
            return Ok(false);
        }
        self.db.update_transfer_status(
            &task_id,
            TransferStatus::Queued,
            Some(task.transferred_bytes),
            Some(task.retry_count),
            None,
            None,
            current_timestamp_secs(),
        )?;
        self.emit_listener_event(TransferEvent::StatusChanged {
            task_id: task.id,
            direction: task.direction,
            status: TransferStatus::Queued,
            transferred_bytes: task.transferred_bytes,
            total_bytes: task.total_bytes,
            next_retry_at: None,
            error: None,
        });
        Ok(true)
    }

    /// Retries a failed, cancelled, or rate-limited transfer with reset retry count.
    pub async fn retry_transfer(&self, task_id: String) -> Result<bool, FfiDriveError> {
        let live_guard = self.live.read().await;
        if let Some(ref live) = *live_guard {
            return Ok(live.scheduler.retry_transfer(&task_id)?);
        }
        let Some(task) = self.db.get_transfer(&task_id)? else {
            return Ok(false);
        };
        if matches!(task.status, TransferStatus::Completed | TransferStatus::Running) {
            return Ok(false);
        }
        self.db.update_transfer_status(
            &task_id,
            TransferStatus::Queued,
            Some(task.transferred_bytes),
            Some(0),
            None,
            None,
            current_timestamp_secs(),
        )?;
        self.emit_listener_event(TransferEvent::StatusChanged {
            task_id: task.id,
            direction: task.direction,
            status: TransferStatus::Queued,
            transferred_bytes: task.transferred_bytes,
            total_bytes: task.total_bytes,
            next_retry_at: None,
            error: None,
        });
        Ok(true)
    }

    /// Signals cancellation for an in-flight transfer and marks the queued task cancelled.
    pub async fn cancel_transfer(&self, task_id: String) -> Result<(), FfiDriveError> {
        let live_guard = self.live.read().await;
        if let Some(ref live) = *live_guard {
            let _ = live.scheduler.cancel_transfer(&task_id)?;
            return Ok(());
        }
        if let Some(task) = self.db.get_transfer(&task_id)? {
            self.db.update_transfer_status(
                &task_id,
                TransferStatus::Cancelled,
                Some(task.transferred_bytes),
                Some(task.retry_count),
                None,
                None,
                current_timestamp_secs(),
            )?;
            self.emit_listener_event(TransferEvent::StatusChanged {
                task_id: task.id,
                direction: task.direction,
                status: TransferStatus::Cancelled,
                transferred_bytes: task.transferred_bytes,
                total_bytes: task.total_bytes,
                next_retry_at: None,
                error: None,
            });
        }
        Ok(())
    }

    /// Reads an arbitrary byte range from a Telegram file (foundation for Media3 streaming).
    pub async fn read_file_range(
        &self,
        chat_id: i64,
        message_id: i64,
        offset: u64,
        limit: u32,
    ) -> Result<Vec<u8>, FfiDriveError> {
        let live_guard = self.live.read().await;
        let live = require_live(&live_guard)?;
        let bytes = live
            .gateway
            .download_range(chat_id, message_id, offset, u64::from(limit))
            .await?;
        Ok(bytes)
    }

    /// Unified random-access stream reader for standard, >2 GiB manifest, and encrypted `TDV1` files.
    pub async fn read_media_stream_range(
        &self,
        file_id: String,
        offset: u64,
        length: u32,
    ) -> Result<Vec<u8>, FfiDriveError> {
        let live_guard = self.live.read().await;
        let live = require_live(&live_guard)?;
        let bytes = self
            .stream_reader
            .read_range(
                &self.db,
                live.gateway.as_ref(),
                &self.vault,
                &file_id,
                offset,
                u64::from(length),
            )
            .await?;
        Ok(bytes)
    }

    /// Fetches a lightweight thumbnail or bounded image preview for `file_id`.
    pub async fn fetch_file_preview(
        &self,
        file_id: String,
        max_bytes: u32,
    ) -> Result<Option<Vec<u8>>, FfiDriveError> {
        let file = self
            .db
            .get_file(&file_id)?
            .ok_or_else(|| FfiDriveError::NotFound {
                detail: format!("file not found: {file_id}"),
            })?;
        if file.is_encrypted {
            return Ok(None);
        }
        let live_guard = self.live.read().await;
        let live = require_live(&live_guard)?;
        let preview = live
            .gateway
            .fetch_preview(file.telegram_chat_id, file.telegram_message_id, max_bytes as usize)
            .await?;
        Ok(preview)
    }
}

impl DriveEngine {
    fn emit_listener_event(&self, event: TransferEvent) {
        if let Ok(guard) = self.listener.lock() {
            if let Some(ref listener) = *guard {
                listener.on_event(event.into());
            }
        }
    }

    fn build_caption_for_file(&self, file: &FileNode) -> Option<String> {
        let virtual_path = match file.folder_id.as_deref() {
            Some(fid) => self.db.resolve_folder_path(fid).ok().and_then(|crumbs| {
                if crumbs.is_empty() {
                    None
                } else {
                    Some(format!(
                        "/{}",
                        crumbs
                            .into_iter()
                            .map(|f| f.name)
                            .collect::<Vec<_>>()
                            .join("/")
                    ))
                }
            }),
            None => None,
        };

        if file.is_encrypted {
            Some(encode_vault_caption(
                None,
                virtual_path.as_deref(),
                &VaultCaptionMeta {
                    original_size: file.size_bytes,
                    mime_type: file.mime_type.clone(),
                    original_name: file.name.clone(),
                },
            ))
        } else {
            update_caption_virtual_path(None, virtual_path.as_deref())
        }
    }

    async fn sync_folder_subtree_captions(&self, folder_id: &str) {
        let Ok((_, files)) = self.db.collect_folder_subtree(folder_id) else {
            return;
        };
        if files.is_empty() {
            return;
        }
        let guard = self.live.read().await;
        let Some(live) = guard.as_ref() else {
            return;
        };
        for file in &files {
            let new_caption = self.build_caption_for_file(file);
            let _ = live
                .gateway
                .update_message_caption(
                    file.telegram_chat_id,
                    file.telegram_message_id,
                    new_caption.as_deref(),
                )
                .await;
        }
    }
}

fn require_live(guard: &Option<LiveConnection>) -> Result<&LiveConnection, FfiDriveError> {
    guard.as_ref().ok_or(FfiDriveError::AuthRequired)
}

#[cfg(test)]
mod tests {
    use super::*;
    use async_trait::async_trait;
    use drive_core::{ChunkManifest, ProgressCallback, RemoteFileEntry, UploadedFile};
    use sha2::{Digest, Sha256};
    use std::collections::HashMap;
    use std::sync::atomic::{AtomicI64, Ordering};

    struct CapturingListener {
        events: Arc<Mutex<Vec<FfiTransferEvent>>>,
    }

    impl TransferEventListener for CapturingListener {
        fn on_event(&self, event: FfiTransferEvent) {
            self.events.lock().expect("lock events").push(event);
        }
    }

    #[derive(Default)]
    struct MockSplitGateway {
        next_msg_id: AtomicI64,
        blobs: Mutex<HashMap<i64, Vec<u8>>>,
        captions: Mutex<Vec<Option<String>>>,
    }

    #[async_trait]
    impl TelegramGateway for MockSplitGateway {
        async fn upload_file(
            &self,
            task: &TransferTask,
            _source: &StorageSource,
            on_progress: ProgressCallback,
        ) -> Result<UploadedFile, DriveError> {
            let bytes = tokio::fs::read(&task.local_path).await?;
            let id = self.next_msg_id.fetch_add(1, Ordering::SeqCst) + 1;
            self.blobs.lock().expect("lock").insert(id, bytes.clone());
            on_progress(bytes.len() as u64);
            Ok(UploadedFile {
                telegram_chat_id: 0,
                telegram_message_id: id,
                telegram_file_unique_id: Some(format!("u-{id}")),
                size_bytes: bytes.len() as u64,
            })
        }

        async fn upload_file_with_caption(
            &self,
            task: &TransferTask,
            source: &StorageSource,
            caption: Option<&str>,
            on_progress: ProgressCallback,
        ) -> Result<UploadedFile, DriveError> {
            self.captions
                .lock()
                .expect("lock captions")
                .push(caption.map(str::to_string));
            self.upload_file(task, source, on_progress).await
        }

        async fn download_range(
            &self,
            _chat_id: i64,
            message_id: i64,
            offset: u64,
            limit: u64,
        ) -> Result<Vec<u8>, DriveError> {
            let blobs = self.blobs.lock().expect("lock");
            let data = blobs
                .get(&message_id)
                .ok_or_else(|| DriveError::NotFound("missing".into()))?;
            let start = (offset as usize).min(data.len());
            let end = start.saturating_add(limit as usize).min(data.len());
            Ok(data[start..end].to_vec())
        }

        async fn list_remote_files(
            &self,
            _source: &StorageSource,
            _limit: usize,
            _offset_message_id: Option<i64>,
        ) -> Result<Vec<RemoteFileEntry>, DriveError> {
            Ok(Vec::new())
        }

        async fn delete_message(&self, _chat_id: i64, _message_id: i64) -> Result<(), DriveError> {
            Ok(())
        }
    }

    #[test]
    fn progress_throttler_coalesces_noise_and_emits_transitions() {
        let mut throttler = ProgressThrottler::new(Duration::from_millis(150), 512 * 1024);
        let t0 = Instant::now();

        let p1 = TransferEvent::Progress {
            task_id: "t1".into(),
            direction: TransferDirection::Upload,
            transferred_bytes: 100,
            total_bytes: 2_000_000,
        };
        assert!(throttler.should_emit(&p1, t0));

        // Too soon and too small delta -> suppressed.
        let p2 = TransferEvent::Progress {
            task_id: "t1".into(),
            direction: TransferDirection::Upload,
            transferred_bytes: 1024,
            total_bytes: 2_000_000,
        };
        assert!(!throttler.should_emit(&p2, t0 + Duration::from_millis(20)));

        // Large byte delta (>= 512 KiB) -> emitted.
        let p3 = TransferEvent::Progress {
            task_id: "t1".into(),
            direction: TransferDirection::Upload,
            transferred_bytes: 600 * 1024,
            total_bytes: 2_000_000,
        };
        assert!(throttler.should_emit(&p3, t0 + Duration::from_millis(40)));

        // Time interval elapsed (>= 150ms) -> emitted.
        let p4 = TransferEvent::Progress {
            task_id: "t1".into(),
            direction: TransferDirection::Upload,
            transferred_bytes: 601 * 1024,
            total_bytes: 2_000_000,
        };
        assert!(throttler.should_emit(&p4, t0 + Duration::from_millis(200)));

        // Completion progress always emitted even immediately after previous event.
        let p_done = TransferEvent::Progress {
            task_id: "t1".into(),
            direction: TransferDirection::Upload,
            transferred_bytes: 2_000_000,
            total_bytes: 2_000_000,
        };
        assert!(throttler.should_emit(&p_done, t0 + Duration::from_millis(201)));

        // State changes always immediate.
        let status = TransferEvent::StatusChanged {
            task_id: "t1".into(),
            direction: TransferDirection::Upload,
            status: TransferStatus::Completed,
            transferred_bytes: 2_000_000,
            total_bytes: 2_000_000,
            next_retry_at: None,
            error: None,
        };
        assert!(throttler.should_emit(&status, t0 + Duration::from_millis(201)));
    }

    #[tokio::test(flavor = "multi_thread", worker_threads = 2)]
    async fn drive_engine_offline_controls_and_manifest_scheduler_round_trip() {
        let dir = std::env::temp_dir().join(format!("drive-ffi-test-{}", Uuid::new_v4()));
        let engine = DriveEngine::open(dir.to_string_lossy().to_string()).expect("open engine");
        let events = Arc::new(Mutex::new(Vec::new()));
        engine.register_transfer_listener(Box::new(CapturingListener {
            events: Arc::clone(&events),
        }));

        let info = engine.engine_info().expect("initial info");
        assert_eq!(info.version, env!("CARGO_PKG_VERSION"));
        assert!(!info.has_saved_session);
        assert_eq!(info.folder_count, 0);

        let folder = engine
            .create_folder(None, "Documents".into(), FfiStorageSource::SavedMessages)
            .expect("create folder");
        let crumbs = engine
            .get_folder_breadcrumbs(folder.id.clone())
            .expect("breadcrumbs");
        assert_eq!(crumbs.len(), 1);
        assert_eq!(crumbs[0].name, "Documents");

        // Enqueue upload offline, exercise pause -> resume -> retry -> cancel transitions.
        let sample = dir.join("note.txt");
        std::fs::write(&sample, b"hello world").expect("write sample");
        let task = engine
            .enqueue_upload(sample.to_string_lossy().to_string(), Some(folder.id.clone()), false)
            .await
            .expect("enqueue upload");
        assert!(engine.pause_transfer(task.id.clone()).await.expect("pause"));
        assert!(engine.resume_transfer(task.id.clone()).await.expect("resume"));
        assert!(engine.retry_transfer(task.id.clone()).await.expect("retry"));
        engine.cancel_transfer(task.id.clone()).await.expect("cancel");

        let transfers = engine.list_transfers().expect("list transfers");
        assert_eq!(transfers.len(), 1);
        assert!(matches!(transfers[0].status, FfiTransferStatus::Cancelled));
        assert!(events.lock().expect("lock events").len() >= 4);

        // Verify scheduler handles split upload (> max_part_bytes) + manifest download transparently.
        let big_src = dir.join("big.bin");
        let big_data: Vec<u8> = (0..(80 * 1024)).map(|i| ((i * 7 + 3) % 251) as u8).collect();
        std::fs::write(&big_src, &big_data).expect("write big");

        let gw = Arc::new(MockSplitGateway::default());
        let sched = TransferScheduler::new(
            engine.db.clone(),
            gw.clone(),
            SchedulerConfig {
                download_chunk_size: 16 * 1024,
                ..SchedulerConfig::default()
            },
        )
        .with_split_settings(32 * 1024, dir.join("tmp"));

        let now = current_timestamp_secs();
        sched
            .enqueue(&TransferTask {
                id: "split-up".into(),
                direction: TransferDirection::Upload,
                status: TransferStatus::Queued,
                local_path: big_src.to_string_lossy().to_string(),
                target_folder_id: Some(folder.id.clone()),
                file_id: Some("big-file".into()),
                file_name: "big.bin".into(),
                total_bytes: big_data.len() as u64,
                transferred_bytes: 0,
                priority: 1,
                retry_count: 0,
                next_retry_at: None,
                last_error: None,
                encrypt_vault: false,
                created_at: now,
                updated_at: now,
            })
            .expect("enqueue split upload");

        for h in sched.dispatch_available().expect("dispatch split upload") {
            h.await.expect("finish split upload");
        }

        let indexed = engine
            .db
            .get_file("big-file")
            .expect("get indexed")
            .expect("file indexed after upload");
        let manifest_json = indexed.manifest_json.expect("manifest persisted");
        let manifest: ChunkManifest = serde_json::from_str(&manifest_json).expect("parse manifest");
        assert_eq!(manifest.parts.len(), 3);

        // Download back via manifest-aware scheduler path.
        let dl_dest = dir.join("big-out.bin");
        sched
            .enqueue(&TransferTask {
                id: "split-dl".into(),
                direction: TransferDirection::Download,
                status: TransferStatus::Queued,
                local_path: dl_dest.to_string_lossy().to_string(),
                target_folder_id: Some(folder.id),
                file_id: Some("big-file".into()),
                file_name: "big.bin".into(),
                total_bytes: big_data.len() as u64,
                transferred_bytes: 0,
                priority: 1,
                retry_count: 0,
                next_retry_at: None,
                last_error: None,
                encrypt_vault: false,
                created_at: now,
                updated_at: now,
            })
            .expect("enqueue manifest download");

        for h in sched.dispatch_available().expect("dispatch manifest dl") {
            h.await.expect("finish manifest dl");
        }

        let restored = std::fs::read(&dl_dest).expect("read restored");
        assert_eq!(restored, big_data);
        assert_eq!(Sha256::digest(&restored).len(), 32);

        // Clear completed transfers removes both completed jobs, leaving the cancelled one.
        let cleared = engine.clear_completed_transfers().expect("clear completed");
        assert_eq!(cleared, 2);
        assert_eq!(engine.list_transfers().expect("remaining").len(), 1);

        // Proxy stays in memory only (never written to plain-text settings table).
        engine
            .set_proxy_config(Some(FfiProxyConfig {
                host: "127.0.0.1".into(),
                port: 1080,
                username: Some("u".into()),
                password: Some("secret".into()),
            }))
            .expect("set proxy");
        assert!(engine.get_proxy_config().is_some());
        assert!(engine
            .db
            .get_setting("proxy_config")
            .expect("settings check")
            .is_none());

        engine.clear_transfer_listener();
        let _ = std::fs::remove_dir_all(&dir);
    }
}
