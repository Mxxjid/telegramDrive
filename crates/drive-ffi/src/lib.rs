//! Thin UniFFI proc-macro bridge exposing `drive-core` to Kotlin/Android.

use std::path::PathBuf;
use std::sync::{Arc, Mutex};

use drive_core::{
    current_timestamp_secs, AppCredentials, AuthState, ClientConfig, Database, DriveChannel,
    DriveError, FileNode, FileSortField, FolderNode, GrammersGateway, ProxyConfig,
    SchedulerConfig, SortOrder, StorageSource, SyncEngine, TelegramClient, TelegramGateway,
    TransferDirection, TransferEvent, TransferScheduler, TransferStatus, TransferTask,
};
use thiserror::Error;
use tokio::sync::{watch, RwLock};
use tokio::task::JoinHandle;
use uuid::Uuid;

uniffi::setup_scaffolding!();

// -----------------------------------------------------------------------------
// FFI Errors & DTOs
// -----------------------------------------------------------------------------

#[derive(Debug, Clone, Error, uniffi::Error)]
pub enum FfiDriveError {
    #[error("storage error: {message}")]
    Storage { message: String },

    #[error("crypto error: {message}")]
    Crypto { message: String },

    #[error("invalid input: {message}")]
    InvalidInput { message: String },

    #[error("not found: {message}")]
    NotFound { message: String },

    #[error("network error: {message}")]
    Network { message: String },

    #[error("authentication required")]
    AuthRequired,

    #[error("flood wait: retry after {seconds}s")]
    FloodWait { seconds: u32 },

    #[error("transfer cancelled")]
    TransferCancelled,

    #[error("internal error: {message}")]
    Internal { message: String },
}

impl From<DriveError> for FfiDriveError {
    fn from(err: DriveError) -> Self {
        match err {
            DriveError::Storage(message) => Self::Storage { message },
            DriveError::Crypto(message) => Self::Crypto { message },
            DriveError::InvalidInput(message) => Self::InvalidInput { message },
            DriveError::NotFound(message) => Self::NotFound { message },
            DriveError::Network(message) => Self::Network { message },
            DriveError::AuthRequired => Self::AuthRequired,
            DriveError::FloodWait { seconds } => Self::FloodWait { seconds },
            DriveError::TransferCancelled => Self::TransferCancelled,
            DriveError::Internal(message) => Self::Internal { message },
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

/// Foreign callback interface receiving live transfer events without UI polling.
#[uniffi::export(callback_interface)]
pub trait TransferEventListener: Send + Sync {
    fn on_event(&self, event: FfiTransferEvent);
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
                message: "data_dir must not be empty".into(),
            });
        }
        std::fs::create_dir_all(&dir).map_err(|e| FfiDriveError::Storage {
            message: e.to_string(),
        })?;

        let db_path = dir.join("drive.db");
        let session_path = dir.join("telegram.session");
        let db = Database::open(&db_path)?;
        let _ = db.recover_interrupted_transfers()?;

