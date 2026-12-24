//! Concurrency-bounded transfer scheduler backed by SQLite and `TelegramGateway`.

use std::io::SeekFrom;
use std::path::{Path, PathBuf};
use std::sync::Arc;
use std::time::Duration;

use tokio::fs::OpenOptions;
use tokio::io::{AsyncSeekExt, AsyncWriteExt};
use tokio::sync::{broadcast, watch, Notify, Semaphore};
use tokio::task::JoinHandle;
use tracing::{debug, warn};
use uuid::Uuid;

use crate::crypto::session::VaultSession;
use crate::crypto::vault::{
    decrypt_stream, encrypt_stream, encrypted_file_size, generate_salt, DEFAULT_CHUNK_SIZE,
};
use crate::db::Database;
use crate::error::DriveError;
use crate::gateway::{ProgressCallback, TelegramGateway, UploadCheckpoint};
use crate::models::{
    current_timestamp_secs, ChunkManifest, FileNode, StorageSource, TransferDirection,
    TransferStatus, TransferTask,
};
use crate::sync::{encode_vault_caption, encode_virtual_path_caption, VaultCaptionMeta};
use crate::transfer::splitter::{ChunkSplitter, DEFAULT_MAX_PART_BYTES};

const DEFAULT_EVENT_CAPACITY: usize = 256;

/// Runtime configuration controlling transfer concurrency, chunking, and rate-limit retries.
#[derive(Debug, Clone, Copy)]
pub struct SchedulerConfig {
    pub max_concurrent_uploads: usize,
    pub max_concurrent_downloads: usize,
    pub download_chunk_size: u64,
    pub poll_interval: Duration,
    pub max_flood_wait_retries: u32,
}

impl Default for SchedulerConfig {
    fn default() -> Self {
        Self {
            max_concurrent_uploads: 2,
            max_concurrent_downloads: 3,
            download_chunk_size: 512 * 1024,
            poll_interval: Duration::from_millis(500),
            max_flood_wait_retries: 8,
        }
    }
}

/// Reactive state/progress event emitted over a `tokio::sync::broadcast` channel.
#[derive(Debug, Clone, PartialEq, Eq)]
pub enum TransferEvent {
    Enqueued {
        task_id: String,
        direction: TransferDirection,
    },
    StatusChanged {
        task_id: String,
        direction: TransferDirection,
        status: TransferStatus,
        transferred_bytes: u64,
        total_bytes: u64,
        next_retry_at: Option<i64>,
        error: Option<String>,
    },
    Progress {
        task_id: String,
        direction: TransferDirection,
        transferred_bytes: u64,
        total_bytes: u64,
    },
}

/// Schedules persistent upload and download tasks with strict per-direction concurrency limits.
pub struct TransferScheduler {
    db: Database,
    gateway: Arc<dyn TelegramGateway>,
    config: SchedulerConfig,
    max_part_bytes: u64,
    temp_dir: PathBuf,
    vault: Option<Arc<VaultSession>>,
    upload_semaphore: Arc<Semaphore>,
    download_semaphore: Arc<Semaphore>,
    events: broadcast::Sender<TransferEvent>,
    notify: Arc<Notify>,
}

impl TransferScheduler {
    /// Creates a new scheduler enforcing `config.max_concurrent_uploads` and
    /// `config.max_concurrent_downloads` via independent semaphores.
    pub fn new(db: Database, gateway: Arc<dyn TelegramGateway>, config: SchedulerConfig) -> Self {
        let upload_limit = config.max_concurrent_uploads.max(1);
        let download_limit = config.max_concurrent_downloads.max(1);
        let (events, _) = broadcast::channel(DEFAULT_EVENT_CAPACITY);

        Self {
            db,
            gateway,
            config: SchedulerConfig {
                max_concurrent_uploads: upload_limit,
                max_concurrent_downloads: download_limit,
                download_chunk_size: config.download_chunk_size.max(1),
                ..config
            },
            max_part_bytes: DEFAULT_MAX_PART_BYTES,
            temp_dir: std::env::temp_dir().join("telegram-drive-parts"),
            vault: None,
            upload_semaphore: Arc::new(Semaphore::new(upload_limit)),
            download_semaphore: Arc::new(Semaphore::new(download_limit)),
            events,
            notify: Arc::new(Notify::new()),
        }
    }

    /// Configures split-upload threshold and staging directory for >2 GiB manifests.
    pub fn with_split_settings(mut self, max_part_bytes: u64, temp_dir: PathBuf) -> Self {
        self.max_part_bytes = max_part_bytes.max(1);
        self.temp_dir = temp_dir;
        self
    }

    /// Attaches an in-memory [`VaultSession`] enabling streaming `TDV1` Vault uploads/downloads.
    pub fn with_vault_session(mut self, vault: Arc<VaultSession>) -> Self {
        self.vault = Some(vault);
        self
    }

    /// Subscribes to live transfer lifecycle and progress events.
    pub fn subscribe(&self) -> broadcast::Receiver<TransferEvent> {
        self.events.subscribe()
    }

    /// Persists a new transfer task, notifies subscribers, and wakes the dispatch loop.
    pub fn enqueue(&self, task: &TransferTask) -> Result<(), DriveError> {
        self.db.enqueue_transfer(task)?;
        let _ = self.events.send(TransferEvent::Enqueued {
            task_id: task.id.clone(),
            direction: task.direction,
        });
        self.notify.notify_one();
        Ok(())
    }

