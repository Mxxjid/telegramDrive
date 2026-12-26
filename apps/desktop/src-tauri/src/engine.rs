use std::collections::HashMap;
use std::fs;
use std::path::{Path, PathBuf};
use std::sync::{Arc, Mutex};
use std::time::{Duration, Instant, SystemTime};

use drive_core::{
    current_timestamp_secs, encode_vault_caption, update_caption_virtual_path, AppCredentials,
    ClientConfig, Database, FileNode, FileSortField, FolderNode, GrammersGateway, MediaFilter,
    SchedulerConfig, SortOrder, StorageSource, SyncEngine, TelegramClient, TelegramGateway,
    TransferDirection, TransferEvent, TransferScheduler, TransferStatus, TransferTask,
    VaultCaptionMeta, VaultSession, DEFAULT_MAX_PART_BYTES,
};
use tauri::{AppHandle, Emitter};
use tokio::sync::{watch, RwLock};
use tokio::task::JoinHandle;
use uuid::Uuid;

use crate::config::{
    default_config_path, default_data_dir, default_download_dir, load_config, save_config,
    DesktopConfig, DesktopProxyConfig,
};
use crate::models::{
    classify_doc_kind, matches_doc_filter, vault_status_str, AuthStateDto, BootstrapStateDto,
    FileDto, FolderContentsDto, FolderDeleteSummaryDto, FolderDto, StorageBreakdownDto,
    TransferDto,
};

const PREVIEW_CACHE_MAX_BYTES: u64 = 64 * 1024 * 1024;
const PROGRESS_THROTTLE_MS: u64 = 150;

struct SpeedState {
    last_time: Instant,
    last_bytes: u64,
    smoothed_bps: u64,
}

struct LiveConnection {
    tg: Arc<TelegramClient>,
    gateway: Arc<GrammersGateway>,
    scheduler: Arc<TransferScheduler>,
    shutdown_tx: watch::Sender<bool>,
    _scheduler_task: JoinHandle<()>,
    _forwarder_task: JoinHandle<()>,
}

pub struct DesktopEngine {
    pub db: Database,
    pub vault: Arc<VaultSession>,
    pub data_dir: PathBuf,
    pub session_path: PathBuf,
    pub temp_dir: PathBuf,
    pub preview_cache_dir: PathBuf,
    pub config_path: PathBuf,
    config: Mutex<DesktopConfig>,
    speeds: Arc<Mutex<HashMap<String, SpeedState>>>,
    live: RwLock<Option<LiveConnection>>,
}

impl DesktopEngine {
    pub fn open_default() -> Result<Arc<Self>, String> {
        let data_dir = default_data_dir();
        let config_path = default_config_path();
        fs::create_dir_all(&data_dir).map_err(|e| format!("failed to create data dir: {e}"))?;

        let preview_cache_dir = data_dir.join("preview_cache");
        let temp_dir = data_dir.join("tmp_parts");
        let session_path = data_dir.join("telegram.session");
        let db_path = data_dir.join("drive.db");

        let db = Database::open(&db_path).map_err(|e| e.to_string())?;
        let _ = db.recover_interrupted_transfers();
        let vault = Arc::new(VaultSession::new(db.clone()));
        let config = load_config(&config_path);

        Ok(Arc::new(Self {
            db,
            vault,
            data_dir,
            session_path,
            temp_dir,
            preview_cache_dir,
            config_path,
            config: Mutex::new(config),
            speeds: Arc::new(Mutex::new(HashMap::new())),
            live: RwLock::new(None),
        }))
    }

    pub fn current_config(&self) -> DesktopConfig {
        self.config.lock().map(|g| g.clone()).unwrap_or_default()
    }

    fn mutate_config(&self, f: impl FnOnce(&mut DesktopConfig)) -> Result<DesktopConfig, String> {
        let mut guard = self
            .config
            .lock()
            .map_err(|_| "config mutex poisoned".to_string())?;
        f(&mut guard);
        let snapshot = guard.clone();
        save_config(&self.config_path, &snapshot)?;
        Ok(snapshot)
    }

