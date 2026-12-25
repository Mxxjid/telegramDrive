//! Real [`TelegramGateway`] implementation built on `grammers` 0.12.

use std::collections::{HashMap, HashSet};
use std::io::SeekFrom;
use std::path::Path;
use std::sync::atomic::{AtomicBool, AtomicUsize, Ordering};
use std::sync::{Arc, Mutex};

use async_trait::async_trait;
use grammers_client::media::{Media, Uploaded};
use grammers_client::message::InputMessage;
use grammers_client::peer::Peer;
use grammers_session::Session;
use grammers_session::types::{ChannelKind, PeerAuth, PeerId, PeerInfo, PeerRef};
use grammers_tl_types as tl;
use tokio::io::{AsyncReadExt, AsyncSeekExt};
use tokio::sync::Mutex as AsyncMutex;
use tokio::task::JoinSet;

use crate::error::DriveError;
use crate::gateway::{
    ProgressCallback, RemoteFileEntry, TelegramGateway, UploadCheckpoint, UploadedFile,
};
use crate::models::{StorageSource, TransferTask};
use crate::telegram::auth::TelegramClient;
use crate::telegram::range::MTPROTO_MAX_CHUNK_SIZE;
use crate::telegram::map_invocation_error;

/// Fixed streaming upload chunk size (512 KiB).
pub const UPLOAD_CHUNK_SIZE: usize = 512 * 1024;

/// Maximum concurrent in-flight 512 KiB MTProto part requests per upload or download.
pub const PARALLEL_TRANSFER_WORKERS: usize = 5;

/// Reduced concurrency when throttled by Telegram FLOOD_WAIT.
const THROTTLED_TRANSFER_WORKERS: usize = 2;

/// Maximum image document size fetched when Telegram has no pre-generated thumbnail (HEIC/AVIF/PNG/WebP).
const IMAGE_DOC_PREVIEW_CEILING: usize = 12 * 1024 * 1024;

/// Telegram switches from `SaveFilePart` (+ MD5) to `SaveBigFilePart` above 10 MiB.
const BIG_FILE_THRESHOLD: u64 = 10 * 1024 * 1024;

const FILE_MIGRATE_CODE: i32 = 303;

/// Summary of a Telegram channel usable as a top-level Drive storage root.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct DriveChannel {
    pub chat_id: i64,
    pub title: String,
    pub is_broadcast: bool,
}

/// Live MTProto gateway wrapping a [`TelegramClient`].
pub struct GrammersGateway {
    tg: Arc<TelegramClient>,
    peer_cache: AsyncMutex<HashMap<i64, PeerRef>>,
    channel_hashes: AsyncMutex<HashMap<i64, i64>>,
    auth_copied_dcs: AsyncMutex<Vec<i32>>,
    cancel_flags: Mutex<HashMap<String, Arc<AtomicBool>>>,
    pause_flags: Mutex<HashMap<String, Arc<AtomicBool>>>,
}

impl GrammersGateway {
    /// Wraps a connected [`TelegramClient`] as a [`TelegramGateway`].
    pub fn new(tg: Arc<TelegramClient>) -> Self {
        Self {
            tg,
            peer_cache: AsyncMutex::new(HashMap::new()),
            channel_hashes: AsyncMutex::new(HashMap::new()),
            auth_copied_dcs: AsyncMutex::new(Vec::new()),
            cancel_flags: Mutex::new(HashMap::new()),
            pause_flags: Mutex::new(HashMap::new()),
        }
    }

    /// Requests pause of an in-flight upload identified by `task_id`.
    pub fn pause_transfer(&self, task_id: &str) {
        if let Ok(flags) = self.pause_flags.lock() {
            if let Some(flag) = flags.get(task_id) {
                flag.store(true, Ordering::SeqCst);
            }
        }
    }

    /// Requests cancellation of an in-flight upload identified by `task_id`.
    pub fn cancel_transfer(&self, task_id: &str) {
        if let Ok(flags) = self.cancel_flags.lock() {
            if let Some(flag) = flags.get(task_id) {
                flag.store(true, Ordering::SeqCst);
            }
        }
    }

    /// Streams a file to Telegram in 512 KiB chunks with an optional message caption.
    pub async fn upload_file_with_caption(
        &self,
        task: &TransferTask,
        source: &StorageSource,
        caption: Option<&str>,
        on_progress: ProgressCallback,
    ) -> Result<UploadedFile, DriveError> {
        self.upload_file_resumable(task, source, caption, None, on_progress)
            .await
    }

    /// Streams a file with parallel pipelined 512 KiB parts and optional resumable checkpointing.
    pub async fn upload_file_resumable(
        &self,
        task: &TransferTask,
        source: &StorageSource,
        caption: Option<&str>,
        checkpoint: Option<UploadCheckpoint>,
        on_progress: ProgressCallback,
    ) -> Result<UploadedFile, DriveError> {
        let cancel_flag = self.register_flag(&self.cancel_flags, &task.id);
        let pause_flag = self.register_flag(&self.pause_flags, &task.id);
        let result = self
            .upload_file_inner(
                task,
                source,
                caption,
                checkpoint,
                on_progress,
                &cancel_flag,
                &pause_flag,
            )
            .await;
        self.clear_flag(&self.cancel_flags, &task.id);
        self.clear_flag(&self.pause_flags, &task.id);
        result
    }

    /// Lists channels owned or administrated by the current user that can host Drive files.
    pub async fn list_drive_channels(&self) -> Result<Vec<DriveChannel>, DriveError> {
        let mut dialogs = self.tg.client().iter_dialogs();
        let mut channels = Vec::new();
        let mut cache = self.peer_cache.lock().await;
        let mut hashes = self.channel_hashes.lock().await;

        while let Some(dialog) = dialogs
            .next()
            .await
            .map_err(|e| map_invocation_error(&e))?
        {
            match dialog.peer() {
                Peer::Channel(ch) => {
                    let chat_id = ch.id().bare_id_unchecked();
                    cache.insert(chat_id, dialog.peer_ref());
                    if let Some(h) = ch.raw.access_hash {
                        hashes.insert(chat_id, h);
                    }
                    if ch.raw.creator || ch.raw.admin_rights.is_some() {
                        channels.push(DriveChannel {
                            chat_id,
                            title: ch.title().to_string(),
                            is_broadcast: true,
                        });
                    }
                }
                Peer::Group(g) => {
                    if g.is_megagroup() {
                        let chat_id = g.id().bare_id_unchecked();
                        cache.insert(chat_id, dialog.peer_ref());
                        if let tl::enums::Chat::Channel(ref c) = g.raw {
                            if let Some(h) = c.access_hash {
                                hashes.insert(chat_id, h);
                            }
                        }
                    }
                }
                _ => {}
            }
        }

        Ok(channels)
    }

    /// Creates a new private broadcast channel to act as a Drive root/folder destination.
    pub async fn create_drive_folder_channel(
        &self,
        title: &str,
        about: &str,
    ) -> Result<DriveChannel, DriveError> {
        let trimmed = title.trim();
        if trimmed.is_empty() {
            return Err(DriveError::InvalidInput(
                "channel title must not be empty".into(),
            ));
        }

        let updates = self
            .tg
            .client()
            .invoke(&tl::functions::channels::CreateChannel {
                broadcast: true,
                megagroup: false,
                for_import: false,
                forum: false,
                title: trimmed.to_string(),
                about: about.trim().to_string(),
                geo_point: None,
                address: None,
                ttl_period: None,
            })
            .await
            .map_err(|e| map_invocation_error(&e))?;

        let chats = match updates {
            tl::enums::Updates::Updates(u) => u.chats,
            tl::enums::Updates::Combined(u) => u.chats,
            _ => Vec::new(),
        };
        let channel = chats
            .into_iter()
            .find_map(|chat| match chat {
                tl::enums::Chat::Channel(c) => Some(c),
                _ => None,
            })
            .ok_or_else(|| {
                DriveError::Internal("CreateChannel response did not include channel metadata".into())
            })?;

        let peer_id = PeerId::channel_unchecked(channel.id);
        let auth = channel.access_hash.map(PeerAuth::from_hash);
        if let Some(access_hash) = channel.access_hash {
            self.channel_hashes
                .lock()
                .await
                .insert(channel.id, access_hash);
        }
        if let Some(auth) = auth {
            let peer_ref = PeerRef { id: peer_id, auth };
            self.peer_cache.lock().await.insert(channel.id, peer_ref);
        }
        let _ = self
            .tg
            .session()
            .cache_peer(PeerInfo::Channel {
                id: channel.id,
                auth,
                kind: Some(ChannelKind::Broadcast),
            })
            .await;

        Ok(DriveChannel {
            chat_id: channel.id,
            title: channel.title,
            is_broadcast: channel.broadcast,
        })
    }