        Ok(Arc::new(Self {
            db,
            session_path,
            proxy_config: Mutex::new(None),
            listener: Arc::new(Mutex::new(None)),
            live: RwLock::new(None),
        }))
    }

    /// Returns core version, credential build status, and live local SQLite counts.
    pub fn engine_info(&self) -> Result<FfiEngineInfo, FfiDriveError> {
        Ok(FfiEngineInfo {
            version: env!("CARGO_PKG_VERSION").to_string(),
            has_built_in_credentials: AppCredentials::from_build_env().is_some(),
            folder_count: self.db.count_folders()?,
            file_count: self.db.count_files()?,
            pending_transfer_count: self.db.count_pending_transfers()?,
        })
    }

    /// Registers or clears the callback listener receiving live transfer lifecycle/progress events.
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
                    message: "proxy host must not be empty".into(),
                });
            }
            if cfg.port == 0 {
                return Err(FfiDriveError::InvalidInput {
                    message: "proxy port must be greater than zero".into(),
                });
            }
        }
        let mut guard = self.proxy_config.lock().map_err(|_| FfiDriveError::Internal {
            message: "proxy mutex poisoned".into(),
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

    /// Creates a new logical folder in the local SQLite index.
    pub fn create_folder(
        &self,
        parent_id: Option<String>,
        name: String,
        source: FfiStorageSource,
    ) -> Result<FfiFolderNode, FfiDriveError> {
        let trimmed = name.trim();
        if trimmed.is_empty() {
            return Err(FfiDriveError::InvalidInput {
                message: "folder name must not be empty".into(),
            });
        }
        let now = current_timestamp_secs();
        let node = FolderNode {
            id: Uuid::new_v4().to_string(),
            parent_id: parent_id.filter(|s| !s.trim().is_empty()),
            name: trimmed.to_string(),
            source: source.into(),
            created_at: now,
            updated_at: now,
        };
        self.db.upsert_folder(&node)?;
        Ok(node.into())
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
                    message: "both custom_api_id and custom_api_hash must be supplied together"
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
        let scheduler = Arc::new(TransferScheduler::new(
            self.db.clone(),
            gateway.clone(),
            SchedulerConfig::default(),
        ));

        let (shutdown_tx, shutdown_rx) = watch::channel(false);
        let scheduler_runner = Arc::clone(&scheduler);
        let scheduler_task = tokio::spawn(async move {
            scheduler_runner.run_until_shutdown(shutdown_rx).await;
        });

        let mut rx = scheduler.subscribe();
        let listener_ref = Arc::clone(&self.listener);
        let forwarder_task = tokio::spawn(async move {
            while let Ok(event) = rx.recv().await {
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

    /// Signs out remotely, disconnects the MTProto pool, and removes the local session file.
    pub async fn sign_out(&self) -> Result<(), FfiDriveError> {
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

    /// Enqueues a local file upload into the persistent transfer queue.
    pub async fn enqueue_upload(
        &self,
        local_path: String,
        folder_id: Option<String>,
        encrypt_vault: bool,
    ) -> Result<FfiTransferTask, FfiDriveError> {
        if encrypt_vault {
            return Err(FfiDriveError::InvalidInput {
                message: "Vault encryption requires an unlocked Vault passphrase (Phase 4)".into(),
            });
        }
        let path = PathBuf::from(local_path.trim());
        let meta = std::fs::metadata(&path).map_err(|e| FfiDriveError::Storage {
            message: e.to_string(),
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
            created_at: now,
            updated_at: now,
        };

        let live_guard = self.live.read().await;
        if let Some(ref live) = *live_guard {
            live.scheduler.enqueue(&task)?;
        } else {
            self.db.enqueue_transfer(&task)?;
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
                message: format!("file not found: {file_id}"),
            })?;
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
            created_at: now,
            updated_at: now,
        };

        let live_guard = self.live.read().await;
        if let Some(ref live) = *live_guard {
            live.scheduler.enqueue(&task)?;
        } else {
            self.db.enqueue_transfer(&task)?;
        }
        Ok(task.into())
    }

    /// Signals cancellation for an in-flight upload and marks the queued task cancelled.
    pub async fn cancel_transfer(&self, task_id: String) -> Result<(), FfiDriveError> {
        let live_guard = self.live.read().await;
        if let Some(ref live) = *live_guard {
            live.gateway.cancel_transfer(&task_id);
        }
        self.db.update_transfer_status(
            &task_id,
            TransferStatus::Cancelled,
            None,
            None,
            None,
            None,
            current_timestamp_secs(),
        )?;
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
}

fn require_live(
    guard: &Option<LiveConnection>,
) -> Result<&LiveConnection, FfiDriveError> {
    guard.as_ref().ok_or(FfiDriveError::AuthRequired)
}

#[cfg(test)]
mod tests {
    use super::*;
    use drive_core::FileNode;

    #[test]
    fn drive_engine_opens_creates_folders_and_searches_offline() {
        let dir = std::env::temp_dir().join(format!("drive-ffi-test-{}", Uuid::new_v4()));
        let engine = DriveEngine::open(dir.to_string_lossy().to_string()).expect("open engine");

        let info = engine.engine_info().expect("initial info");
        assert_eq!(info.version, env!("CARGO_PKG_VERSION"));
        assert_eq!(info.folder_count, 0);
        assert_eq!(info.file_count, 0);
        assert_eq!(info.pending_transfer_count, 0);

        let folder = engine
            .create_folder(None, "Documents".into(), FfiStorageSource::SavedMessages)
            .expect("create folder");
        assert_eq!(folder.name, "Documents");

        let folders = engine.list_folders(None).expect("list root folders");
        assert_eq!(folders.len(), 1);
        assert_eq!(folders[0].id, folder.id);

        // Seed a file directly through drive-core DB to verify FTS5 search through FFI surface.
        let now = current_timestamp_secs();
        engine
            .db
            .upsert_file(&FileNode {
                id: "f-1".into(),
                folder_id: Some(folder.id.clone()),
                name: "architecture-spec.pdf".into(),
                mime_type: "application/pdf".into(),
                size_bytes: 8192,
                telegram_chat_id: 0,
                telegram_message_id: 99,
                telegram_file_unique_id: None,
                sha256: None,
                is_encrypted: false,
                manifest_json: None,
                created_at: now,
                updated_at: now,
            })
            .expect("seed file");

        let hits = engine
            .search_files("arch".into(), 10)
            .expect("search via ffi");
        assert_eq!(hits.len(), 1);
        assert_eq!(hits[0].name, "architecture-spec.pdf");

        let info_after = engine.engine_info().expect("updated info");
        assert_eq!(info_after.folder_count, 1);
        assert_eq!(info_after.file_count, 1);

        // Proxy stays in memory and must not persist in plain-text settings table.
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
            .expect("query settings")
            .is_none());

        let _ = std::fs::remove_dir_all(&dir);
    }
}