    pub fn effective_download_dir(&self) -> PathBuf {
        self.current_config()
            .download_dir
            .filter(|s| !s.trim().is_empty())
            .map(PathBuf::from)
            .unwrap_or_else(default_download_dir)
    }

    pub async fn bootstrap_state(&self) -> Result<BootstrapStateDto, String> {
        let cfg = self.current_config();
        let has_api_credentials = cfg.api_id.is_some_and(|id| id > 0)
            && cfg.api_hash.as_deref().is_some_and(|h| !h.trim().is_empty());

        let (is_connected, auth_state) = match self.live.read().await.as_ref() {
            Some(live) => match live.tg.auth_state().await {
                Ok(st) => (true, st.into()),
                Err(_) => (false, AuthStateDto::SignedOut),
            },
            None => (false, AuthStateDto::SignedOut),
        };

        let vault_status = self
            .vault
            .status()
            .map(vault_status_str)
            .unwrap_or_else(|_| "locked".to_string());

        Ok(BootstrapStateDto {
            version: env!("CARGO_PKG_VERSION").to_string(),
            has_api_credentials,
            api_id: cfg.api_id,
            has_saved_session: self.session_path.exists(),
            is_connected,
            auth_state,
            proxy: cfg.proxy,
            theme: cfg.theme,
            download_dir: self.effective_download_dir().to_string_lossy().to_string(),
            vault_status,
        })
    }

    pub fn save_api_credentials(&self, api_id: i32, api_hash: String) -> Result<(), String> {
        let hash = api_hash.trim();
        if api_id <= 0 {
            return Err("API ID must be a positive integer.".into());
        }
        if hash.len() < 16 {
            return Err("API Hash looks too short — check my.telegram.org/apps.".into());
        }
        self.mutate_config(|cfg| {
            cfg.api_id = Some(api_id);
            cfg.api_hash = Some(hash.to_string());
        })?;
        Ok(())
    }

    pub fn clear_api_credentials(&self) -> Result<(), String> {
        self.mutate_config(|cfg| {
            cfg.api_id = None;
            cfg.api_hash = None;
        })?;
        Ok(())
    }

    pub fn save_proxy_config(&self, proxy: Option<DesktopProxyConfig>) -> Result<(), String> {
        if let Some(ref p) = proxy {
            if p.enabled {
                if p.host.trim().is_empty() {
                    return Err("Proxy host cannot be empty.".into());
                }
                if p.port == 0 {
                    return Err("Proxy port must be between 1 and 65535.".into());
                }
            }
        }
        self.mutate_config(|cfg| {
            cfg.proxy = proxy;
        })?;
        Ok(())
    }

    pub fn save_theme(&self, theme: String) -> Result<(), String> {
        let normalized = match theme.trim().to_ascii_lowercase().as_str() {
            "light" => "light",
            _ => "dark",
        };
        self.mutate_config(|cfg| cfg.theme = normalized.to_string())?;
        Ok(())
    }

    pub fn save_download_dir(&self, dir: String) -> Result<(), String> {
        let trimmed = dir.trim();
        if trimmed.is_empty() {
            self.mutate_config(|cfg| cfg.download_dir = None)?;
        } else {
            fs::create_dir_all(trimmed)
                .map_err(|e| format!("cannot access download directory: {e}"))?;
            self.mutate_config(|cfg| cfg.download_dir = Some(trimmed.to_string()))?;
        }
        Ok(())
    }