    async fn upload_file_inner(
        &self,
        task: &TransferTask,
        source: &StorageSource,
        caption: Option<&str>,
        checkpoint: Option<UploadCheckpoint>,
        on_progress: ProgressCallback,
        cancel_flag: &AtomicBool,
        pause_flag: &AtomicBool,
    ) -> Result<UploadedFile, DriveError> {
        let path = Path::new(&task.local_path);
        let metadata = tokio::fs::metadata(path).await?;
        let size_bytes = metadata.len();
        if size_bytes == 0 {
            return Err(DriveError::InvalidInput(
                "cannot upload empty file to Telegram".into(),
            ));
        }

        let peer = self.resolve_source_peer(source).await?;
        let total_parts_u64 = size_bytes.div_ceil(UPLOAD_CHUNK_SIZE as u64);
        let total_parts = i32::try_from(total_parts_u64)
            .map_err(|_| DriveError::InvalidInput("file exceeds maximum Telegram part count".into()))?;
        let is_big = size_bytes > BIG_FILE_THRESHOLD;
        let file_name = if task.file_name.trim().is_empty() {
            path.file_name()
                .map(|n| n.to_string_lossy().to_string())
                .filter(|n| !n.is_empty())
                .unwrap_or_else(|| "file.bin".to_string())
        } else {
            task.file_name.clone()
        };

        // Pre-compute MD5 for small files (<= 10 MiB) using a bounded 512 KiB streaming buffer
        // so parallel/resumed uploads always produce an exact MD5 checksum.
        let md5_checksum = if is_big {
            String::new()
        } else {
            let path_buf = path.to_path_buf();
            tokio::task::spawn_blocking(move || -> Result<String, DriveError> {
                use std::io::Read;
                let mut f = std::fs::File::open(&path_buf)?;
                let mut ctx = md5::Context::new();
                let mut buf = vec![0u8; UPLOAD_CHUNK_SIZE];
                loop {
                    let n = f.read(&mut buf)?;
                    if n == 0 {
                        break;
                    }
                    ctx.consume(&buf[..n]);
                }
                Ok(format!("{:x}", ctx.finalize()))
            })
            .await
            .map_err(|e| DriveError::Internal(format!("md5 task failed: {e}")))??
        };

        let mut use_checkpoint = true;
        for finalize_attempt in 0..2 {
            let (file_id, mut completed_set): (i64, HashSet<i32>) = if use_checkpoint {
                if let Some(ref ckpt) = checkpoint {
                    let fid = ckpt.initial_file_id.unwrap_or_else(rand::random);
                    let set = ckpt
                        .completed_parts
                        .iter()
                        .copied()
                        .filter(|p| *p >= 0 && *p < total_parts)
                        .collect();
                    (fid, set)
                } else {
                    (rand::random(), HashSet::new())
                }
            } else {
                (rand::random(), HashSet::new())
            };

            let mut uploaded_bytes: u64 = completed_set
                .iter()
                .map(|&p| part_byte_len(p, size_bytes))
                .sum();
            if uploaded_bytes > 0 {
                on_progress(uploaded_bytes);
            }

            let pending_parts: Vec<i32> = (0..total_parts)
                .filter(|p| !completed_set.contains(p))
                .collect();

            let mut file = tokio::fs::File::open(path).await?;
            let max_workers = Arc::new(AtomicUsize::new(PARALLEL_TRANSFER_WORKERS));
            let mut join_set: JoinSet<Result<(i32, u64), DriveError>> = JoinSet::new();
            let mut next_pending_idx: usize = 0;
            let mut pause_requested = false;
            let mut first_err: Option<DriveError> = None;

            loop {
                if cancel_flag.load(Ordering::SeqCst) {
                    join_set.abort_all();
                    return Err(DriveError::TransferCancelled);
                }
                if pause_flag.load(Ordering::SeqCst)
                    || checkpoint.as_ref().is_some_and(|c| (c.should_pause)())
                {
                    pause_requested = true;
                }

                let target_workers = max_workers.load(Ordering::SeqCst).max(1);
                while !pause_requested
                    && first_err.is_none()
                    && next_pending_idx < pending_parts.len()
                    && join_set.len() < target_workers
                {
                    let part_idx = pending_parts[next_pending_idx];
                    next_pending_idx += 1;
                    let byte_offset = (part_idx as u64) * (UPLOAD_CHUNK_SIZE as u64);
                    let want = part_byte_len(part_idx, size_bytes) as usize;
                    file.seek(SeekFrom::Start(byte_offset)).await?;
                    let mut buf = vec![0u8; want];
                    let read_len = read_chunk_exact_or_eof(&mut file, &mut buf).await?;
                    if read_len == 0 {
                        continue;
                    }
                    buf.truncate(read_len);

                    let tg_clone = Arc::clone(&self.tg);
                    let workers_clone = Arc::clone(&max_workers);
                    join_set.spawn(async move {
                        let stored = if is_big {
                            tg_clone
                                .client()
                                .invoke(&tl::functions::upload::SaveBigFilePart {
                                    file_id,
                                    file_part: part_idx,
                                    file_total_parts: total_parts,
                                    bytes: buf,
                                })
                                .await
                        } else {
                            tg_clone
                                .client()
                                .invoke(&tl::functions::upload::SaveFilePart {
                                    file_id,
                                    file_part: part_idx,
                                    bytes: buf,
                                })
                                .await
                        };
                        match stored {
                            Ok(true) => Ok((part_idx, read_len as u64)),
                            Ok(false) => Err(DriveError::Network(
                                "Telegram rejected uploaded file part".into(),
                            )),
                            Err(e) => {
                                let mapped = map_invocation_error(&e);
                                if matches!(mapped, DriveError::FloodWait { .. }) {
                                    workers_clone.store(THROTTLED_TRANSFER_WORKERS, Ordering::SeqCst);
                                }
                                Err(mapped)
                            }
                        }
                    });
                }

                if join_set.is_empty() {
                    break;
                }

                match join_set.join_next().await {
                    Some(Ok(Ok((done_part, done_len)))) => {
                        completed_set.insert(done_part);
                        uploaded_bytes = uploaded_bytes.saturating_add(done_len);
                        on_progress(uploaded_bytes.min(size_bytes));
                        if let Some(ref ckpt) = checkpoint {
                            let mut parts_vec: Vec<i32> = completed_set.iter().copied().collect();
                            parts_vec.sort_unstable();
                            let next_idx = (0..total_parts)
                                .find(|p| !completed_set.contains(p))
                                .unwrap_or(total_parts);
                            (ckpt.on_part_saved)(
                                file_id,
                                &parts_vec,
                                next_idx,
                                uploaded_bytes.min(size_bytes),
                            );
                        }
                    }
                    Some(Ok(Err(err))) => {
                        if first_err.is_none() {
                            first_err = Some(err);
                        }
                    }
                    Some(Err(join_err)) => {
                        if first_err.is_none() && !join_err.is_cancelled() {
                            first_err = Some(DriveError::Internal(format!(
                                "upload worker failed: {join_err}"
                            )));
                        }
                    }
                    None => break,
                }
            }

            if cancel_flag.load(Ordering::SeqCst) {
                return Err(DriveError::TransferCancelled);
            }
            if pause_requested {
                return Err(DriveError::TransferPaused);
            }
            if let Some(err) = first_err {
                return Err(err);
            }

            let raw_input_file: tl::enums::InputFile = if is_big {
                tl::types::InputFileBig {
                    id: file_id,
                    parts: total_parts,
                    name: file_name.clone(),
                }
                .into()
            } else {
                tl::types::InputFile {
                    id: file_id,
                    parts: total_parts,
                    name: file_name.clone(),
                    md5_checksum: md5_checksum.clone(),
                }
                .into()
            };

            let mut msg = InputMessage::new().file(Uploaded::from_raw(raw_input_file));
            if let Some(text) = caption.filter(|s| !s.is_empty()) {
                msg = msg.text(text);
            }
            if let StorageSource::SupergroupTopic { topic_id, .. } = source {
                msg = msg.reply_to(Some(*topic_id));
            }

            match self.tg.client().send_message(peer, msg).await {
                Ok(sent) => {
                    let unique_id = sent.media().and_then(media_unique_id);
                    return Ok(UploadedFile {
                        telegram_chat_id: source_chat_id(source),
                        telegram_message_id: i64::from(sent.id()),
                        telegram_file_unique_id: unique_id,
                        size_bytes,
                    });
                }
                Err(err) => {
                    let is_expired_parts = matches!(
                        &err,
                        grammers_mtsender::InvocationError::Rpc(rpc)
                            if rpc.name.contains("FILE_PART") || rpc.name.contains("MD5_CHECKSUM")
                    );
                    if is_expired_parts && finalize_attempt == 0 && use_checkpoint {
                        // Telegram temp file_id likely expired (~24h): reset checkpoint and upload fresh.
                        use_checkpoint = false;
                        if let Some(ref ckpt) = checkpoint {
                            (ckpt.on_reset)();
                        }
                        continue;
                    }
                    return Err(map_invocation_error(&err));
                }
            }
        }

        Err(DriveError::Network("upload failed after retrying expired parts".into()))
    }

