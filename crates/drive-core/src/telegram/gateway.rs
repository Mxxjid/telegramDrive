//! Real [`TelegramGateway`] implementation built on `grammers` 0.12.

use std::collections::HashMap;
use std::path::Path;
use std::sync::atomic::{AtomicBool, Ordering};
use std::sync::{Arc, Mutex};

use async_trait::async_trait;
use grammers_client::media::{Downloadable, Media, PhotoSize, Uploaded};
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
    auth_copied_dcs: AsyncMutex<Vec<i32>>,
    cancel_flags: Mutex<HashMap<String, Arc<AtomicBool>>>,
}

impl GrammersGateway {
    /// Wraps a connected [`TelegramClient`] as a [`TelegramGateway`].
    pub fn new(tg: Arc<TelegramClient>) -> Self {
        Self {
            tg,
            peer_cache: AsyncMutex::new(HashMap::new()),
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

        while let Some(dialog) = dialogs
            .next()
            .await
            .map_err(|e| map_invocation_error(&e))?
        {
            match dialog.peer() {
                Peer::Channel(ch) => {
                    let chat_id = ch.id().bare_id_unchecked();
                    cache.insert(chat_id, dialog.peer_ref());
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
            .ok_or_else(|| DriveError::NotFound(format!("Telegram channel not found: {chat_id}")))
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

    async fn fetch_message_media(
        &self,
        chat_id: i64,
        message_id: i64,
    ) -> Result<Option<(Media, i32)>, DriveError> {
        let peer = self.resolve_chat_peer(chat_id).await?;
        let msg_id = i32::try_from(message_id)
            .map_err(|_| DriveError::InvalidInput("message_id out of i32 range".into()))?;

        let messages = self
            .tg
            .client()
            .get_messages_by_id(peer, &[msg_id])
            .await
            .map_err(|e| map_invocation_error(&e))?;

        let Some(message) = messages.into_iter().next().flatten() else {
            return Ok(None);
        };
        let Some(media) = message.media() else {
            return Ok(None);
        };
        let home_dc = self
            .tg
            .session()
            .home_dc_id()
            .map_err(|e| DriveError::Storage(format!("session error: {e}")))?;
        let initial_dc = media.dc_id().unwrap_or(home_dc);
        Ok(Some((media, initial_dc)))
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
            let (media, initial_dc) = self
                .fetch_message_media(chat_id, message_id)
                .await?
                .ok_or_else(|| DriveError::NotFound(format!("message {message_id} or media not found")))?;
            let location = media
                .to_raw_input_location()
                .ok_or_else(|| DriveError::InvalidInput("message media is not downloadable".into()))?;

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

        // Allow up to 512 KiB for a real downloadable thumbnail so JPEG footers are never truncated.
        let thumb_budget = max_bytes.max(512 * 1024);

        for attempt in 0..2 {
            let Some((media, initial_dc)) = self.fetch_message_media(chat_id, message_id).await? else {
                return Ok(None);
            };

            let thumbs = match &media {
                Media::Photo(photo) => photo.thumbs(),
                Media::Document(doc) => doc.thumbs(),
                _ => Vec::new(),
            };

            // 1. Prefer real downloadable PhotoSize / PhotoSizeProgressive ("m", "x", "y", "s")
            //    and skip PhotoStrippedSize completely because it omits standard JPEG tables.
            if let Some(best_thumb) = select_downloadable_thumb(&thumbs, max_bytes, thumb_budget) {
                if let Some(location) = best_thumb.to_raw_input_location() {
                    let target_size = (best_thumb.size() as u64).max(thumb_budget as u64);
                    match self
                        .fetch_location_range(location, initial_dc, 0, target_size)
                        .await
                    {
                        Ok(bytes) => {
                            if is_valid_image_bytes(&bytes) {
                                return Ok(Some(bytes));
                            }
                        }
                        Err(FetchError::FileReferenceExpired(_)) if attempt == 0 => continue,
                        Err(FetchError::FileReferenceExpired(e)) | Err(FetchError::Drive(e)) => {
                            return Err(e);
                        }
                    }
                }
            }

            // 2. Fall back to embedded PhotoCachedSize only if it contains valid complete image bytes.
            if let Some(inline) = select_inline_thumb(&thumbs, thumb_budget) {
                if is_valid_image_bytes(&inline) {
                    return Ok(Some(inline));
                }
            }

            // 3. For image documents without thumbnails, fetch the full document when within budget.
            if let Media::Document(doc) = media {
                let is_image = doc.mime_type().is_some_and(|m| m.starts_with("image/"));
                let doc_size = doc.size().unwrap_or(0);
                if is_image && doc_size > 0 && doc_size <= thumb_budget {
                    if let Some(location) = doc.to_raw_input_location() {
                        match self
                            .fetch_location_range(location, initial_dc, 0, doc_size as u64)
                            .await
                        {
                            Ok(bytes) => {
                                if is_valid_image_bytes(&bytes) {
                                    return Ok(Some(bytes));
                                }
                            }
                            Err(FetchError::FileReferenceExpired(_)) if attempt == 0 => continue,
                            Err(FetchError::FileReferenceExpired(e)) | Err(FetchError::Drive(e)) => {
                                return Err(e);
                            }
                        }
                    }
                }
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
/// (JPEG `FF D8`, PNG `89 50 4E 47`, WebP `RIFF....WEBP`, or GIF `GIF8`).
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
    false
}

fn select_downloadable_thumb(
    thumbs: &[PhotoSize],
    preferred_max_bytes: usize,
    hard_max_bytes: usize,
) -> Option<&PhotoSize> {
    let candidates: Vec<&PhotoSize> = thumbs
        .iter()
        .filter(|t| matches!(t, PhotoSize::Size(_) | PhotoSize::Progressive(_)))
        .collect();
    if candidates.is_empty() {
        return None;
    }

    // Prefer medium/crisp Telegram thumbnail types first ("m", "x", "y", "s").
    let rank = |t: &&PhotoSize| -> u8 {
        match t.photo_type().as_str() {
            "m" => 0,
            "x" => 1,
            "y" => 2,
            "s" => 3,
            _ => 4,
        }
    };

    candidates
        .iter()
        .copied()
        .filter(|t| t.size() > 0 && t.size() <= preferred_max_bytes)
        .min_by_key(|t| (rank(t), std::cmp::Reverse(t.size())))
        .or_else(|| {
            candidates
                .iter()
                .copied()
                .filter(|t| t.size() > 0 && t.size() <= hard_max_bytes)
                .min_by_key(|t| (rank(t), t.size()))
        })
        .or_else(|| {
            candidates
                .iter()
                .copied()
                .min_by_key(|t| (rank(t), t.size()))
        })
}

fn select_inline_thumb(thumbs: &[PhotoSize], max_bytes: usize) -> Option<Vec<u8>> {
    // Only use PhotoCachedSize (complete JPEG bytes); skip PhotoStrippedSize because it
    // omits standard JPEG headers/tables and fails decoding on Android BitmapFactory / Coil.
    for thumb in thumbs {
        if let PhotoSize::Cached(_) = thumb {
            if let Some(data) = thumb.to_data() {
                if !data.is_empty() && data.len() <= max_bytes && is_valid_image_bytes(&data) {
                    return Some(data);
                }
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