    pub async fn connect(&self, app: AppHandle) -> Result<AuthStateDto, String> {
        let cfg = self.current_config();
        let api_id = cfg
            .api_id
            .filter(|&id| id > 0)
            .ok_or_else(|| "API credentials not configured yet.".to_string())?;
        let api_hash = cfg
            .api_hash
            .filter(|h| !h.trim().is_empty())
            .ok_or_else(|| "API Hash not configured yet.".to_string())?;

        let device_model = if cfg!(target_os = "windows") {
            "TelegramDrive Windows Desktop"
        } else if cfg!(target_os = "macos") {
            "TelegramDrive macOS Desktop"
        } else {
            "TelegramDrive Linux Desktop"
        };

        let client_cfg = ClientConfig {
            credentials: AppCredentials { api_id, api_hash },
            session_path: self.session_path.clone(),
            proxy: cfg.proxy.and_then(|p| p.to_core_proxy()),
            device_model: device_model.to_string(),
            app_version: env!("CARGO_PKG_VERSION").to_string(),
        };

        let tg = Arc::new(
            TelegramClient::connect(client_cfg)
                .await
                .map_err(|e| e.to_string())?,
        );
        let gateway = Arc::new(GrammersGateway::new(Arc::clone(&tg)));
        let scheduler = Arc::new(
            TransferScheduler::new(self.db.clone(), gateway.clone(), SchedulerConfig::default())
                .with_split_settings(DEFAULT_MAX_PART_BYTES, self.temp_dir.clone())
                .with_vault_session(Arc::clone(&self.vault)),
        );

        let (shutdown_tx, shutdown_rx) = watch::channel(false);
        let runner = Arc::clone(&scheduler);
        let scheduler_task = tokio::spawn(async move {
            runner.run_until_shutdown(shutdown_rx).await;
        });

        let mut rx = scheduler.subscribe();
        let db_for_events = self.db.clone();
        let speeds_ref = Arc::clone(&self.speeds);
        let app_for_events = app.clone();
        let forwarder_task = tokio::spawn(async move {
            let mut last_progress_emit = Instant::now() - Duration::from_secs(1);
            while let Ok(event) = rx.recv().await {
                let is_progress = matches!(event, TransferEvent::Progress { .. });
                let now = Instant::now();
                match &event {
                    TransferEvent::Progress {
                        task_id,
                        transferred_bytes,
                        ..
                    } => {
                        if let Ok(mut map) = speeds_ref.lock() {
                            let entry = map.entry(task_id.clone()).or_insert(SpeedState {
                                last_time: now,
                                last_bytes: *transferred_bytes,
                                smoothed_bps: 0,
                            });
                            let dt_ms = now.duration_since(entry.last_time).as_millis() as u64;
                            if dt_ms >= 150 && *transferred_bytes >= entry.last_bytes {
                                let instant =
                                    transferred_bytes.saturating_sub(entry.last_bytes) * 1000
                                        / dt_ms;
                                entry.smoothed_bps = (entry.smoothed_bps * 3 + instant) / 4;
                                entry.last_time = now;
                                entry.last_bytes = *transferred_bytes;
                            }
                        }
                        if now.duration_since(last_progress_emit)
                            < Duration::from_millis(PROGRESS_THROTTLE_MS)
                        {
                            continue;
                        }
                        last_progress_emit = now;
                    }
                    TransferEvent::StatusChanged {
                        task_id, status, ..
                    } => {
                        if *status != TransferStatus::Running {
                            if let Ok(mut map) = speeds_ref.lock() {
                                map.remove(task_id);
                            }
                        }
                    }
                    TransferEvent::Enqueued { .. } => {}
                }

                if !is_progress || now == last_progress_emit {
                    if let Ok(list) = build_transfer_dtos(&db_for_events, &speeds_ref) {
                        let _ = app_for_events.emit("transfers:updated", list);
                    }
                }
            }
        });

        let state = tg.auth_state().await.map_err(|e| e.to_string())?;
        let dto: AuthStateDto = state.into();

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
        drop(live_guard);

        let _ = app.emit("connection:changed", &dto);
        Ok(dto)
    }

    pub async fn request_login_code(
        &self,
        app: AppHandle,
        phone: String,
    ) -> Result<AuthStateDto, String> {
        let guard = self.live.read().await;
        let live = guard
            .as_ref()
            .ok_or_else(|| "Not connected to Telegram.".to_string())?;
        let state: AuthStateDto = live
            .tg
            .request_login_code(&phone)
            .await
            .map_err(|e| e.to_string())?
            .into();
        let _ = app.emit("connection:changed", &state);
        Ok(state)
    }