    async fn resolve_source_peer(&self, source: &StorageSource) -> Result<PeerRef, DriveError> {
        match source {
            StorageSource::SavedMessages => Ok(PeerRef {
                id: PeerId::self_user(),
                auth: PeerAuth::default(),
            }),
            StorageSource::PrivateChannel { chat_id }
            | StorageSource::SupergroupTopic { chat_id, .. } => {
                self.resolve_channel_peer(*chat_id).await
            }
        }
    }

    async fn resolve_chat_peer(&self, chat_id: i64) -> Result<PeerRef, DriveError> {
        if chat_id == 0 {
            Ok(PeerRef {
                id: PeerId::self_user(),
                auth: PeerAuth::default(),
            })
        } else {
            self.resolve_channel_peer(chat_id).await
        }
    }

    async fn resolve_channel_peer(&self, chat_id: i64) -> Result<PeerRef, DriveError> {
        let lookup_id = if chat_id > 0 {
            chat_id
        } else {
            PeerId::from_bot_api_dialog_id(chat_id)
                .and_then(PeerId::bare_id)
                .unwrap_or(chat_id)
        };

        if let Some(peer_ref) = self.peer_cache.lock().await.get(&lookup_id).copied() {
            return Ok(peer_ref);
        }

        let peer_id = if chat_id < 0 {
            PeerId::from_bot_api_dialog_id(chat_id)
        } else {
            PeerId::channel(chat_id)
        };

        if let Some(pid) = peer_id {
            if let Ok(Some(peer_ref)) = self.tg.session().peer_ref(pid).await {
                self.peer_cache.lock().await.insert(lookup_id, peer_ref);
                return Ok(peer_ref);
            }
        }

        // Populate peer cache from dialogs once and retry lookup.
        let _ = self.list_drive_channels().await?;
        self.peer_cache
            .lock()
            .await
            .get(&lookup_id)
            .copied()
            .ok_or_else(|| {
                DriveError::NotFound(format!("peer not resolved for Telegram channel {chat_id}"))
            })
    }

    async fn resolve_channel_input(&self, chat_id: i64) -> Result<tl::enums::InputChannel, DriveError> {
        let lookup_id = if chat_id > 0 {
            chat_id
        } else {
            PeerId::from_bot_api_dialog_id(chat_id)
                .and_then(PeerId::bare_id)
                .unwrap_or(chat_id)
        };

        if let Some(access_hash) = self.channel_hashes.lock().await.get(&lookup_id).copied() {
            return Ok(tl::types::InputChannel {
                channel_id: lookup_id,
                access_hash,
            }
            .into());
        }

        // Refresh dialog cache once to recover channel access_hash after reconnect.
        let _ = self.list_drive_channels().await?;
        let access_hash = self
            .channel_hashes
            .lock()
            .await
            .get(&lookup_id)
            .copied()
            .ok_or_else(|| {
                DriveError::NotFound(format!(
                    "peer not resolved: channel {chat_id} access_hash missing from dialogs"
                ))
            })?;

        Ok(tl::types::InputChannel {
            channel_id: lookup_id,
            access_hash,
        }
        .into())
    }

    async fn copy_auth_to_dc(&self, target_dc_id: i32) -> Result<(), DriveError> {
        let home_dc_id = self
            .tg
            .session()
            .home_dc_id()
            .map_err(|e| DriveError::Storage(format!("session error: {e}")))?;
        if target_dc_id == home_dc_id {
            return Ok(());
        }

        let mut copied = self.auth_copied_dcs.lock().await;
        if copied.contains(&target_dc_id) {
            return Ok(());
        }

        let tl::enums::auth::ExportedAuthorization::Authorization(exported) = self
            .tg
            .client()
            .invoke(&tl::functions::auth::ExportAuthorization {
                dc_id: target_dc_id,
            })
            .await
            .map_err(|e| map_invocation_error(&e))?;

        self.tg
            .client()
            .invoke_in_dc(
                target_dc_id,
                &tl::functions::auth::ImportAuthorization {
                    id: exported.id,
                    bytes: exported.bytes,
                },
            )
            .await
            .map_err(|e| map_invocation_error(&e))?;

        copied.push(target_dc_id);
        Ok(())
    }

    fn register_flag(
        &self,
        map: &Mutex<HashMap<String, Arc<AtomicBool>>>,
        task_id: &str,
    ) -> Arc<AtomicBool> {
        let flag = Arc::new(AtomicBool::new(false));
        if let Ok(mut flags) = map.lock() {
            flags.insert(task_id.to_string(), Arc::clone(&flag));
        }
        flag
    }

    fn clear_flag(&self, map: &Mutex<HashMap<String, Arc<AtomicBool>>>, task_id: &str) {
        if let Ok(mut flags) = map.lock() {
            flags.remove(task_id);
        }
    }