    /// Pauses a transfer while preserving `transferred_bytes` for later resume.
    pub fn pause_transfer(&self, task_id: &str) -> Result<bool, DriveError> {
        let Some(task) = self.db.get_transfer(task_id)? else {
            return Ok(false);
        };
        if matches!(task.status, TransferStatus::Completed | TransferStatus::Cancelled) {
            return Ok(false);
        }
        let now = current_timestamp_secs();
        self.db.update_transfer_status(
            task_id,
            TransferStatus::Paused,
            Some(task.transferred_bytes),
            Some(task.retry_count),
            None,
            None,
            now,
        )?;
        self.gateway.cancel_transfer(task_id);
        self.gateway.pause_transfer(task_id);
        let _ = self.events.send(TransferEvent::StatusChanged {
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

    /// Resumes a paused, rate-limited, or failed transfer by returning it to `Queued`.
    pub fn resume_transfer(&self, task_id: &str) -> Result<bool, DriveError> {
        let Some(task) = self.db.get_transfer(task_id)? else {
            return Ok(false);
        };
        if matches!(task.status, TransferStatus::Completed | TransferStatus::Running) {
            return Ok(false);
        }
        let now = current_timestamp_secs();
        self.db.update_transfer_status(
            task_id,
            TransferStatus::Queued,
            Some(task.transferred_bytes),
            Some(task.retry_count),
            None,
            None,
            now,
        )?;
        let _ = self.events.send(TransferEvent::StatusChanged {
            task_id: task.id,
            direction: task.direction,
            status: TransferStatus::Queued,
            transferred_bytes: task.transferred_bytes,
            total_bytes: task.total_bytes,
            next_retry_at: None,
            error: None,
        });
        self.notify.notify_one();
        Ok(true)
    }

    /// Retries a failed, cancelled, or rate-limited transfer from saved progress.
    pub fn retry_transfer(&self, task_id: &str) -> Result<bool, DriveError> {
        let Some(task) = self.db.get_transfer(task_id)? else {
            return Ok(false);
        };
        if matches!(task.status, TransferStatus::Completed | TransferStatus::Running) {
            return Ok(false);
        }
        let now = current_timestamp_secs();
        self.db.update_transfer_status(
            task_id,
            TransferStatus::Queued,
            Some(task.transferred_bytes),
            Some(0),
            None,
            None,
            now,
        )?;
        let _ = self.events.send(TransferEvent::StatusChanged {
            task_id: task.id,
            direction: task.direction,
            status: TransferStatus::Queued,
            transferred_bytes: task.transferred_bytes,
            total_bytes: task.total_bytes,
            next_retry_at: None,
            error: None,
        });
        self.notify.notify_one();
        Ok(true)
    }

    /// Cancels a transfer task and requests cancellation of any active transport call.
    pub fn cancel_transfer(&self, task_id: &str) -> Result<bool, DriveError> {
        let Some(task) = self.db.get_transfer(task_id)? else {
            return Ok(false);
        };
        let now = current_timestamp_secs();
        self.db.update_transfer_status(
            task_id,
            TransferStatus::Cancelled,
            Some(task.transferred_bytes),
            Some(task.retry_count),
            None,
            None,
            now,
        )?;
        self.gateway.cancel_transfer(task_id);
        let _ = self.events.send(TransferEvent::StatusChanged {
            task_id: task.id,
            direction: task.direction,
            status: TransferStatus::Cancelled,
            transferred_bytes: task.transferred_bytes,
            total_bytes: task.total_bytes,
            next_retry_at: None,
            error: None,
        });
        Ok(true)
    }

    /// Removes completed entries from the persistent transfer queue.
    pub fn clear_completed(&self) -> Result<usize, DriveError> {
        self.db.clear_completed_transfers()
    }

    /// Recovers tasks left in `Running` after an abrupt process exit while keeping progress.
    pub fn recover_interrupted(&self) -> Result<usize, DriveError> {
        let recovered = self.db.recover_interrupted_transfers()?;
        if recovered > 0 {
            self.notify.notify_one();
        }
        Ok(recovered)
    }

    /// Dispatches as many eligible upload and download tasks as semaphore permits allow.
    pub fn dispatch_available(&self) -> Result<Vec<JoinHandle<()>>, DriveError> {
        let mut handles = self.dispatch_direction(
            TransferDirection::Upload,
            Arc::clone(&self.upload_semaphore),
        )?;
        let mut download_handles = self.dispatch_direction(
            TransferDirection::Download,
            Arc::clone(&self.download_semaphore),
        )?;
        handles.append(&mut download_handles);
        Ok(handles)
    }

    /// Runs the scheduler loop until `shutdown` transitions to `true` or the sender drops.
    pub async fn run_until_shutdown(self: Arc<Self>, mut shutdown: watch::Receiver<bool>) {
        loop {
            if *shutdown.borrow() {
                break;
            }

            if let Err(err) = self.dispatch_available() {
                warn!(error = %err, "scheduler dispatch cycle failed");
            }

            let sleep_duration = self.next_sleep_duration();
            tokio::select! {
                _ = self.notify.notified() => {}
                _ = tokio::time::sleep(sleep_duration) => {}
                changed = shutdown.changed() => {
                    if changed.is_err() || *shutdown.borrow() {
                        break;
                    }
                }
            }
        }
    }

    fn dispatch_direction(
        &self,
        direction: TransferDirection,
        semaphore: Arc<Semaphore>,
    ) -> Result<Vec<JoinHandle<()>>, DriveError> {
        let mut handles = Vec::new();

        loop {
            let Ok(permit) = semaphore.clone().try_acquire_owned() else {
                break;
            };

            let now = current_timestamp_secs();
            let eligible = self.db.fetch_next_eligible_transfers(direction, now, 1)?;
            let Some(task) = eligible.into_iter().next() else {
                drop(permit);
                break;
            };

            if !self.db.claim_transfer(&task.id, now)? {
                drop(permit);
                continue;
            }

            let _ = self.events.send(TransferEvent::StatusChanged {
                task_id: task.id.clone(),
                direction: task.direction,
                status: TransferStatus::Running,
                transferred_bytes: task.transferred_bytes,
                total_bytes: task.total_bytes,
                next_retry_at: None,
                error: None,
            });

            let db = self.db.clone();
            let gateway = Arc::clone(&self.gateway);
            let config = self.config;
            let max_part_bytes = self.max_part_bytes;
            let temp_dir = self.temp_dir.clone();
            let vault = self.vault.clone();
            let events = self.events.clone();
            let notify = Arc::clone(&self.notify);

            let handle = tokio::spawn(async move {
                execute_transfer(
                    db,
                    gateway,
                    config,
                    max_part_bytes,
                    temp_dir,
                    vault,
                    events,
                    task,
                )
                .await;
                drop(permit);
                notify.notify_one();
            });
            handles.push(handle);
        }

        Ok(handles)
    }

    fn next_sleep_duration(&self) -> Duration {
        let base = self.config.poll_interval.max(Duration::from_millis(50));
        match self.db.earliest_retry_at() {
            Ok(Some(retry_at)) => {
                let now = current_timestamp_secs();
                let remaining = retry_at.saturating_sub(now);
                if remaining <= 0 {
                    Duration::from_millis(50)
                } else {
                    Duration::from_secs(u64::try_from(remaining).unwrap_or(60)).min(base)
                }
            }
            _ => base,
        }
    }
}

#[allow(clippy::too_many_arguments)]
async fn execute_transfer(
    db: Database,
    gateway: Arc<dyn TelegramGateway>,
    config: SchedulerConfig,
    max_part_bytes: u64,
    temp_dir: PathBuf,
    vault: Option<Arc<VaultSession>>,
    events: broadcast::Sender<TransferEvent>,
    task: TransferTask,
) {
    match task.direction {
        TransferDirection::Upload => {
            execute_upload(db, gateway, config, max_part_bytes, temp_dir, vault, events, task).await
        }
        TransferDirection::Download => {
            execute_download(db, gateway, config, temp_dir, vault, events, task).await
        }
    }
}

#[allow(clippy::too_many_arguments)]
async fn execute_upload(
    db: Database,
    gateway: Arc<dyn TelegramGateway>,
    config: SchedulerConfig,
    max_part_bytes: u64,
    temp_dir: PathBuf,
    vault: Option<Arc<VaultSession>>,
    events: broadcast::Sender<TransferEvent>,
    task: TransferTask,
) {
    let (source, virtual_path_opt) = match task.target_folder_id.as_deref() {
        None => (StorageSource::SavedMessages, None),
        Some(folder_id) => match db.get_folder(folder_id) {
            Ok(Some(folder)) => {
                let vpath = db.resolve_folder_path(folder_id).ok().map(|crumbs| {
                    let path = crumbs
                        .iter()
                        .map(|f| f.name.as_str())
                        .collect::<Vec<_>>()
                        .join("/");
                    format!("/{path}")
                });
                (folder.source, vpath)
            }
            Ok(None) => {
                handle_task_error(
                    &db,
                    &events,
                    &task,
                    task.transferred_bytes,
                    DriveError::NotFound(format!("target folder not found: {folder_id}")),
                    config.max_flood_wait_retries,
                );
                return;
            }
            Err(err) => {
                handle_task_error(
                    &db,
                    &events,
                    &task,
                    task.transferred_bytes,
                    err,
                    config.max_flood_wait_retries,
                );
                return;
            }
        },
    };
    let virtual_caption = virtual_path_opt
        .as_deref()
        .map(|p| encode_virtual_path_caption(None, p))
        .filter(|c| !c.is_empty());
    let detected_mime = detect_mime_type(&task.file_name, Path::new(&task.local_path));

    // If uploading to the encrypted Vault, stream-encrypt in 1 MiB TDV1 blocks into a temp file.
    let mut temp_encrypted_path: Option<PathBuf> = None;
    let plaintext_size = std::fs::metadata(&task.local_path)
        .ok()
        .map(|m| m.len())
        .unwrap_or(task.total_bytes);

    let (upload_path, upload_name, encrypted_size_bytes) = if task.encrypt_vault {
        let Some(ref vault_session) = vault else {
            handle_task_error(
                &db,
                &events,
                &task,
                0,
                DriveError::Crypto("vault session is not configured".into()),
                config.max_flood_wait_retries,
            );
            return;
        };
        let key = match vault_session.key_copy() {
            Ok(k) => k,
            Err(err) => {
                handle_task_error(&db, &events, &task, 0, err, config.max_flood_wait_retries);
                return;
            }
        };
        if let Err(err) = tokio::fs::create_dir_all(&temp_dir).await {
            handle_task_error(
                &db,
                &events,
                &task,
                0,
                DriveError::from(err),
                config.max_flood_wait_retries,
            );
            return;
        }
        let enc_path = temp_dir.join(format!("td-vault-enc-{}.tmp", Uuid::new_v4()));
        let src_path = PathBuf::from(&task.local_path);
        let enc_path_clone = enc_path.clone();

        let enc_result = tokio::task::spawn_blocking(move || -> Result<u64, DriveError> {
            let mut reader = std::fs::File::open(&src_path)?;
            let mut writer = std::fs::File::create(&enc_path_clone)?;
            let salt = generate_salt();
            encrypt_stream(&mut reader, &mut writer, key.as_bytes(), salt, DEFAULT_CHUNK_SIZE)?;
            let len = std::fs::metadata(&enc_path_clone)?.len();
            Ok(len)
        })
        .await;

        match enc_result {
            Ok(Ok(enc_len)) => {
                temp_encrypted_path = Some(enc_path.clone());
                let safe_remote_name = format!("{}.tdv1", task.file_name);
                (enc_path.to_string_lossy().to_string(), safe_remote_name, Some(enc_len))
            }
            Ok(Err(err)) => {
                let _ = tokio::fs::remove_file(&enc_path).await;
                handle_task_error(&db, &events, &task, 0, err, config.max_flood_wait_retries);
                return;
            }
            Err(join_err) => {
                let _ = tokio::fs::remove_file(&enc_path).await;
                handle_task_error(
                    &db,
                    &events,
                    &task,
                    0,
                    DriveError::Internal(format!("vault encryption task failed: {join_err}")),
                    config.max_flood_wait_retries,
                );
                return;
            }
        }
    } else {
        (task.local_path.clone(), task.file_name.clone(), None)
    };

    let db_cb = db.clone();
    let events_cb = events.clone();
    let task_id_cb = task.id.clone();
    let total_bytes = task.total_bytes;

    let on_progress: ProgressCallback = Arc::new(move |bytes| {
        let clamped = if total_bytes > 0 { bytes.min(total_bytes) } else { bytes };
        let now = current_timestamp_secs();
        let _ = db_cb.update_transfer_progress(&task_id_cb, clamped, now);
        let _ = events_cb.send(TransferEvent::Progress {
            task_id: task_id_cb.clone(),
            direction: TransferDirection::Upload,
            transferred_bytes: clamped,
            total_bytes,
        });
    });

    // Transparently switch to ChunkSplitter when the uploaded payload exceeds max_part_bytes.
    let payload_size = if !upload_path.trim().is_empty() {
        std::fs::metadata(&upload_path).ok().map(|m| m.len())
    } else {
        None
    };

    let result: Result<(), DriveError> = if payload_size.is_some_and(|s| s > max_part_bytes) {
        let chat_id = match source {
            StorageSource::SavedMessages => 0,
            StorageSource::PrivateChannel { chat_id }
            | StorageSource::SupergroupTopic { chat_id, .. } => chat_id,
        };
        match ChunkSplitter::split_and_upload(
            Path::new(&upload_path),
            &upload_name,
            max_part_bytes,
            gateway.as_ref(),
            &source,
            &temp_dir,
            Some(on_progress),
        )
        .await
        {
            Ok(manifest) => {
                let first_msg_id = manifest.parts.first().map(|p| p.message_id).unwrap_or(0);
                let manifest_json = serde_json::to_string(&manifest).ok();
                let now = current_timestamp_secs();
                let stored_plain_size = if task.encrypt_vault {
                    plaintext_size
                } else {
                    manifest.original_size
                };
                let _ = db.upsert_file(&FileNode {
                    id: task.file_id.clone().unwrap_or_else(|| Uuid::new_v4().to_string()),
                    folder_id: task.target_folder_id.clone(),
                    name: task.file_name.clone(),
                    mime_type: detected_mime.clone(),
                    size_bytes: stored_plain_size,
                    telegram_chat_id: chat_id,
                    telegram_message_id: first_msg_id,
                    telegram_file_unique_id: None,
                    sha256: if task.encrypt_vault {
                        None
                    } else {
                        Some(manifest.original_sha256)
                    },
                    is_encrypted: task.encrypt_vault,
                    encrypted_size_bytes: encrypted_size_bytes.or_else(|| {
                        if task.encrypt_vault {
                            Some(manifest.original_size)
                        } else {
                            None
                        }
                    }),
                    manifest_json,
                    created_at: now,
                    updated_at: now,
                });
                mark_completed(&db, &events, &task, stored_plain_size);
                Ok(())
            }
            Err(err) => Err(err),
        }
    } else {
        let upload_task = if task.encrypt_vault {
            TransferTask {
                local_path: upload_path.clone(),
                file_name: upload_name.clone(),
                total_bytes: payload_size.unwrap_or(task.total_bytes),
                ..task.clone()
            }
        } else {
            task.clone()
        };
        let vault_caption = if task.encrypt_vault {
            Some(encode_vault_caption(
                None,
                virtual_path_opt.as_deref(),
                &VaultCaptionMeta {
                    original_size: plaintext_size,
                    mime_type: detected_mime.clone(),
                    original_name: task.file_name.clone(),
                },
            ))
        } else {
            None
        };
        let caption_opt = if task.encrypt_vault {
            vault_caption.as_deref()
        } else {
            virtual_caption.as_deref()
        };

        let resume_state = if !task.encrypt_vault {
            db.get_upload_resume_state(&task.id).ok().flatten()
        } else {
            None
        };
        let (initial_file_id, completed_parts) = match resume_state {
            Some((fid, parts, _)) => (Some(fid), parts),
            None => (None, Vec::new()),
        };
        let db_ckpt = db.clone();
        let tid_ckpt = task.id.clone();
        let db_reset = db.clone();
        let tid_reset = task.id.clone();
        let db_pause = db.clone();
        let tid_pause = task.id.clone();
        let checkpoint = UploadCheckpoint {
            initial_file_id,
            completed_parts,
            on_part_saved: Arc::new(move |fid, parts, next_idx, bytes| {
                let _ = db_ckpt.save_upload_resume_state(&tid_ckpt, fid, parts, next_idx, bytes);
            }),
            on_reset: Arc::new(move || {
                let _ = db_reset.clear_upload_resume_state(&tid_reset);
            }),
            should_pause: Arc::new(move || {
                db_pause
                    .get_transfer(&tid_pause)
                    .ok()
                    .flatten()
                    .is_some_and(|t| matches!(t.status, TransferStatus::Paused))
            }),
        };

        match gateway
            .upload_file_resumable(&upload_task, &source, caption_opt, Some(checkpoint), on_progress)
            .await
        {
            Ok(uploaded) => {
                let _ = db.clear_upload_resume_state(&task.id);
                let final_bytes = if task.encrypt_vault {
                    plaintext_size
                } else {
                    uploaded.size_bytes.max(task.total_bytes)
                };
                if !task.local_path.trim().is_empty() {
                    let now = current_timestamp_secs();
                    let _ = db.upsert_file(&FileNode {
                        id: task.file_id.clone().unwrap_or_else(|| Uuid::new_v4().to_string()),
                        folder_id: task.target_folder_id.clone(),
                        name: task.file_name.clone(),
                        mime_type: detected_mime.clone(),
                        size_bytes: if task.encrypt_vault {
                            plaintext_size
                        } else {
                            uploaded.size_bytes
                        },
                        telegram_chat_id: uploaded.telegram_chat_id,
                        telegram_message_id: uploaded.telegram_message_id,
                        telegram_file_unique_id: uploaded.telegram_file_unique_id,
                        sha256: None,
                        is_encrypted: task.encrypt_vault,
                        encrypted_size_bytes: encrypted_size_bytes.or_else(|| {
                            if task.encrypt_vault {
                                Some(uploaded.size_bytes)
                            } else {
                                None
                            }
                        }),
                        manifest_json: None,
                        created_at: now,
                        updated_at: now,
                    });
                }
                mark_completed(&db, &events, &task, final_bytes);
                Ok(())
            }
            Err(err) => Err(err),
        }
    };

    if let Some(tmp_path) = temp_encrypted_path {
        let _ = tokio::fs::remove_file(&tmp_path).await;
    }

    if let Err(err) = result {
        let latest_bytes = db
            .get_transfer(&task.id)
            .ok()
            .flatten()
            .map(|t| t.transferred_bytes)
            .unwrap_or(task.transferred_bytes);
        handle_task_error(
            &db,
            &events,
            &task,
            latest_bytes,
            err,
            config.max_flood_wait_retries,
        );
    }
}

async fn execute_download(
    db: Database,
    gateway: Arc<dyn TelegramGateway>,
    config: SchedulerConfig,
    temp_dir: PathBuf,
    vault: Option<Arc<VaultSession>>,
    events: broadcast::Sender<TransferEvent>,
    task: TransferTask,
) {
    let Some(file_id) = task.file_id.as_deref() else {
        handle_task_error(
            &db,
            &events,
            &task,
            task.transferred_bytes,
            DriveError::InvalidInput("download task is missing file_id".into()),
            config.max_flood_wait_retries,
        );
        return;
    };

    let file = match db.get_file(file_id) {
        Ok(Some(f)) => f,
        Ok(None) => {
            handle_task_error(
                &db,
                &events,
                &task,
                task.transferred_bytes,
                DriveError::NotFound(format!("file not found: {file_id}")),
                config.max_flood_wait_retries,
            );
            return;
        }
        Err(err) => {
            handle_task_error(
                &db,
                &events,
                &task,
                task.transferred_bytes,
                err,
                config.max_flood_wait_retries,
            );
            return;
        }
    };

    if task.local_path.trim().is_empty() {
        handle_task_error(
            &db,
            &events,
            &task,
            task.transferred_bytes,
            DriveError::InvalidInput("download local_path must not be empty".into()),
            config.max_flood_wait_retries,
        );
        return;
    }

    // Encrypted Vault files require an unlocked in-memory key before downloading ciphertext.
    let decrypt_key = if file.is_encrypted {
        let Some(ref vault_session) = vault else {
            handle_task_error(
                &db,
                &events,
                &task,
                0,
                DriveError::Crypto("vault session is not configured".into()),
                config.max_flood_wait_retries,
            );
            return;
        };
        match vault_session.key_copy() {
            Ok(k) => Some(k),
            Err(err) => {
                handle_task_error(&db, &events, &task, 0, err, config.max_flood_wait_retries);
                return;
            }
        }
    } else {
        None
    };

    let mut temp_cipher_path: Option<PathBuf> = None;
    let download_target = if file.is_encrypted {
        if let Err(err) = tokio::fs::create_dir_all(&temp_dir).await {
            handle_task_error(
                &db,
                &events,
                &task,
                0,
                DriveError::from(err),
                config.max_flood_wait_retries,
            );
            return;
        }
        let enc_tmp = temp_dir.join(format!("td-vault-dec-{}.tmp", Uuid::new_v4()));
        temp_cipher_path = Some(enc_tmp.clone());
        enc_tmp
    } else {
        PathBuf::from(&task.local_path)
    };

    // Transparently reassemble multi-part (>2 GiB) files from ChunkManifest.
    if let Some(ref manifest_json) = file.manifest_json {
        let manifest: ChunkManifest = match serde_json::from_str(manifest_json) {
            Ok(m) => m,
            Err(err) => {
                finalize_download(
                    &db,
                    &events,
                    &task,
                    &file,
                    config.max_flood_wait_retries,
                    temp_cipher_path,
                    decrypt_key,
                    Err(DriveError::InvalidInput(format!(
                        "invalid chunk manifest: {err}"
                    ))),
                )
                .await;
                return;
            }
        };
        let db_cb = db.clone();
        let events_cb = events.clone();
        let task_id_cb = task.id.clone();
        let report_total = task.total_bytes.max(file.size_bytes);
        let on_progress: ProgressCallback = Arc::new(move |bytes| {
            let clamped = if report_total > 0 {
                bytes.min(report_total)
            } else {
                bytes
            };
            let now = current_timestamp_secs();
            let _ = db_cb.update_transfer_progress(&task_id_cb, clamped, now);
            let _ = events_cb.send(TransferEvent::Progress {
                task_id: task_id_cb.clone(),
                direction: TransferDirection::Download,
                transferred_bytes: clamped,
                total_bytes: report_total,
            });
        });

        let res = ChunkSplitter::download_and_reassemble(
            &manifest,
            file.telegram_chat_id,
            &download_target,
            config.download_chunk_size,
            gateway.as_ref(),
            Some(on_progress),
        )
        .await;
        finalize_download(
            &db,
            &events,
            &task,
            &file,
            config.max_flood_wait_retries,
            temp_cipher_path,
            decrypt_key,
            res,
        )
        .await;
        return;
    }

    let total_bytes = if file.is_encrypted {
        file.encrypted_size_bytes.unwrap_or_else(|| {
            encrypted_file_size(file.size_bytes, DEFAULT_CHUNK_SIZE).unwrap_or(file.size_bytes)
        })
    } else if task.total_bytes > 0 {
        task.total_bytes
    } else {
        file.size_bytes
    };
    let report_total = if file.is_encrypted {
        task.total_bytes.max(file.size_bytes)
    } else {
        total_bytes
    };
    let mut offset = if file.is_encrypted {
        0
    } else {
        task.transferred_bytes
    };

    if offset > total_bytes {
        finalize_download(
            &db,
            &events,
            &task,
            &file,
            config.max_flood_wait_retries,
            temp_cipher_path,
            decrypt_key,
            Err(DriveError::InvalidInput(
                "transferred_bytes exceeds total_bytes".into(),
            )),
        )
        .await;
        return;
    }

    let path = &download_target;
    if let Some(parent) = path.parent() {
        if !parent.as_os_str().is_empty() {
            if let Err(err) = tokio::fs::create_dir_all(parent).await {
                finalize_download(
                    &db,
                    &events,
                    &task,
                    &file,
                    config.max_flood_wait_retries,
                    temp_cipher_path,
                    decrypt_key,
                    Err(DriveError::from(err)),
                )
                .await;
                return;
            }
        }
    }

    let mut out = match OpenOptions::new()
        .create(true)
        .write(true)
        .truncate(offset == 0)
        .open(path)
        .await
    {
        Ok(f) => f,
        Err(err) => {
            finalize_download(
                &db,
                &events,
                &task,
                &file,
                config.max_flood_wait_retries,
                temp_cipher_path,
                decrypt_key,
                Err(DriveError::from(err)),
            )
            .await;
            return;
        }
    };

    if offset > 0 {
        if let Err(err) = out.seek(SeekFrom::Start(offset)).await {
            finalize_download(
                &db,
                &events,
                &task,
                &file,
                config.max_flood_wait_retries,
                temp_cipher_path,
                decrypt_key,
                Err(DriveError::from(err)),
            )
            .await;
            return;
        }
    }

    let chunk_size = config.download_chunk_size.max(1);
    while offset < total_bytes {
        // Respect pause/cancel requests cleanly between streamed chunks.
        if let Ok(Some(latest)) = db.get_transfer(&task.id) {
            if matches!(latest.status, TransferStatus::Paused | TransferStatus::Cancelled) {
                let _ = out.flush().await;
                if let Some(ref enc_tmp) = temp_cipher_path {
                    let _ = tokio::fs::remove_file(enc_tmp).await;
                }
                let _ = db.update_transfer_progress(
                    &task.id,
                    offset.min(report_total),
                    current_timestamp_secs(),
                );
                return;
            }
        }

        let remaining = total_bytes - offset;
        let limit = remaining.min(chunk_size);

        let chunk = match gateway
            .download_range(file.telegram_chat_id, file.telegram_message_id, offset, limit)
            .await
        {
            Ok(data) => data,
            Err(err) => {
                let _ = out.flush().await;
                finalize_download(
                    &db,
                    &events,
                    &task,
                    &file,
                    config.max_flood_wait_retries,
                    temp_cipher_path,
                    decrypt_key,
                    Err(err),
                )
                .await;
                return;
            }
        };

        if chunk.is_empty() {
            let _ = out.flush().await;
            finalize_download(
                &db,
                &events,
                &task,
                &file,
                config.max_flood_wait_retries,
                temp_cipher_path,
                decrypt_key,
                Err(DriveError::Network(
                    "unexpected EOF while downloading chunk".into(),
                )),
            )
            .await;
            return;
        }

        let chunk_len = chunk.len() as u64;
        if chunk_len > remaining {
            let _ = out.flush().await;
            finalize_download(
                &db,
                &events,
                &task,
                &file,
                config.max_flood_wait_retries,
                temp_cipher_path,
                decrypt_key,
                Err(DriveError::Network(
                    "gateway returned more bytes than requested".into(),
                )),
            )
            .await;
            return;
        }

        if let Err(err) = out.write_all(&chunk).await {
            finalize_download(
                &db,
                &events,
                &task,
                &file,
                config.max_flood_wait_retries,
                temp_cipher_path,
                decrypt_key,
                Err(DriveError::from(err)),
            )
            .await;
            return;
        }

        offset = offset.saturating_add(chunk_len);
        let reported = offset.min(report_total);
        let now = current_timestamp_secs();
        let _ = db.update_transfer_progress(&task.id, reported, now);
        let _ = events.send(TransferEvent::Progress {
            task_id: task.id.clone(),
            direction: TransferDirection::Download,
            transferred_bytes: reported,
            total_bytes: report_total,
        });
    }

    if let Err(err) = out.flush().await {
        finalize_download(
            &db,
            &events,
            &task,
            &file,
            config.max_flood_wait_retries,
            temp_cipher_path,
            decrypt_key,
            Err(DriveError::from(err)),
        )
        .await;
        return;
    }
    drop(out);

    finalize_download(
        &db,
        &events,
        &task,
        &file,
        config.max_flood_wait_retries,
        temp_cipher_path,
        decrypt_key,
        Ok(()),
    )
    .await;
}

#[allow(clippy::too_many_arguments)]
async fn finalize_download(
    db: &Database,
    events: &broadcast::Sender<TransferEvent>,
    task: &TransferTask,
    file: &FileNode,
    max_flood_wait_retries: u32,
    temp_cipher_path: Option<PathBuf>,
    decrypt_key: Option<crate::crypto::session::ZeroizingKey>,
    result: Result<(), DriveError>,
) {
    if let Err(err) = result {
        if let Some(ref enc_tmp) = temp_cipher_path {
            let _ = tokio::fs::remove_file(enc_tmp).await;
        }
        handle_task_error(
            db,
            events,
            task,
            task.transferred_bytes,
            err,
            max_flood_wait_retries,
        );
        return;
    }

    match (temp_cipher_path, decrypt_key) {
        (Some(enc_src), Some(key)) => {
            let final_dest = PathBuf::from(&task.local_path);
            if let Some(parent) = final_dest.parent() {
                if !parent.as_os_str().is_empty() {
                    if let Err(err) = tokio::fs::create_dir_all(parent).await {
                        let _ = tokio::fs::remove_file(&enc_src).await;
                        handle_task_error(db, events, task, 0, DriveError::from(err), max_flood_wait_retries);
                        return;
                    }
                }
            }
            let mut dec_part_os = final_dest.as_os_str().to_os_string();
            dec_part_os.push(".dec.part");
            let dec_part = PathBuf::from(dec_part_os);
            let dec_part_clone = dec_part.clone();
            let enc_src_clone = enc_src.clone();

            let dec_res = tokio::task::spawn_blocking(move || -> Result<(), DriveError> {
                let mut reader = std::fs::File::open(&enc_src_clone)?;
                let mut writer = std::fs::File::create(&dec_part_clone)?;
                decrypt_stream(&mut reader, &mut writer, key.as_bytes())?;
                Ok(())
            })
            .await;

            let _ = tokio::fs::remove_file(&enc_src).await;
            match dec_res {
                Ok(Ok(())) => {
                    if let Err(err) = tokio::fs::rename(&dec_part, &final_dest).await {
                        let _ = tokio::fs::remove_file(&dec_part).await;
                        handle_task_error(db, events, task, 0, DriveError::from(err), max_flood_wait_retries);
                        return;
                    }
                    mark_completed(db, events, task, file.size_bytes);
                }
                Ok(Err(err)) => {
                    let _ = tokio::fs::remove_file(&dec_part).await;
                    handle_task_error(db, events, task, 0, err, max_flood_wait_retries);
                }
                Err(join_err) => {
                    let _ = tokio::fs::remove_file(&dec_part).await;
                    handle_task_error(
                        db,
                        events,
                        task,
                        0,
                        DriveError::Internal(format!("vault decryption task failed: {join_err}")),
                        max_flood_wait_retries,
                    );
                }
            }
        }
        (leftover, _) => {
            if let Some(enc_tmp) = leftover {
                let _ = tokio::fs::remove_file(&enc_tmp).await;
            }
            mark_completed(db, events, task, file.size_bytes.max(task.total_bytes));
        }
    }
}

fn mark_completed(
    db: &Database,
    events: &broadcast::Sender<TransferEvent>,
    task: &TransferTask,
    transferred_bytes: u64,
) {
    let now = current_timestamp_secs();
    let _ = db.update_transfer_status(
        &task.id,
        TransferStatus::Completed,
        Some(transferred_bytes),
        Some(task.retry_count),
        None,
        None,
        now,
    );
    let _ = events.send(TransferEvent::StatusChanged {
        task_id: task.id.clone(),
        direction: task.direction,
        status: TransferStatus::Completed,
        transferred_bytes,
        total_bytes: task.total_bytes.max(transferred_bytes),
        next_retry_at: None,
        error: None,
    });
}

fn handle_task_error(
    db: &Database,
    events: &broadcast::Sender<TransferEvent>,
    task: &TransferTask,
    transferred_bytes: u64,
    err: DriveError,
    max_flood_wait_retries: u32,
) {
    // Preserve explicit Paused state if cancel_transfer or pause_transfer fired to halt a paused job.
    if matches!(err, DriveError::TransferCancelled | DriveError::TransferPaused) {
        if let Ok(Some(current)) = db.get_transfer(&task.id) {
            if matches!(current.status, TransferStatus::Paused | TransferStatus::Cancelled) {
                let _ = db.update_transfer_progress(&task.id, transferred_bytes, current_timestamp_secs());
                return;
            }
        }
    }

    let now = current_timestamp_secs();
    let (status, retry_count, next_retry_at, error_msg) = match &err {
        DriveError::FloodWait { seconds } => {
            let next_retry_count = task.retry_count.saturating_add(1);
            if next_retry_count > max_flood_wait_retries {
                warn!(task_id = %task.id, seconds, "flood wait retry budget exhausted");
                (
                    TransferStatus::Failed,
                    next_retry_count,
                    None,
                    Some(format!("exceeded max flood wait retries: {err}")),
                )
            } else {
                let wait_secs = i64::from((*seconds).max(1));
                let retry_at = now.saturating_add(wait_secs);
                warn!(
                    task_id = %task.id,
                    wait_secs,
                    retry_at,
                    "transfer rate limited by FLOOD_WAIT"
                );
                (
                    TransferStatus::RateLimited,
                    next_retry_count,
                    Some(retry_at),
                    Some(err.to_string()),
                )
            }
        }
        DriveError::TransferPaused => {
            debug!(task_id = %task.id, "transfer paused with checkpoint");
            (TransferStatus::Paused, task.retry_count, None, None)
        }
        DriveError::TransferCancelled => {
            debug!(task_id = %task.id, "transfer cancelled");
            (TransferStatus::Cancelled, task.retry_count, None, None)
        }
        _ => {
            warn!(task_id = %task.id, error = %err, "transfer failed");
            (
                TransferStatus::Failed,
                task.retry_count.saturating_add(1),
                None,
                Some(err.to_string()),
            )
        }
    };

    let _ = db.update_transfer_status(
        &task.id,
        status,
        Some(transferred_bytes),
        Some(retry_count),
        next_retry_at,
        error_msg.as_deref(),
        now,
    );
    let _ = events.send(TransferEvent::StatusChanged {
        task_id: task.id.clone(),
        direction: task.direction,
        status,
        transferred_bytes,
        total_bytes: task.total_bytes,
        next_retry_at,
        error: error_msg,
    });
}

fn detect_mime_type(file_name: &str, local_path: &Path) -> String {
    let by_ext = guess_mime_type(file_name);
    if by_ext != "application/octet-stream" {
        return by_ext;
    }
    if let Ok(mut f) = std::fs::File::open(local_path) {
        use std::io::Read;
        let mut head = [0u8; 16];
        if let Ok(n) = f.read(&mut head) {
            let slice = &head[..n];
            if slice.len() >= 3 && slice[0] == 0xFF && slice[1] == 0xD8 && slice[2] == 0xFF {
                return "image/jpeg".to_string();
            }
            if slice.len() >= 8 && slice[..8] == [0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A] {
                return "image/png".to_string();
            }
            if slice.len() >= 12 && &slice[0..4] == b"RIFF" && &slice[8..12] == b"WEBP" {
                return "image/webp".to_string();
            }
            if slice.len() >= 6 && (&slice[0..6] == b"GIF87a" || &slice[0..6] == b"GIF89a") {
                return "image/gif".to_string();
            }
            if slice.len() >= 4 && &slice[0..4] == b"%PDF" {
                return "application/pdf".to_string();
            }
            if slice.len() >= 12 && &slice[4..8] == b"ftyp" {
                let brand = &slice[8..12];
                if matches!(brand, b"heic" | b"heix" | b"mif1" | b"msf1" | b"hevc" | b"hevx") {
                    return "image/heic".to_string();
                }
                if matches!(brand, b"avif" | b"avis") {
                    return "image/avif".to_string();
                }
                return "video/mp4".to_string();
            }
            if slice.len() >= 2 && slice[0] == b'B' && slice[1] == b'M' {
                return "image/bmp".to_string();
            }
            if slice.len() >= 4 && slice[..4] == [0x00, 0x00, 0x01, 0x00] {
                return "image/x-icon".to_string();
            }
            if slice.len() >= 8 && &slice[4..8] == b"ftyp" {
                return "video/mp4".to_string();
            }
        }
    }
    by_ext
}

fn guess_mime_type(file_name: &str) -> String {
    let ext = Path::new(file_name)
        .extension()
        .and_then(|e| e.to_str())
        .map(|e| e.to_ascii_lowercase())
        .unwrap_or_default();
    match ext.as_str() {
        "mp4" | "m4v" => "video/mp4",
        "mkv" => "video/x-matroska",
        "mov" => "video/quicktime",
        "webm" => "video/webm",
        "mp3" => "audio/mpeg",
        "flac" => "audio/flac",
        "m4a" => "audio/mp4",
        "ogg" | "opus" => "audio/ogg",
        "wav" => "audio/wav",
        "jpg" | "jpeg" => "image/jpeg",
        "png" => "image/png",
        "webp" => "image/webp",
        "gif" => "image/gif",
        "heic" | "heif" => "image/heic",
        "avif" => "image/avif",
        "bmp" => "image/bmp",
        "ico" => "image/x-icon",
        "pdf" => "application/pdf",
        "zip" => "application/zip",
        "rar" => "application/vnd.rar",
        "7z" => "application/x-7z-compressed",
        "tar" => "application/x-tar",
        "gz" => "application/gzip",
        "txt" | "md" | "log" => "text/plain",
        "json" => "application/json",
        "csv" => "text/csv",
        "doc" | "docx" => "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
        "xls" | "xlsx" => "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
        "apk" => "application/vnd.android.package-archive",
        _ => "application/octet-stream",
    }
    .to_string()
}