    pub async fn submit_login_code(
        &self,
        app: AppHandle,
        code: String,
    ) -> Result<AuthStateDto, String> {
        let guard = self.live.read().await;
        let live = guard
            .as_ref()
            .ok_or_else(|| "Not connected to Telegram.".to_string())?;
        let state: AuthStateDto = live
            .tg
            .sign_in_with_code(&code)
            .await
            .map_err(|e| e.to_string())?
            .into();
        let _ = app.emit("connection:changed", &state);
        Ok(state)
    }

    pub async fn submit_2fa_password(
        &self,
        app: AppHandle,
        password: String,
    ) -> Result<AuthStateDto, String> {
        let guard = self.live.read().await;
        let live = guard
            .as_ref()
            .ok_or_else(|| "Not connected to Telegram.".to_string())?;
        let state: AuthStateDto = live
            .tg
            .check_password(&password)
            .await
            .map_err(|e| e.to_string())?
            .into();
        let _ = app.emit("connection:changed", &state);
        Ok(state)
    }

    pub async fn sign_out(&self, app: AppHandle) -> Result<(), String> {
        self.vault.lock();
        let live_opt = self.live.write().await.take();
        if let Some(live) = live_opt {
            let _ = live.shutdown_tx.send(true);
            let _ = live.tg.sign_out().await;
        } else if self.session_path.exists() {
            let _ = fs::remove_file(&self.session_path);
        }
        let _ = app.emit("connection:changed", AuthStateDto::SignedOut);
        Ok(())
    }

    pub async fn sync_drive(&self) -> Result<u64, String> {
        let guard = self.live.read().await;
        let live = guard
            .as_ref()
            .ok_or_else(|| "Offline — connect to Telegram first.".to_string())?;
        let report =
            SyncEngine::sync_source(&self.db, live.gateway.as_ref(), &StorageSource::SavedMessages, 100)
                .await
                .map_err(|e| e.to_string())?;
        Ok(report.added_or_updated as u64)
    }

    pub fn list_folder_contents(
        &self,
        folder_id: Option<String>,
        sort_by: Option<String>,
        sort_dir: Option<String>,
    ) -> Result<FolderContentsDto, String> {
        let fid = folder_id.as_deref().filter(|s| !s.trim().is_empty());
        let field = match sort_by.as_deref().unwrap_or("date") {
            "name" => FileSortField::Name,
            "size" => FileSortField::SizeBytes,
            _ => FileSortField::UpdatedAt,
        };
        let order = match sort_dir.as_deref().unwrap_or("desc") {
            "asc" => SortOrder::Asc,
            _ => SortOrder::Desc,
        };

        let folders: Vec<FolderDto> = self
            .db
            .list_folders(fid)
            .map_err(|e| e.to_string())?
            .into_iter()
            .map(Into::into)
            .collect();
        let files: Vec<FileDto> = self
            .db
            .list_files_sorted(fid, field, order, 500, 0)
            .map_err(|e| e.to_string())?
            .into_iter()
            .map(Into::into)
            .collect();
        let breadcrumbs: Vec<FolderDto> = match fid {
            Some(id) => self
                .db
                .resolve_folder_path(id)
                .map_err(|e| e.to_string())?
                .into_iter()
                .map(Into::into)
                .collect(),
            None => Vec::new(),
        };

        Ok(FolderContentsDto {
            current_folder_id: fid.map(str::to_string),
            breadcrumbs,
            folders,
            files,
        })
    }

    pub fn list_all_folders(&self) -> Result<Vec<FolderDto>, String> {
        Ok(self
            .db
            .list_all_folders()
            .map_err(|e| e.to_string())?
            .into_iter()
            .map(Into::into)
            .collect())
    }

    pub fn search_files(&self, query: String) -> Result<Vec<FileDto>, String> {
        Ok(self
            .db
            .search_files(&query, 100)
            .map_err(|e| e.to_string())?
            .into_iter()
            .map(Into::into)
            .collect())
    }

    pub fn list_media_files(&self, filter: String) -> Result<Vec<FileDto>, String> {
        let f = match filter.as_str() {
            "photos" => MediaFilter::Photo,
            "videos" => MediaFilter::Video,
            "audio" => MediaFilter::Audio,
            _ => MediaFilter::All,
        };
        Ok(self
            .db
            .list_media_files(f, 500, 0)
            .map_err(|e| e.to_string())?
            .into_iter()
            .map(Into::into)
            .collect())
    }