    async fn fetch_location_range(
        &self,
        location: tl::enums::InputFileLocation,
        initial_dc: i32,
        offset: u64,
        limit: u64,
    ) -> Result<Vec<u8>, FetchError> {
        let requests = match crate::telegram::range::plan_aligned_requests(
            offset,
            limit,
            MTPROTO_MAX_CHUNK_SIZE,
        ) {
            Ok(r) => r,
            Err(e) => return Err(FetchError::Drive(e)),
        };
        if requests.is_empty() {
            return Ok(Vec::new());
        }

        // Fast-path single request without spawning JoinSet overhead.
        if requests.len() == 1 {
            let req = &requests[0];
            let chunk = self
                .fetch_single_get_file(location, initial_dc, req.offset, req.limit)
                .await?;
            if chunk.len() <= req.trim_start {
                return Ok(Vec::new());
            }
            let slice_end = chunk.len().min(req.trim_start.saturating_add(req.take_len));
            return Ok(chunk[req.trim_start..slice_end].to_vec());
        }

        // Ensure auth is imported once before fanning out concurrent DC requests.
        let mut results: Vec<Option<Vec<u8>>> = vec![None; requests.len()];
        let mut join_set: JoinSet<(usize, Result<Vec<u8>, FetchError>)> = JoinSet::new();
        let mut next_idx: usize = 0;
        let max_workers = PARALLEL_TRANSFER_WORKERS.min(requests.len());

        loop {
            while next_idx < requests.len() && join_set.len() < max_workers {
                let idx = next_idx;
                next_idx += 1;
                let req = requests[idx];
                let tg = Arc::clone(&self.tg);
                let loc = location.clone();
                let mut dc = initial_dc;
                join_set.spawn(async move {
                    let res = fetch_single_get_file_static(&tg, loc, &mut dc, req.offset, req.limit).await;
                    (idx, res)
                });
            }

            if join_set.is_empty() {
                break;
            }

            match join_set.join_next().await {
                Some(Ok((idx, Ok(chunk)))) => {
                    results[idx] = Some(chunk);
                }
                Some(Ok((_, Err(err)))) => {
                    join_set.abort_all();
                    // Handle cross-DC auth export once if needed.
                    if matches!(&err, FetchError::Drive(DriveError::AuthRequired)) {
                        if let Err(e) = self.copy_auth_to_dc(initial_dc).await {
                            return Err(FetchError::Drive(e));
                        }
                    }
                    return Err(err);
                }
                Some(Err(join_err)) => {
                    join_set.abort_all();
                    return Err(FetchError::Drive(DriveError::Internal(format!(
                        "download worker failed: {join_err}"
                    ))));
                }
                None => break,
            }
        }

        let capacity = usize::try_from(limit).unwrap_or(0);
        let mut out = Vec::with_capacity(capacity);
        for (idx, req) in requests.iter().enumerate() {
            let Some(chunk) = results[idx].take() else {
                break;
            };
            if chunk.len() <= req.trim_start {
                break;
            }
            let max_end = req.trim_start.saturating_add(req.take_len);
            let slice_end = chunk.len().min(max_end);
            let copied = slice_end - req.trim_start;
            out.extend_from_slice(&chunk[req.trim_start..slice_end]);
            if copied < req.take_len || (chunk.len() as u64) < req.limit {
                break;
            }
        }

        Ok(out)
    }

    async fn fetch_single_get_file(
        &self,
        location: tl::enums::InputFileLocation,
        initial_dc: i32,
        req_offset: u64,
        req_limit: u64,
    ) -> Result<Vec<u8>, FetchError> {
        let mut dc = initial_dc;
        let mut authed_once = false;
        loop {
            match fetch_single_get_file_static(&self.tg, location.clone(), &mut dc, req_offset, req_limit).await {
                Ok(bytes) => return Ok(bytes),
                Err(FetchError::AuthMissingInDc(target_dc)) if !authed_once => {
                    authed_once = true;
                    if let Err(e) = self.copy_auth_to_dc(target_dc).await {
                        return Err(FetchError::Drive(e));
                    }
                    dc = target_dc;
                    continue;
                }
                Err(err) => return Err(err),
            }
        }
    }

    async fn fetch_message_media_raw(
        &self,
        chat_id: i64,
        message_id: i64,
    ) -> Result<(tl::enums::MessageMedia, i32), DriveError> {
        let msg_id = i32::try_from(message_id)
            .map_err(|_| DriveError::InvalidInput("message_id out of i32 range".into()))?;
        let input_ids = vec![tl::enums::InputMessage::Id(tl::types::InputMessageId {
            id: msg_id,
        })];

        let response = if chat_id == 0 {
            self.tg
                .client()
                .invoke(&tl::functions::messages::GetMessages { id: input_ids })
                .await
                .map_err(|e| map_invocation_error(&e))?
        } else {
            let channel = self.resolve_channel_input(chat_id).await?;
            self.tg
                .client()
                .invoke(&tl::functions::channels::GetMessages {
                    channel,
                    id: input_ids,
                })
                .await
                .map_err(|e| map_invocation_error(&e))?
        };

        let home_dc = self
            .tg
            .session()
            .home_dc_id()
            .map_err(|e| DriveError::Storage(format!("session error: {e}")))?;

        find_message_media(response, msg_id, chat_id, home_dc)
    }
}

enum FetchError {
    FileReferenceExpired(DriveError),
    AuthMissingInDc(i32),
    Drive(DriveError),
}

async fn fetch_single_get_file_static(
    tg: &TelegramClient,
    location: tl::enums::InputFileLocation,
    dc: &mut i32,
    req_offset: u64,
    req_limit: u64,
) -> Result<Vec<u8>, FetchError> {
    let request = tl::functions::upload::GetFile {
        precise: true,
        cdn_supported: false,
        location,
        offset: i64::try_from(req_offset).map_err(|_| {
            FetchError::Drive(DriveError::InvalidInput("offset exceeds i64::MAX".into()))
        })?,
        limit: i32::try_from(req_limit).map_err(|_| {
            FetchError::Drive(DriveError::InvalidInput("limit exceeds i32::MAX".into()))
        })?,
    };

    let mut migrated_once = false;
    loop {
        match tg.client().invoke_in_dc(*dc, &request).await {
            Ok(tl::enums::upload::File::File(f)) => return Ok(f.bytes),
            Ok(tl::enums::upload::File::CdnRedirect(_)) => {
                return Err(FetchError::Drive(DriveError::Network(
                    "unexpected CDN redirect while downloading file".into(),
                )));
            }
            Err(grammers_mtsender::InvocationError::Rpc(ref err))
                if err.code == FILE_MIGRATE_CODE && !migrated_once =>
            {
                if let Some(new_dc) = err.value {
                    *dc = new_dc as i32;
                    migrated_once = true;
                    continue;
                }
                return Err(FetchError::Drive(map_invocation_error(
                    &grammers_mtsender::InvocationError::Rpc(err.clone()),
                )));
            }
            Err(grammers_mtsender::InvocationError::Rpc(ref err))
                if err.name == "AUTH_KEY_UNREGISTERED" =>
            {
                return Err(FetchError::AuthMissingInDc(*dc));
            }
            Err(grammers_mtsender::InvocationError::Rpc(ref err))
                if err.name.starts_with("FILE_REFERENCE_") =>
            {
                return Err(FetchError::FileReferenceExpired(map_invocation_error(
                    &grammers_mtsender::InvocationError::Rpc(err.clone()),
                )));
            }
            Err(err) => return Err(FetchError::Drive(map_invocation_error(&err))),
        }
    }
}

fn part_byte_len(part_idx: i32, total_size: u64) -> u64 {
    let start = (part_idx as u64).saturating_mul(UPLOAD_CHUNK_SIZE as u64);
    if start >= total_size {
        0
    } else {
        (total_size - start).min(UPLOAD_CHUNK_SIZE as u64)
    }
}

#[async_trait]
impl TelegramGateway for GrammersGateway {
    async fn upload_file(
        &self,
        task: &TransferTask,
        source: &StorageSource,
        on_progress: ProgressCallback,
    ) -> Result<UploadedFile, DriveError> {
        self.upload_file_with_caption(task, source, None, on_progress)
            .await
    }

    async fn upload_file_with_caption(
        &self,
        task: &TransferTask,
        source: &StorageSource,
        caption: Option<&str>,
        on_progress: ProgressCallback,
    ) -> Result<UploadedFile, DriveError> {
        GrammersGateway::upload_file_with_caption(self, task, source, caption, on_progress).await
    }

