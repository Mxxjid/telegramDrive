//! Real [`TelegramGateway`] implementation built on `grammers` 0.12.

use std::collections::HashMap;
use std::path::Path;
use std::sync::atomic::{AtomicBool, Ordering};
use std::sync::{Arc, Mutex};

use async_trait::async_trait;
use grammers_client::media::{Media, Uploaded};
use grammers_client::message::InputMessage;
use grammers_client::peer::Peer;
use grammers_session::Session;
use grammers_session::types::{ChannelKind, PeerAuth, PeerId, PeerInfo, PeerRef};
use grammers_tl_types as tl;
use tokio::io::AsyncReadExt;
use tokio::sync::Mutex as AsyncMutex;

use crate::error::DriveError;
use crate::gateway::{ProgressCallback, RemoteFileEntry, TelegramGateway, UploadedFile};
use crate::models::{StorageSource, TransferTask};
use crate::telegram::auth::TelegramClient;
use crate::telegram::range::MTPROTO_MAX_CHUNK_SIZE;
use crate::telegram::map_invocation_error;

/// Fixed streaming upload chunk size (512 KiB).
pub const UPLOAD_CHUNK_SIZE: usize = 512 * 1024;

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
        let cancel_flag = self.register_cancel_flag(&task.id);
        let result = self
            .upload_file_inner(task, source, caption, on_progress, &cancel_flag)
            .await;
        self.clear_cancel_flag(&task.id);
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
        on_progress: ProgressCallback,
        cancel_flag: &AtomicBool,
    ) -> Result<UploadedFile, DriveError> {
        let path = Path::new(&task.local_path);
        let mut file = tokio::fs::File::open(path).await?;
        let size_bytes = file.metadata().await?.len();
        if size_bytes == 0 {
            return Err(DriveError::InvalidInput(
                "cannot upload empty file to Telegram".into(),
            ));
        }

        let peer = self.resolve_source_peer(source).await?;
        let total_parts_u64 = size_bytes.div_ceil(UPLOAD_CHUNK_SIZE as u64);
        let total_parts = i32::try_from(total_parts_u64)
            .map_err(|_| DriveError::InvalidInput("file exceeds maximum Telegram part count".into()))?;

        let file_id: i64 = rand::random();
        let is_big = size_bytes > BIG_FILE_THRESHOLD;
        let file_name = if task.file_name.trim().is_empty() {
            path.file_name()
                .map(|n| n.to_string_lossy().to_string())
                .filter(|n| !n.is_empty())
                .unwrap_or_else(|| "file.bin".to_string())
        } else {
            task.file_name.clone()
        };

        let mut buffer = vec![0u8; UPLOAD_CHUNK_SIZE];
        let mut md5_ctx = md5::Context::new();
        let mut part_index: i32 = 0;
        let mut uploaded_bytes: u64 = 0;

        loop {
            if cancel_flag.load(Ordering::SeqCst) {
                return Err(DriveError::TransferCancelled);
            }

            let read_len = read_chunk_exact_or_eof(&mut file, &mut buffer).await?;
            if read_len == 0 {
                break;
            }
            let chunk = buffer[..read_len].to_vec();

            let stored = if is_big {
                self.tg
                    .client()
                    .invoke(&tl::functions::upload::SaveBigFilePart {
                        file_id,
                        file_part: part_index,
                        file_total_parts: total_parts,
                        bytes: chunk,
                    })
                    .await
                    .map_err(|e| map_invocation_error(&e))?
            } else {
                md5_ctx.consume(&chunk);
                self.tg
                    .client()
                    .invoke(&tl::functions::upload::SaveFilePart {
                        file_id,
                        file_part: part_index,
                        bytes: chunk,
                    })
                    .await
                    .map_err(|e| map_invocation_error(&e))?
            };

            if !stored {
                return Err(DriveError::Network(
                    "Telegram rejected uploaded file part".into(),
                ));
            }

            part_index = part_index
                .checked_add(1)
                .ok_or_else(|| DriveError::Internal("upload part index overflow".into()))?;
            uploaded_bytes = uploaded_bytes.saturating_add(read_len as u64);
            on_progress(uploaded_bytes);
        }

        if cancel_flag.load(Ordering::SeqCst) {
            return Err(DriveError::TransferCancelled);
        }

        let raw_input_file: tl::enums::InputFile = if is_big {
            tl::types::InputFileBig {
                id: file_id,
                parts: part_index,
                name: file_name,
            }
            .into()
        } else {
            tl::types::InputFile {
                id: file_id,
                parts: part_index,
                name: file_name,
                md5_checksum: format!("{:x}", md5_ctx.finalize()),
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

        let sent = self
            .tg
            .client()
            .send_message(peer, msg)
            .await
            .map_err(|e| map_invocation_error(&e))?;

        let unique_id = sent.media().and_then(media_unique_id);
        Ok(UploadedFile {
            telegram_chat_id: source_chat_id(source),
            telegram_message_id: i64::from(sent.id()),
            telegram_file_unique_id: unique_id,
            size_bytes: uploaded_bytes,
        })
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

    fn register_cancel_flag(&self, task_id: &str) -> Arc<AtomicBool> {
        let flag = Arc::new(AtomicBool::new(false));
        if let Ok(mut flags) = self.cancel_flags.lock() {
            flags.insert(task_id.to_string(), Arc::clone(&flag));
        }
        flag
    }

    fn clear_cancel_flag(&self, task_id: &str) {
        if let Ok(mut flags) = self.cancel_flags.lock() {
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

        let capacity = usize::try_from(limit).unwrap_or(0);
        let mut out = Vec::with_capacity(capacity);

        for req in requests {
            let mut dc = initial_dc;
            let request = tl::functions::upload::GetFile {
                precise: true,
                cdn_supported: false,
                location: location.clone(),
                offset: i64::try_from(req.offset)
                    .map_err(|_| FetchError::Drive(DriveError::InvalidInput("offset exceeds i64::MAX".into())))?,
                limit: i32::try_from(req.limit)
                    .map_err(|_| FetchError::Drive(DriveError::InvalidInput("limit exceeds i32::MAX".into())))?,
            };

            let mut migrated_once = false;
            let mut authed_once = false;
            let chunk = loop {
                match self.tg.client().invoke_in_dc(dc, &request).await {
                    Ok(tl::enums::upload::File::File(f)) => break f.bytes,
                    Ok(tl::enums::upload::File::CdnRedirect(_)) => {
                        return Err(FetchError::Drive(DriveError::Network(
                            "unexpected CDN redirect while downloading file".into(),
                        )));
                    }
                    Err(grammers_mtsender::InvocationError::Rpc(ref err))
                        if err.code == FILE_MIGRATE_CODE && !migrated_once =>
                    {
                        if let Some(new_dc) = err.value {
                            dc = new_dc as i32;
                            migrated_once = true;
                            continue;
                        }
                        return Err(FetchError::Drive(map_invocation_error(
                            &grammers_mtsender::InvocationError::Rpc(err.clone()),
                        )));
                    }
                    Err(grammers_mtsender::InvocationError::Rpc(ref err))
                        if err.name == "AUTH_KEY_UNREGISTERED" && !authed_once =>
                    {
                        authed_once = true;
                        if let Err(e) = self.copy_auth_to_dc(dc).await {
                            return Err(FetchError::Drive(e));
                        }
                        continue;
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
    Drive(DriveError),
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
                Err(FetchError::FileReferenceExpired(e)) | Err(FetchError::Drive(e)) => return Err(e),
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

            let mut ref_expired = false;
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
                                ref_expired = true;
                                break;
                            }
                            Err(FetchError::FileReferenceExpired(e)) | Err(FetchError::Drive(e)) => {
                                return Err(e);
                            }
                        }
                    }
                }
            }

            if ref_expired {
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
}

fn source_chat_id(source: &StorageSource) -> i64 {
    match source {
        StorageSource::SavedMessages => 0,
        StorageSource::PrivateChannel { chat_id }
        | StorageSource::SupergroupTopic { chat_id, .. } => *chat_id,
    }
}

/// Checks that `bytes` begins with a complete supported image magic signature
/// (JPEG `FF D8 FF`, PNG `89 50 4E 47`, WebP `RIFF....WEBP`, GIF `GIF8`, or HEIF/HEIC `ftyp`).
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
        if matches!(brand, b"heic" | b"heix" | b"mif1" | b"msf1" | b"hevc") {
            return true;
        }
    }
    false
}

/// Extracts the sent message ID from any `tl::enums::Updates` variant returned by `sendMedia`.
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
                let is_image = doc.mime_type.starts_with("image/");
                let doc_size = usize::try_from(doc.size).unwrap_or(usize::MAX);
                if is_image && doc.size > 0 && doc_size <= hard_max_bytes {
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
    fn is_valid_image_bytes_accepts_heic_and_heif_brands() {
        assert!(is_valid_image_bytes(b"\x00\x00\x00\x18ftypheic\x00\x00"));
        assert!(is_valid_image_bytes(b"\x00\x00\x00\x18ftypmif1\x00\x00"));
        assert!(is_valid_image_bytes(b"\x00\x00\x00\x18ftypheix\x00\x00"));
        assert!(!is_valid_image_bytes(b"\x00\x00\x00\x18ftypisom\x00\x00"));
    }
}