    pub fn list_doc_files(&self, filter: String) -> Result<Vec<FileDto>, String> {
        let all = self
            .db
            .list_all_drive_files(1000, 0)
            .map_err(|e| e.to_string())?;
        Ok(all
            .into_iter()
            .filter(|f| {
                classify_doc_kind(&f.name, &f.mime_type, f.is_encrypted)
                    .is_some_and(|k| matches_doc_filter(k, filter.as_str()))
            })
            .map(Into::into)
            .collect())
    }

    pub fn create_folder(&self, parent_id: Option<String>, name: String) -> Result<FolderDto, String> {
        let trimmed = drive_core::db::validate_folder_name(&name).map_err(|e| e.to_string())?;
        let now = current_timestamp_secs();
        let node = FolderNode {
            id: Uuid::new_v4().to_string(),
            parent_id: parent_id.filter(|s| !s.trim().is_empty()),
            name: trimmed,
            source: StorageSource::SavedMessages,
            created_at: now,
            updated_at: now,
        };
        self.db.upsert_folder(&node).map_err(|e| e.to_string())?;
        Ok(node.into())
    }

    pub async fn rename_folder(&self, folder_id: String, new_name: String) -> Result<FolderDto, String> {
        let updated = self
            .db
            .rename_folder(&folder_id, &new_name)
            .map_err(|e| e.to_string())?;
        self.sync_folder_subtree_captions(&updated.id).await;
        Ok(updated.into())
    }

    pub async fn move_folder(
        &self,
        folder_id: String,
        target_parent_id: Option<String>,
    ) -> Result<FolderDto, String> {
        let updated = self
            .db
            .move_folder(&folder_id, target_parent_id.as_deref())
            .map_err(|e| e.to_string())?;
        self.sync_folder_subtree_captions(&updated.id).await;
        Ok(updated.into())
    }

    pub fn folder_stats(&self, folder_id: String) -> Result<FolderDeleteSummaryDto, String> {
        self.db
            .folder_stats(&folder_id)
            .map(Into::into)
            .map_err(|e| e.to_string())
    }

    pub async fn delete_folder(
        &self,
        folder_id: String,
        delete_remote: bool,
    ) -> Result<FolderDeleteSummaryDto, String> {
        let (_ids, files) = self
            .db
            .collect_folder_subtree(&folder_id)
            .map_err(|e| e.to_string())?;
        if delete_remote && !files.is_empty() {
            let mut by_chat: HashMap<i64, Vec<i64>> = HashMap::new();
            for file in &files {
                let entry = by_chat.entry(file.telegram_chat_id).or_default();
                for mid in file.telegram_message_ids() {
                    if !entry.contains(&mid) {
                        entry.push(mid);
                    }
                }
            }
            if let Some(live) = self.live.read().await.as_ref() {
                for (chat_id, msg_ids) in by_chat {
                    let _ = live.gateway.delete_messages(chat_id, &msg_ids).await;
                }
            }
        }
        self.db
            .delete_folder_recursive(&folder_id)
            .map(Into::into)
            .map_err(|e| e.to_string())
    }