    async fn upload_file_resumable(
        &self,
        task: &TransferTask,
        source: &StorageSource,
        caption: Option<&str>,
        checkpoint: Option<UploadCheckpoint>,
        on_progress: ProgressCallback,
    ) -> Result<UploadedFile, DriveError> {
        GrammersGateway::upload_file_resumable(
            self,
            task,
            source,
            caption,
            checkpoint,
            on_progress,
        )
        .await
    }

    fn pause_transfer(&self, task_id: &str) {
        GrammersGateway::pause_transfer(self, task_id);
    }

    fn cancel_transfer(&self, task_id: &str) {
        GrammersGateway::cancel_transfer(self, task_id);
    }

    async fn download_range(
        &self,
        chat_id: i64,
        message_id: i64,
        offset: u64,
        limit: u64,
    ) -> Result<Vec<u8>, DriveError> {
        if limit == 0 {
            return Ok(Vec::new());
        }

        for attempt in 0..2 {
            let (media, home_dc) = self.fetch_message_media_raw(chat_id, message_id).await?;
            let (location, initial_dc) = resolve_download_location(&media, message_id, home_dc)?;

            match self
                .fetch_location_range(location, initial_dc, offset, limit)
                .await
            {
                Ok(bytes) => return Ok(bytes),
                Err(FetchError::FileReferenceExpired(_)) if attempt == 0 => continue,
                Err(FetchError::AuthMissingInDc(dc)) if attempt == 0 => {
                    self.copy_auth_to_dc(dc).await?;
                    continue;
                }
                Err(FetchError::FileReferenceExpired(e)) | Err(FetchError::Drive(e)) => return Err(e),
                Err(FetchError::AuthMissingInDc(dc)) => {
                    return Err(DriveError::Network(format!(
                        "AUTH_KEY_UNREGISTERED on DC {dc}"
                    )));
                }
            }
        }
        Err(DriveError::Network("file reference expired".into()))
    }

    async fn fetch_preview(
        &self,
        chat_id: i64,
        message_id: i64,
        max_bytes: usize,
    ) -> Result<Option<Vec<u8>>, DriveError> {
        if max_bytes == 0 {
            return Ok(None);
        }

        // Allow up to 512 KiB for a real downloadable thumbnail so JPEG/HEIC footers are never truncated.
        let thumb_budget = max_bytes.max(512 * 1024);

        for attempt in 0..2 {
            let (media, home_dc) = match self.fetch_message_media_raw(chat_id, message_id).await {
                Ok(pair) => pair,
                Err(DriveError::NotFound(_)) => return Ok(None),
                Err(e) => return Err(e),
            };

            let mut retry_outer = false;
            let candidates = select_preview_candidates(&media, max_bytes, thumb_budget, home_dc);
            for candidate in candidates {
                match candidate {
                    PreviewCandidate::Inline(bytes) => {
                        if is_valid_image_bytes(&bytes) {
                            return Ok(Some(bytes));
                        }
                    }
                    PreviewCandidate::Remote {
                        location,
                        dc_id,
                        target_size,
                    } => {
                        match self
                            .fetch_location_range(location, dc_id, 0, target_size)
                            .await
                        {
                            Ok(bytes) => {
                                if is_valid_image_bytes(&bytes) {
                                    return Ok(Some(bytes));
                                }
                            }
                            Err(FetchError::FileReferenceExpired(_)) if attempt == 0 => {
                                retry_outer = true;
                                break;
                            }
                            Err(FetchError::AuthMissingInDc(dc)) if attempt == 0 => {
                                self.copy_auth_to_dc(dc).await?;
                                retry_outer = true;
                                break;
                            }
                            Err(FetchError::FileReferenceExpired(e)) | Err(FetchError::Drive(e)) => {
                                return Err(e);
                            }
                            Err(FetchError::AuthMissingInDc(dc)) => {
                                return Err(DriveError::Network(format!(
                                    "AUTH_KEY_UNREGISTERED on DC {dc}"
                                )));
                            }
                        }
                    }
                }
            }

            if retry_outer {
                continue;
            }
            return Ok(None);
        }

        Ok(None)
    }

    async fn list_remote_files(
        &self,
        source: &StorageSource,
        limit: usize,
        offset_message_id: Option<i64>,
    ) -> Result<Vec<RemoteFileEntry>, DriveError> {
        if limit == 0 {
            return Ok(Vec::new());
        }
        let peer = self.resolve_source_peer(source).await?;
        let chat_id = source_chat_id(source);

        let mut iter = self.tg.client().iter_messages(peer).limit(limit);
        if let Some(offset_id) = offset_message_id {
            let oid = i32::try_from(offset_id)
                .map_err(|_| DriveError::InvalidInput("offset_message_id out of i32 range".into()))?;
            iter = iter.offset_id(oid);
        }

        let mut entries = Vec::new();
        while let Some(msg) = iter.next().await.map_err(|e| map_invocation_error(&e))? {
            let Some(media) = msg.media() else {
                continue;
            };
            let caption = Some(msg.text().to_string()).filter(|t| !t.is_empty());
            let created_at = msg.date().as_second();

            match media {
                Media::Document(doc) => {
                    let doc_id = doc.id();
                    let name = doc
                        .name()
                        .filter(|n| !n.is_empty())
                        .map(str::to_string)
                        .unwrap_or_else(|| format!("document_{doc_id}"));
                    let mime_type = doc
                        .mime_type()
                        .filter(|m| !m.is_empty())
                        .unwrap_or("application/octet-stream")
                        .to_string();
                    let size_bytes = doc.size().unwrap_or(0) as u64;
                    entries.push(RemoteFileEntry {
                        telegram_chat_id: chat_id,
                        telegram_message_id: i64::from(msg.id()),
                        telegram_file_unique_id: Some(doc_id.to_string()),
                        name,
                        mime_type,
                        size_bytes,
                        caption,
                        created_at,
                    });
                }
                Media::Photo(photo) => {
                    let photo_id = photo.id();
                    let size_bytes = photo.size().unwrap_or(0) as u64;
                    entries.push(RemoteFileEntry {
                        telegram_chat_id: chat_id,
                        telegram_message_id: i64::from(msg.id()),
                        telegram_file_unique_id: Some(photo_id.to_string()),
                        name: format!("photo_{photo_id}.jpg"),
                        mime_type: "image/jpeg".to_string(),
                        size_bytes,
                        caption,
                        created_at,
                    });
                }
                _ => {}
            }
        }

        Ok(entries)
    }

    async fn delete_message(&self, chat_id: i64, message_id: i64) -> Result<(), DriveError> {
        let peer = self.resolve_chat_peer(chat_id).await?;
        let msg_id = i32::try_from(message_id)
            .map_err(|_| DriveError::InvalidInput("message_id out of i32 range".into()))?;
        self.tg
            .client()
            .delete_messages(peer, &[msg_id])
            .await
            .map_err(|e| map_invocation_error(&e))?;
        Ok(())
    }

    async fn delete_messages(&self, chat_id: i64, message_ids: &[i64]) -> Result<(), DriveError> {
        if message_ids.is_empty() {
            return Ok(());
        }
        let peer = self.resolve_chat_peer(chat_id).await?;
        let ids: Vec<i32> = message_ids
            .iter()
            .filter_map(|&id| i32::try_from(id).ok())
            .collect();
        for chunk in ids.chunks(100) {
            self.tg
                .client()
                .delete_messages(peer, chunk)
                .await
                .map_err(|e| map_invocation_error(&e))?;
        }
        Ok(())
    }

    async fn update_message_caption(
        &self,
        chat_id: i64,
        message_id: i64,
        caption: Option<&str>,
    ) -> Result<(), DriveError> {
        let peer = self.resolve_chat_peer(chat_id).await?;
        let msg_id = i32::try_from(message_id)
            .map_err(|_| DriveError::InvalidInput("message_id out of i32 range".into()))?;
        let msg = InputMessage::new().text(caption.unwrap_or(""));
        self.tg
            .client()
            .edit_message(peer, msg_id, msg)
            .await
            .map_err(|e| map_invocation_error(&e))?;
        Ok(())
    }
}