    pub async fn move_file(
        &self,
        file_id: String,
        target_folder_id: Option<String>,
    ) -> Result<FileDto, String> {
        let moved = self
            .db
            .move_file(&file_id, target_folder_id.as_deref())
            .map_err(|e| e.to_string())?;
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

    pub async fn delete_file(&self, file_id: String, delete_remote: bool) -> Result<bool, String> {
        let Some(file) = self.db.get_file(&file_id).map_err(|e| e.to_string())? else {
            return Ok(false);
        };
        if delete_remote {
            let guard = self.live.read().await;
            if let Some(live) = guard.as_ref() {
                let ids = file.telegram_message_ids();
                live.gateway
                    .delete_messages(file.telegram_chat_id, &ids)
                    .await
                    .map_err(|e| e.to_string())?;
            }
        }
        self.db.delete_file(&file_id).map_err(|e| e.to_string())
    }

    pub fn get_storage_breakdown(&self) -> Result<StorageBreakdownDto, String> {
        self.db
            .storage_breakdown()
            .map(Into::into)
            .map_err(|e| e.to_string())
    }

    pub fn get_cache_size(&self) -> u64 {
        dir_size(&self.preview_cache_dir)
    }

    pub fn clear_preview_cache(&self) -> Result<u64, String> {
        let freed = dir_size(&self.preview_cache_dir);
        if self.preview_cache_dir.exists() {
            fs::remove_dir_all(&self.preview_cache_dir)
                .map_err(|e| format!("failed to clear cache: {e}"))?;
        }
        Ok(freed)
    }

    pub async fn get_file_preview(&self, file_id: String) -> Result<Vec<u8>, String> {
        let file = self
            .db
            .get_file(&file_id)
            .map_err(|e| e.to_string())?
            .ok_or_else(|| "file not found".to_string())?;
        if file.is_encrypted {
            return Err("preview unavailable for encrypted Vault files".into());
        }

        let cache_path = self.preview_cache_dir.join(format!("{}.img", file.id));
        if cache_path.exists() {
            if let Ok(bytes) = fs::read(&cache_path) {
                if !bytes.is_empty() {
                    return Ok(bytes);
                }
            }
        }

        let guard = self.live.read().await;
        let live = guard
            .as_ref()
            .ok_or_else(|| "offline — preview not cached".to_string())?;
        let preview = live
            .gateway
            .fetch_preview(file.telegram_chat_id, file.telegram_message_id, 512 * 1024)
            .await
            .map_err(|e| e.to_string())?
            .ok_or_else(|| "no preview available".to_string())?;

        let _ = fs::create_dir_all(&self.preview_cache_dir);
        let _ = fs::write(&cache_path, &preview);
        evict_preview_cache(&self.preview_cache_dir, PREVIEW_CACHE_MAX_BYTES);
        Ok(preview)
    }

    pub async fn enqueue_uploads(
        &self,
        app: AppHandle,
        file_paths: Vec<String>,
        folder_id: Option<String>,
        to_vault: bool,
    ) -> Result<Vec<TransferDto>, String> {
        if to_vault && !self.vault.is_unlocked() {
            return Err("Vault is locked — unlock before uploading encrypted files.".into());
        }
        let target_folder = folder_id.filter(|s| !s.trim().is_empty());
        let mut created = Vec::new();
        let guard = self.live.read().await;

        for raw_path in file_paths {
            let path = PathBuf::from(raw_path.trim());
            let meta = fs::metadata(&path)
                .map_err(|e| format!("cannot read '{}': {e}", path.display()))?;
            if meta.is_dir() {
                continue;
            }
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
                local_path: path.to_string_lossy().to_string(),
                target_folder_id: target_folder.clone(),
                file_id: None,
                file_name,
                total_bytes: meta.len(),
                transferred_bytes: 0,
                priority: 0,
                retry_count: 0,
                next_retry_at: None,
                last_error: None,
                encrypt_vault: to_vault,
                created_at: now,
                updated_at: now,
            };

            if let Some(live) = guard.as_ref() {
                live.scheduler.enqueue(&task).map_err(|e| e.to_string())?;
            } else {
                self.db.enqueue_transfer(&task).map_err(|e| e.to_string())?;
            }
            created.push(TransferDto::from_core(task, 0));
        }
        drop(guard);

        self.emit_transfers(&app);
        Ok(created)
    }