fn source_chat_id(source: &StorageSource) -> i64 {
    match source {
        StorageSource::SavedMessages => 0,
        StorageSource::PrivateChannel { chat_id }
        | StorageSource::SupergroupTopic { chat_id, .. } => *chat_id,
    }
}

/// Checks that `bytes` begins with a complete supported image magic signature
/// (JPEG, PNG, WebP, GIF, HEIC/HEIF, AVIF, BMP, or ICO).
pub fn is_valid_image_bytes(bytes: &[u8]) -> bool {
    if bytes.len() >= 3 && bytes[0] == 0xFF && bytes[1] == 0xD8 && bytes[2] == 0xFF {
        return true;
    }
    if bytes.len() >= 8 && bytes[..8] == [0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A] {
        return true;
    }
    if bytes.len() >= 12 && &bytes[0..4] == b"RIFF" && &bytes[8..12] == b"WEBP" {
        return true;
    }
    if bytes.len() >= 6 && (&bytes[0..6] == b"GIF87a" || &bytes[0..6] == b"GIF89a") {
        return true;
    }
    if bytes.len() >= 12 && &bytes[4..8] == b"ftyp" {
        let brand = &bytes[8..12];
        if matches!(
            brand,
            b"heic" | b"heix" | b"mif1" | b"msf1" | b"hevc" | b"hevx" | b"avif" | b"avis"
        ) {
            return true;
        }
    }
    if bytes.len() >= 2 && bytes[0] == b'B' && bytes[1] == b'M' {
        return true;
    }
    if bytes.len() >= 4 && bytes[..4] == [0x00, 0x00, 0x01, 0x00] {
        return true;
    }
    false
}

/// Extracts the sent message ID from any `tl::enums::Updates` variant returned by `sendMedia`.
#[cfg_attr(not(test), allow(dead_code))]
pub(crate) fn extract_sent_message_id(updates: &tl::enums::Updates) -> Option<i32> {
    match updates {
        tl::enums::Updates::UpdateShortSentMessage(u) => Some(u.id),
        tl::enums::Updates::UpdateShort(u) => extract_message_id_from_update(&u.update),
        tl::enums::Updates::Updates(u) => u.updates.iter().find_map(extract_message_id_from_update),
        tl::enums::Updates::Combined(u) => u.updates.iter().find_map(extract_message_id_from_update),
        _ => None,
    }
}

fn extract_message_id_from_update(update: &tl::enums::Update) -> Option<i32> {
    match update {
        tl::enums::Update::MessageId(u) => Some(u.id),
        tl::enums::Update::NewMessage(u) => message_id_from_tl(&u.message),
        tl::enums::Update::NewChannelMessage(u) => message_id_from_tl(&u.message),
        _ => None,
    }
}

fn message_id_from_tl(message: &tl::enums::Message) -> Option<i32> {
    match message {
        tl::enums::Message::Message(m) => Some(m.id),
        _ => None,
    }
}

fn extract_messages_vec(response: tl::enums::messages::Messages) -> Vec<tl::enums::Message> {
    match response {
        tl::enums::messages::Messages::Messages(m) => m.messages,
        tl::enums::messages::Messages::Slice(m) => m.messages,
        tl::enums::messages::Messages::ChannelMessages(m) => m.messages,
        tl::enums::messages::Messages::NotModified(_) => Vec::new(),
    }
}

/// Finds a message by ID across all `tl::enums::messages::Messages` variants without filtering
/// Saved Messages by `peer_id == 0` (Telegram returns `Peer::User(self_user_id)`).
pub(crate) fn find_message_media(
    response: tl::enums::messages::Messages,
    msg_id: i32,
    chat_id: i64,
    home_dc: i32,
) -> Result<(tl::enums::MessageMedia, i32), DriveError> {
    let messages = extract_messages_vec(response);
    let found = messages.into_iter().find_map(|msg| match msg {
        tl::enums::Message::Message(m) if m.id == msg_id => Some(m),
        _ => None,
    });

    let message = found.ok_or_else(|| {
        DriveError::NotFound(format!(
            "message {msg_id} missing from Telegram response (chat {chat_id})"
        ))
    })?;

    let media = message.media.ok_or_else(|| {
        DriveError::NotFound(format!("message {msg_id} has empty media"))
    })?;

    if matches!(media, tl::enums::MessageMedia::Empty) {
        return Err(DriveError::NotFound(format!(
            "message {msg_id} has unsupported/empty media: Empty"
        )));
    }

    Ok((media, home_dc))
}

fn message_media_kind(media: &tl::enums::MessageMedia) -> &'static str {
    match media {
        tl::enums::MessageMedia::Empty => "Empty",
        tl::enums::MessageMedia::Photo(_) => "Photo",
        tl::enums::MessageMedia::Document(_) => "Document",
        tl::enums::MessageMedia::WebPage(_) => "WebPage",
        tl::enums::MessageMedia::Geo(_) => "Geo",
        tl::enums::MessageMedia::Contact(_) => "Contact",
        tl::enums::MessageMedia::Poll(_) => "Poll",
        tl::enums::MessageMedia::Dice(_) => "Dice",
        _ => "Other",
    }
}

/// Extracts the full downloadable `InputFileLocation` and target DC ID from `Document` or `Photo`.
pub(crate) fn resolve_download_location(
    media: &tl::enums::MessageMedia,
    msg_id: i64,
    home_dc: i32,
) -> Result<(tl::enums::InputFileLocation, i32), DriveError> {
    match media {
        tl::enums::MessageMedia::Document(d) => match &d.document {
            Some(tl::enums::Document::Document(doc)) => Ok((
                tl::types::InputDocumentFileLocation {
                    id: doc.id,
                    access_hash: doc.access_hash,
                    file_reference: doc.file_reference.clone(),
                    thumb_size: String::new(),
                }
                .into(),
                if doc.dc_id > 0 { doc.dc_id } else { home_dc },
            )),
            _ => Err(DriveError::NotFound(format!(
                "message {msg_id} has unsupported/empty media: Document(empty)"
            ))),
        },
        tl::enums::MessageMedia::Photo(p) => match &p.photo {
            Some(tl::enums::Photo::Photo(photo)) => {
                let best = select_largest_downloadable_photo_size(&photo.sizes).ok_or_else(|| {
                    DriveError::NotFound(format!(
                        "message {msg_id} has unsupported/empty media: Photo(no downloadable size)"
                    ))
                })?;
                Ok((
                    tl::types::InputPhotoFileLocation {
                        id: photo.id,
                        access_hash: photo.access_hash,
                        file_reference: photo.file_reference.clone(),
                        thumb_size: best.0,
                    }
                    .into(),
                    if photo.dc_id > 0 { photo.dc_id } else { home_dc },
                ))
            }
            _ => Err(DriveError::NotFound(format!(
                "message {msg_id} has unsupported/empty media: Photo(empty)"
            ))),
        },
        other => Err(DriveError::NotFound(format!(
            "message {msg_id} has unsupported/empty media: {}",
            message_media_kind(other)
        ))),
    }
}

pub(crate) enum PreviewCandidate {
    Remote {
        location: tl::enums::InputFileLocation,
        dc_id: i32,
        target_size: u64,
    },
    Inline(Vec<u8>),
}