    pub async fn enqueue_download(
        &self,
        app: AppHandle,
        file_id: String,
        dest_path: Option<String>,
    ) -> Result<TransferDto, String> {
        let file = self
            .db
            .get_file(&file_id)
            .map_err(|e| e.to_string())?
            .ok_or_else(|| "File not found.".to_string())?;
        if file.is_encrypted && !self.vault.is_unlocked() {
            return Err("Vault is locked — unlock before downloading encrypted files.".into());
        }

        let target_path = match dest_path.filter(|s| !s.trim().is_empty()) {
            Some(p) => PathBuf::from(p),
            None => {
                let dir = self.effective_download_dir();
                fs::create_dir_all(&dir)
                    .map_err(|e| format!("failed to create download dir: {e}"))?;
                dir.join(sanitize_filename(&file.name))
            }
        };

        let now = current_timestamp_secs();
        let task = TransferTask {
            id: Uuid::new_v4().to_string(),
            direction: TransferDirection::Download,
            status: TransferStatus::Queued,
            local_path: target_path.to_string_lossy().to_string(),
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

        let guard = self.live.read().await;
        if let Some(live) = guard.as_ref() {
            live.scheduler.enqueue(&task).map_err(|e| e.to_string())?;
        } else {
            self.db.enqueue_transfer(&task).map_err(|e| e.to_string())?;
        }
        drop(guard);

        self.emit_transfers(&app);
        Ok(TransferDto::from_core(task, 0))
    }

    pub async fn pause_transfer(&self, app: AppHandle, id: String) -> Result<bool, String> {
        let guard = self.live.read().await;
        let ok = if let Some(live) = guard.as_ref() {
            live.scheduler.pause_transfer(&id).map_err(|e| e.to_string())?
        } else {
            self.update_offline_status(&id, TransferStatus::Paused)?
        };
        drop(guard);
        self.emit_transfers(&app);
        Ok(ok)
    }

    pub async fn resume_transfer(&self, app: AppHandle, id: String) -> Result<bool, String> {
        let guard = self.live.read().await;
        let ok = if let Some(live) = guard.as_ref() {
            live.scheduler.resume_transfer(&id).map_err(|e| e.to_string())?
        } else {
            self.update_offline_status(&id, TransferStatus::Queued)?
        };
        drop(guard);
        self.emit_transfers(&app);
        Ok(ok)
    }

    pub async fn retry_transfer(&self, app: AppHandle, id: String) -> Result<bool, String> {
        let guard = self.live.read().await;
        let ok = if let Some(live) = guard.as_ref() {
            live.scheduler.retry_transfer(&id).map_err(|e| e.to_string())?
        } else {
            self.update_offline_status(&id, TransferStatus::Queued)?
        };
        drop(guard);
        self.emit_transfers(&app);
        Ok(ok)
    }

    pub async fn cancel_transfer(&self, app: AppHandle, id: String) -> Result<bool, String> {
        let guard = self.live.read().await;
        let ok = if let Some(live) = guard.as_ref() {
            live.scheduler.cancel_transfer(&id).map_err(|e| e.to_string())?
        } else {
            self.update_offline_status(&id, TransferStatus::Cancelled)?
        };
        drop(guard);
        self.emit_transfers(&app);
        Ok(ok)
    }

    pub async fn pause_all_transfers(&self, app: AppHandle) -> Result<u64, String> {
        let tasks = self.db.list_transfers().map_err(|e| e.to_string())?;
        let mut count = 0u64;
        for t in tasks {
            if matches!(t.status, TransferStatus::Running | TransferStatus::Queued)
                && self.pause_transfer(app.clone(), t.id).await?
            {
                count += 1;
            }
        }
        Ok(count)
    }

    pub fn clear_completed_transfers(&self, app: AppHandle) -> Result<u64, String> {
        let removed = self
            .db
            .clear_completed_transfers()
            .map_err(|e| e.to_string())? as u64;
        self.emit_transfers(&app);
        Ok(removed)
    }

    pub fn list_transfers(&self) -> Result<Vec<TransferDto>, String> {
        build_transfer_dtos(&self.db, &self.speeds)
    }

    pub fn vault_status(&self) -> Result<String, String> {
        self.vault
            .status()
            .map(vault_status_str)
            .map_err(|e| e.to_string())
    }

    pub async fn vault_setup(&self, passphrase: String) -> Result<String, String> {
        let vault = Arc::clone(&self.vault);
        tokio::task::spawn_blocking(move || vault.setup(&passphrase))
            .await
            .map_err(|e| e.to_string())?
            .map_err(|e| e.to_string())?;
        self.vault_status()
    }

    pub async fn vault_unlock(&self, passphrase: String) -> Result<String, String> {
        let vault = Arc::clone(&self.vault);
        tokio::task::spawn_blocking(move || vault.unlock(&passphrase))
            .await
            .map_err(|e| e.to_string())?
            .map_err(|e| e.to_string())?;
        self.vault_status()
    }

    pub fn vault_lock(&self) -> Result<String, String> {
        self.vault.lock();
        self.vault_status()
    }

    pub fn list_vault_files(&self) -> Result<Vec<FileDto>, String> {
        if !self.vault.is_unlocked() {
            return Ok(Vec::new());
        }
        Ok(self
            .db
            .list_vault_files(500, 0)
            .map_err(|e| e.to_string())?
            .into_iter()
            .map(Into::into)
            .collect())
    }

    fn update_offline_status(&self, id: &str, status: TransferStatus) -> Result<bool, String> {
        let Some(task) = self.db.get_transfer(id).map_err(|e| e.to_string())? else {
            return Ok(false);
        };
        if task.status == TransferStatus::Completed {
            return Ok(false);
        }
        self.db
            .update_transfer_status(
                id,
                status,
                Some(task.transferred_bytes),
                Some(task.retry_count),
                None,
                None,
                current_timestamp_secs(),
            )
            .map_err(|e| e.to_string())?;
        Ok(true)
    }

    fn emit_transfers(&self, app: &AppHandle) {
        if let Ok(list) = build_transfer_dtos(&self.db, &self.speeds) {
            let _ = app.emit("transfers:updated", list);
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
            let caption = self.build_caption_for_file(file);
            let _ = live
                .gateway
                .update_message_caption(
                    file.telegram_chat_id,
                    file.telegram_message_id,
                    caption.as_deref(),
                )
                .await;
        }
    }
}

fn build_transfer_dtos(
    db: &Database,
    speeds: &Mutex<HashMap<String, SpeedState>>,
) -> Result<Vec<TransferDto>, String> {
    let tasks = db.list_transfers().map_err(|e| e.to_string())?;
    let speed_map = speeds.lock().ok();
    Ok(tasks
        .into_iter()
        .map(|t| {
            let bps = speed_map
                .as_ref()
                .and_then(|m| m.get(&t.id))
                .map(|s| s.smoothed_bps)
                .unwrap_or(0);
            TransferDto::from_core(t, bps)
        })
        .collect())
}

fn sanitize_filename(name: &str) -> String {
    let cleaned: String = name
        .chars()
        .map(|c| match c {
            '/' | '\\' | '\0' | ':' | '*' | '?' | '"' | '<' | '>' | '|' => '_',
            other => other,
        })
        .collect();
    let trimmed = cleaned.trim();
    if trimmed.is_empty() {
        "download.bin".to_string()
    } else {
        trimmed.to_string()
    }
}

fn dir_size(dir: &Path) -> u64 {
    let Ok(entries) = fs::read_dir(dir) else {
        return 0;
    };
    entries
        .filter_map(|e| e.ok())
        .filter_map(|e| e.metadata().ok())
        .filter(|m| m.is_file())
        .map(|m| m.len())
        .sum()
}

fn evict_preview_cache(dir: &Path, max_bytes: u64) {
    let Ok(entries) = fs::read_dir(dir) else {
        return;
    };
    let mut files: Vec<(PathBuf, u64, SystemTime)> = entries
        .filter_map(|e| e.ok())
        .filter_map(|e| {
            let meta = e.metadata().ok()?;
            if !meta.is_file() {
                return None;
            }
            let modified = meta.modified().unwrap_or(SystemTime::UNIX_EPOCH);
            Some((e.path(), meta.len(), modified))
        })
        .collect();

    let mut total: u64 = files.iter().map(|(_, sz, _)| *sz).sum();
    if total <= max_bytes {
        return;
    }
    files.sort_by_key(|(_, _, t)| *t);
    for (path, sz, _) in files {
        if total <= max_bytes {
            break;
        }
        if fs::remove_file(&path).is_ok() {
            total = total.saturating_sub(sz);
        }
    }
}