/// Builds an ordered list of preview candidates (downloadable thumb -> inline cached -> small image doc).
pub(crate) fn select_preview_candidates(
    media: &tl::enums::MessageMedia,
    preferred_max_bytes: usize,
    hard_max_bytes: usize,
    home_dc: i32,
) -> Vec<PreviewCandidate> {
    let mut out = Vec::new();
    match media {
        tl::enums::MessageMedia::Photo(p) => {
            if let Some(tl::enums::Photo::Photo(photo)) = &p.photo {
                let dc_id = if photo.dc_id > 0 { photo.dc_id } else { home_dc };
                if let Some((thumb_size, size)) =
                    select_best_thumb_size(&photo.sizes, preferred_max_bytes, hard_max_bytes)
                {
                    out.push(PreviewCandidate::Remote {
                        location: tl::types::InputPhotoFileLocation {
                            id: photo.id,
                            access_hash: photo.access_hash,
                            file_reference: photo.file_reference.clone(),
                            thumb_size,
                        }
                        .into(),
                        dc_id,
                        target_size: (size as u64).max(hard_max_bytes as u64),
                    });
                }
                if let Some(inline) = select_inline_thumb_bytes(&photo.sizes, hard_max_bytes) {
                    out.push(PreviewCandidate::Inline(inline));
                }
            }
        }
        tl::enums::MessageMedia::Document(d) => {
            if let Some(tl::enums::Document::Document(doc)) = &d.document {
                let dc_id = if doc.dc_id > 0 { doc.dc_id } else { home_dc };
                if let Some(thumbs) = &doc.thumbs {
                    if let Some((thumb_size, size)) =
                        select_best_thumb_size(thumbs, preferred_max_bytes, hard_max_bytes)
                    {
                        out.push(PreviewCandidate::Remote {
                            location: tl::types::InputDocumentFileLocation {
                                id: doc.id,
                                access_hash: doc.access_hash,
                                file_reference: doc.file_reference.clone(),
                                thumb_size,
                            }
                            .into(),
                            dc_id,
                            target_size: (size as u64).max(hard_max_bytes as u64),
                        });
                    }
                    if let Some(inline) = select_inline_thumb_bytes(thumbs, hard_max_bytes) {
                        out.push(PreviewCandidate::Inline(inline));
                    }
                }
                let has_image_ext = doc.attributes.iter().any(|attr| {
                    if let tl::enums::DocumentAttribute::Filename(f) = attr {
                        let lower = f.file_name.to_ascii_lowercase();
                        [".jpg", ".jpeg", ".png", ".webp", ".gif", ".heic", ".heif", ".avif", ".bmp", ".ico"]
                            .iter()
                            .any(|ext| lower.ends_with(ext))
                    } else {
                        false
                    }
                });
                let is_image = doc.mime_type.starts_with("image/") || has_image_ext;
                let doc_size = usize::try_from(doc.size).unwrap_or(usize::MAX);
                let doc_ceiling = hard_max_bytes.max(IMAGE_DOC_PREVIEW_CEILING);
                if is_image && doc.size > 0 && doc_size <= doc_ceiling {
                    out.push(PreviewCandidate::Remote {
                        location: tl::types::InputDocumentFileLocation {
                            id: doc.id,
                            access_hash: doc.access_hash,
                            file_reference: doc.file_reference.clone(),
                            thumb_size: String::new(),
                        }
                        .into(),
                        dc_id,
                        target_size: doc.size as u64,
                    });
                }
            }
        }
        _ => {}
    }
    out
}

fn downloadable_photo_size_info(size: &tl::enums::PhotoSize) -> Option<(String, usize)> {
    match size {
        tl::enums::PhotoSize::Size(s) => Some((s.r#type.clone(), s.size.max(0) as usize)),
        tl::enums::PhotoSize::Progressive(p) => {
            let max_s = p.sizes.iter().copied().max().unwrap_or(0).max(0) as usize;
            Some((p.r#type.clone(), max_s))
        }
        _ => None,
    }
}

fn select_largest_downloadable_photo_size(sizes: &[tl::enums::PhotoSize]) -> Option<(String, usize)> {
    sizes
        .iter()
        .filter_map(downloadable_photo_size_info)
        .max_by_key(|(_, sz)| *sz)
}

fn select_best_thumb_size(
    thumbs: &[tl::enums::PhotoSize],
    preferred_max_bytes: usize,
    hard_max_bytes: usize,
) -> Option<(String, usize)> {
    let candidates: Vec<(String, usize)> = thumbs
        .iter()
        .filter_map(downloadable_photo_size_info)
        .collect();
    if candidates.is_empty() {
        return None;
    }

    let rank = |kind: &str| -> u8 {
        match kind {
            "m" => 0,
            "x" => 1,
            "y" => 2,
            "s" => 3,
            _ => 4,
        }
    };

    candidates
        .iter()
        .filter(|(_, sz)| *sz > 0 && *sz <= preferred_max_bytes)
        .min_by_key(|(t, sz)| (rank(t), std::cmp::Reverse(*sz)))
        .or_else(|| {
            candidates
                .iter()
                .filter(|(_, sz)| *sz > 0 && *sz <= hard_max_bytes)
                .min_by_key(|(t, sz)| (rank(t), *sz))
        })
        .or_else(|| candidates.iter().min_by_key(|(t, sz)| (rank(t), *sz)))
        .cloned()
}

fn select_inline_thumb_bytes(thumbs: &[tl::enums::PhotoSize], max_bytes: usize) -> Option<Vec<u8>> {
    for thumb in thumbs {
        if let tl::enums::PhotoSize::PhotoCachedSize(c) = thumb {
            if !c.bytes.is_empty() && c.bytes.len() <= max_bytes && is_valid_image_bytes(&c.bytes) {
                return Some(c.bytes.clone());
            }
        }
    }
    None
}

fn media_unique_id(media: Media) -> Option<String> {
    match media {
        Media::Document(doc) => Some(doc.id().to_string()),
        Media::Photo(photo) => Some(photo.id().to_string()),
        _ => None,
    }
}

async fn read_chunk_exact_or_eof(
    file: &mut tokio::fs::File,
    buf: &mut [u8],
) -> Result<usize, DriveError> {
    let mut filled = 0;
    while filled < buf.len() {
        match file.read(&mut buf[filled..]).await {
            Ok(0) => break,
            Ok(n) => filled += n,
            Err(ref e) if e.kind() == std::io::ErrorKind::Interrupted => continue,
            Err(e) => return Err(DriveError::from(e)),
        }
    }
    Ok(filled)
}

#[cfg(test)]
mod tests {
    use super::*;

    fn sample_message(id: i32, peer_user_id: i64, media: Option<tl::enums::MessageMedia>) -> tl::enums::Message {
        tl::types::Message {
            out: true,
            mentioned: false,
            media_unread: false,
            silent: false,
            post: false,
            from_scheduled: false,
            legacy: false,
            edit_hide: false,
            pinned: false,
            noforwards: false,
            invert_media: false,
            offline: false,
            video_processing_pending: false,
            paid_suggested_post_stars: false,
            paid_suggested_post_ton: false,
            id,
            from_id: None,
            from_boosts_applied: None,
            peer_id: tl::types::PeerUser { user_id: peer_user_id }.into(),
            saved_peer_id: None,
            fwd_from: None,
            via_bot_id: None,
            via_business_bot_id: None,
            reply_to: None,
            date: 1_700_000_000,
            message: String::new(),
            media,
            reply_markup: None,
            entities: None,
            views: None,
            forwards: None,
            replies: None,
            edit_date: None,
            post_author: None,
            grouped_id: None,
            reactions: None,
            restriction_reason: None,
            ttl_period: None,
            quick_reply_shortcut_id: None,
            effect: None,
            factcheck: None,
            report_delivery_until_date: None,
            paid_message_stars: None,
            suggested_post: None,
            schedule_repeat_period: None,
            summary_from_language: None,
            from_rank: None,
            guestchat_via_from: None,
            rich_message: None,
        }
        .into()
    }

    fn sample_document_media(doc_id: i64, mime_type: &str, size: i64, dc_id: i32) -> tl::enums::MessageMedia {
        tl::types::MessageMediaDocument {
            nopremium: false,
            spoiler: false,
            video: false,
            round: false,
            voice: false,
            document: Some(
                tl::types::Document {
                    id: doc_id,
                    access_hash: 999_888,
                    file_reference: vec![1, 2, 3],
                    date: 1_700_000_000,
                    mime_type: mime_type.to_string(),
                    size,
                    thumbs: None,
                    video_thumbs: None,
                    dc_id,
                    attributes: Vec::new(),
                }
                .into(),
            ),
            alt_documents: None,
            video_cover: None,
            video_timestamp: None,
            ttl_seconds: None,
        }
        .into()
    }

    fn sample_photo_media(photo_id: i64, dc_id: i32) -> tl::enums::MessageMedia {
        tl::types::MessageMediaPhoto {
            spoiler: false,
            live_photo: false,
            photo: Some(
                tl::types::Photo {
                    has_stickers: false,
                    id: photo_id,
                    access_hash: 777_666,
                    file_reference: vec![4, 5, 6],
                    date: 1_700_000_000,
                    sizes: vec![
                        tl::types::PhotoSize {
                            r#type: "m".to_string(),
                            w: 320,
                            h: 240,
                            size: 18_000,
                        }
                        .into(),
                        tl::types::PhotoSizeProgressive {
                            r#type: "y".to_string(),
                            w: 1280,
                            h: 960,
                            sizes: vec![12_000, 48_000, 96_000],
                        }
                        .into(),
                    ],
                    video_sizes: None,
                    dc_id,
                }
                .into(),
            ),
            video: None,
            ttl_seconds: None,
        }
        .into()
    }

    #[test]
    fn extract_sent_message_id_handles_all_update_variants() {
        let short_sent = tl::enums::Updates::UpdateShortSentMessage(
            tl::types::UpdateShortSentMessage {
                out: true,
                id: 2116,
                pts: 1,
                pts_count: 1,
                date: 1_700_000_000,
                media: None,
                entities: None,
                ttl_period: None,
            },
        );
        assert_eq!(extract_sent_message_id(&short_sent), Some(2116));

        let msg_id_update = tl::enums::Updates::Updates(tl::types::Updates {
            updates: vec![tl::types::UpdateMessageId {
                id: 2118,
                random_id: 42,
            }
            .into()],
            users: Vec::new(),
            chats: Vec::new(),
            date: 1_700_000_000,
            seq: 0,
        });
        assert_eq!(extract_sent_message_id(&msg_id_update), Some(2118));

        let new_msg_update = tl::enums::Updates::Updates(tl::types::Updates {
            updates: vec![tl::types::UpdateNewMessage {
                message: sample_message(2111, 123456, None),
                pts: 2,
                pts_count: 1,
            }
            .into()],
            users: Vec::new(),
            chats: Vec::new(),
            date: 1_700_000_000,
            seq: 0,
        });
        assert_eq!(extract_sent_message_id(&new_msg_update), Some(2111));

        let new_ch_msg_update = tl::enums::Updates::Combined(tl::types::UpdatesCombined {
            updates: vec![tl::types::UpdateNewChannelMessage {
                message: sample_message(505, 123456, None),
                pts: 3,
                pts_count: 1,
            }
            .into()],
            users: Vec::new(),
            chats: Vec::new(),
            date: 1_700_000_000,
            seq_start: 0,
            seq: 0,
        });
        assert_eq!(extract_sent_message_id(&new_ch_msg_update), Some(505));
    }

    #[test]
    fn find_message_media_handles_all_messages_variants_and_saved_messages_peer() {
        // Saved Messages (chat_id = 0) returns Peer::User(real_self_id) instead of 0.
        let m1 = sample_message(2116, 987654321, Some(sample_document_media(10, "image/jpeg", 106_000, 2)));
        let resp_messages = tl::enums::messages::Messages::Messages(tl::types::messages::Messages {
            messages: vec![m1.clone()],
            topics: Vec::new(),
            chats: Vec::new(),
            users: Vec::new(),
        });
        assert!(find_message_media(resp_messages, 2116, 0, 1).is_ok());

        let resp_slice = tl::enums::messages::Messages::Slice(tl::types::messages::MessagesSlice {
            inexact: false,
            count: 1,
            next_rate: None,
            offset_id_offset: None,
            search_flood: None,
            messages: vec![m1.clone()],
            topics: Vec::new(),
            chats: Vec::new(),
            users: Vec::new(),
        });
        assert!(find_message_media(resp_slice, 2116, 0, 1).is_ok());

        let resp_channel = tl::enums::messages::Messages::ChannelMessages(
            tl::types::messages::ChannelMessages {
                inexact: false,
                pts: 10,
                count: 1,
                offset_id_offset: None,
                messages: vec![m1],
                topics: Vec::new(),
                chats: Vec::new(),
                users: Vec::new(),
            },
        );
        assert!(find_message_media(resp_channel, 2116, 42, 1).is_ok());
    }

    #[test]
    fn resolve_download_location_supports_photo_heic_and_tdv1_document() {
        let photo = sample_photo_media(101, 4);
        let (loc, dc) = resolve_download_location(&photo, 2111, 1).expect("photo location");
        assert_eq!(dc, 4);
        assert!(matches!(loc, tl::enums::InputFileLocation::InputPhotoFileLocation(p) if p.thumb_size == "y"));

        let heic = sample_document_media(202, "image/heic", 240_000, 2);
        let (loc, dc) = resolve_download_location(&heic, 2118, 1).expect("heic doc location");
        assert_eq!(dc, 2);
        assert!(matches!(loc, tl::enums::InputFileLocation::InputDocumentFileLocation(d) if d.id == 202));

        let tdv1 = sample_document_media(303, "application/octet-stream", 512_000, 3);
        let (loc, dc) = resolve_download_location(&tdv1, 2120, 1).expect("tdv1 doc location");
        assert_eq!(dc, 3);
        assert!(matches!(loc, tl::enums::InputFileLocation::InputDocumentFileLocation(d) if d.id == 303));
    }

    #[test]
    fn is_valid_image_bytes_accepts_heic_avif_bmp_ico() {
        assert!(is_valid_image_bytes(b"\x00\x00\x00\x18ftypheic\x00\x00"));
        assert!(is_valid_image_bytes(b"\x00\x00\x00\x18ftypmif1\x00\x00"));
        assert!(is_valid_image_bytes(b"\x00\x00\x00\x18ftypheix\x00\x00"));
        assert!(is_valid_image_bytes(b"\x00\x00\x00\x18ftyphevx\x00\x00"));
        assert!(is_valid_image_bytes(b"\x00\x00\x00\x18ftypavif\x00\x00"));
        assert!(is_valid_image_bytes(b"\x00\x00\x00\x18ftypavis\x00\x00"));
        assert!(is_valid_image_bytes(b"BM\x36\x00\x00\x00"));
        assert!(is_valid_image_bytes(&[0x00, 0x00, 0x01, 0x00, 0x01, 0x00]));
        assert!(!is_valid_image_bytes(b"\x00\x00\x00\x18ftypisom\x00\x00"));
    }

    #[test]
    fn part_byte_len_handles_full_and_final_parts() {
        let total = (UPLOAD_CHUNK_SIZE as u64) * 2 + 123;
        assert_eq!(part_byte_len(0, total), UPLOAD_CHUNK_SIZE as u64);
        assert_eq!(part_byte_len(1, total), UPLOAD_CHUNK_SIZE as u64);
        assert_eq!(part_byte_len(2, total), 123);
        assert_eq!(part_byte_len(3, total), 0);
    }

    #[test]
    fn select_preview_candidates_allows_large_heic_document_without_thumb() {
        let heic = sample_document_media(404, "image/heic", 6 * 1024 * 1024, 2);
        let candidates = select_preview_candidates(&heic, 256 * 1024, 512 * 1024, 1);
        assert_eq!(candidates.len(), 1);
        assert!(matches!(candidates[0], PreviewCandidate::Remote { target_size, .. } if target_size == 6 * 1024 * 1024));
    }
}
