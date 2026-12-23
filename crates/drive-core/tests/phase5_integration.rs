use std::collections::HashMap;
use std::io::Cursor;
use std::sync::atomic::{AtomicI64, Ordering};
use std::sync::{Arc, Mutex};

use async_trait::async_trait;
use drive_core::{
    current_timestamp_secs, decode_vault_caption, encrypt_stream, encode_vault_caption,
    encrypted_file_size, generate_salt, is_valid_image_bytes, ChunkManifest, ChunkPart, Database,
    DriveError, FileNode, MediaFilter, MediaStreamReader, ProgressCallback, RemoteFileEntry,
    SchedulerConfig, StorageSource, SyncEngine, TelegramGateway, TransferDirection,
    TransferScheduler, TransferStatus, TransferTask, UploadedFile, VaultCaptionMeta, VaultSession,
    VaultStatus, HEADER_SIZE, TAG_SIZE,
};
use uuid::Uuid;

#[derive(Default)]
struct InMemoryGateway {
    next_id: AtomicI64,
    blobs: Mutex<HashMap<i64, Vec<u8>>>,
    captions: Mutex<HashMap<i64, Option<String>>>,
    names: Mutex<HashMap<i64, String>>,
}

impl InMemoryGateway {
    fn insert_blob(&self, id: i64, bytes: Vec<u8>) {
        self.blobs.lock().expect("lock").insert(id, bytes);
    }

    fn get_blob(&self, id: i64) -> Option<Vec<u8>> {
        self.blobs.lock().expect("lock").get(&id).cloned()
    }
}

#[async_trait]
impl TelegramGateway for InMemoryGateway {
    async fn upload_file(
        &self,
        task: &TransferTask,
        _source: &StorageSource,
        on_progress: ProgressCallback,
    ) -> Result<UploadedFile, DriveError> {
        let data = tokio::fs::read(&task.local_path).await?;
        let id = self.next_id.fetch_add(1, Ordering::SeqCst) + 1;
        let len = data.len() as u64;
        self.blobs.lock().expect("lock").insert(id, data);
        self.names.lock().expect("lock").insert(id, task.file_name.clone());
        on_progress(len);
        Ok(UploadedFile {
            telegram_chat_id: 0,
            telegram_message_id: id,
            telegram_file_unique_id: Some(format!("u-{id}")),
            size_bytes: len,
        })
    }

    async fn upload_file_with_caption(
        &self,
        task: &TransferTask,
        source: &StorageSource,
        caption: Option<&str>,
        on_progress: ProgressCallback,
    ) -> Result<UploadedFile, DriveError> {
        let uploaded = self.upload_file(task, source, on_progress).await?;
        self.captions
            .lock()
            .expect("lock")
            .insert(uploaded.telegram_message_id, caption.map(str::to_string));
        Ok(uploaded)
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
            .ok_or_else(|| DriveError::NotFound("blob missing".into()))?;
        let start = (offset as usize).min(data.len());
        let end = start.saturating_add(limit as usize).min(data.len());
        Ok(data[start..end].to_vec())
    }

    async fn list_remote_files(
        &self,
        _source: &StorageSource,
        _limit: usize,
        offset_message_id: Option<i64>,
    ) -> Result<Vec<RemoteFileEntry>, DriveError> {
        if offset_message_id.is_some() {
            return Ok(Vec::new());
        }
        let blobs = self.blobs.lock().expect("lock");
        let captions = self.captions.lock().expect("lock");
        let names = self.names.lock().expect("lock");
        let mut entries = Vec::new();
        for (&msg_id, data) in blobs.iter() {
            entries.push(RemoteFileEntry {
                telegram_chat_id: 0,
                telegram_message_id: msg_id,
                telegram_file_unique_id: Some(format!("u-{msg_id}")),
                name: names
                    .get(&msg_id)
                    .cloned()
                    .unwrap_or_else(|| format!("doc_{msg_id}.tdv1")),
                mime_type: "application/octet-stream".to_string(),
                size_bytes: data.len() as u64,
                caption: captions.get(&msg_id).cloned().flatten(),
                created_at: current_timestamp_secs(),
            });
        }
        Ok(entries)
    }

    async fn delete_message(&self, _chat_id: i64, _message_id: i64) -> Result<(), DriveError> {
        Ok(())
    }
}

fn sample_file(id: &str, name: &str, mime: &str, size: u64, encrypted: bool, enc_size: Option<u64>) -> FileNode {
    let now = current_timestamp_secs();
    FileNode {
        id: id.to_string(),
        folder_id: None,
        name: name.to_string(),
        mime_type: mime.to_string(),
        size_bytes: size,
        telegram_chat_id: 0,
        telegram_message_id: 1,
        telegram_file_unique_id: None,
        sha256: None,
        is_encrypted: encrypted,
        encrypted_size_bytes: enc_size,
        manifest_json: None,
        created_at: now,
        updated_at: now,
    }
}

#[test]
fn migration_v2_playback_positions_media_and_vault_filters() {
    let db = Database::open_in_memory().expect("open in-memory");
    assert_eq!(db.schema_version().expect("version"), 2);

    db.upsert_file(&sample_file("v1", "clip.mp4", "video/mp4", 5000, false, None))
        .expect("insert video");
    db.upsert_file(&sample_file("v2", "finished.mp4", "video/mp4", 5000, false, None))
        .expect("insert finished video");
    db.upsert_file(&sample_file("p1", "photo.jpg", "image/jpeg", 2000, false, None))
        .expect("insert photo");
    db.upsert_file(&sample_file("a1", "song.mp3", "audio/mpeg", 3000, false, None))
        .expect("insert audio");
    db.upsert_file(&sample_file("d1", "notes.pdf", "application/pdf", 1000, false, None))
        .expect("insert pdf");
    db.upsert_file(&sample_file("s1", "secret.mp4", "video/mp4", 4096, true, Some(4145)))
        .expect("insert vault video");

    assert_eq!(db.list_media_files(MediaFilter::All, 50, 0).expect("all").len(), 4);
    assert_eq!(db.list_media_files(MediaFilter::Video, 50, 0).expect("video").len(), 2);
    assert_eq!(db.list_media_files(MediaFilter::Photo, 50, 0).expect("photo").len(), 1);
    assert_eq!(db.list_media_files(MediaFilter::Audio, 50, 0).expect("audio").len(), 1);

    let vault_files = db.list_vault_files(50, 0).expect("vault");
    assert_eq!(vault_files.len(), 1);
    assert_eq!(vault_files[0].id, "s1");
    assert_eq!(vault_files[0].encrypted_size_bytes, Some(4145));

    db.save_playback_position("v1", 42_000, 120_000).expect("save v1");
    db.save_playback_position("v2", 118_000, 120_000).expect("save finished");
    db.save_playback_position("s1", 10_000, 60_000).expect("save secret");

    let saved = db.get_playback_position("v1").expect("get").expect("present");
    assert_eq!(saved.position_ms, 42_000);
    assert_eq!(saved.duration_ms, 120_000);

    // Continue watching excludes finished videos and encrypted Vault items.
    let cw = db.list_continue_watching(10).expect("continue watching");
    assert_eq!(cw.len(), 1);
    assert_eq!(cw[0].file.id, "v1");
}

#[tokio::test(flavor = "multi_thread", worker_threads = 2)]
async fn vault_lifecycle_and_encrypted_scheduler_round_trip() {
    let dir = std::env::temp_dir().join(format!("drive-p5-vault-{}", Uuid::new_v4()));
    std::fs::create_dir_all(&dir).expect("mkdir");
    let db = Database::open_in_memory().expect("open db");
    let vault = Arc::new(VaultSession::new(db.clone()));

    assert_eq!(vault.status().expect("status"), VaultStatus::Uninitialized);
    assert!(vault.setup("short").is_err());

    vault.setup("correct-horse-battery").expect("setup");
    assert_eq!(vault.status().expect("status"), VaultStatus::Unlocked);
    assert!(vault.key_copy().is_ok());

    // Raw passphrase must never appear inside persisted verifier JSON.
    let stored = db
        .get_setting("vault_verifier_v1")
        .expect("get verifier")
        .expect("verifier exists");
    assert!(!stored.contains("correct-horse-battery"));

    vault.lock();
    assert_eq!(vault.status().expect("status"), VaultStatus::Locked);
    assert!(vault.key_copy().is_err());

    assert!(vault.unlock("wrong-passphrase").is_err());
    assert_eq!(vault.status().expect("status"), VaultStatus::Locked);

    vault.unlock("correct-horse-battery").expect("unlock");
    assert_eq!(vault.status().expect("status"), VaultStatus::Unlocked);

    // Upload encrypted file via TransferScheduler.
    let src_path = dir.join("secret-doc.bin");
    let payload: Vec<u8> = (0..(256 * 1024 + 137)).map(|i| ((i * 13 + 7) % 256) as u8).collect();
    std::fs::write(&src_path, &payload).expect("write payload");

    let gw = Arc::new(InMemoryGateway::default());
    let scheduler = TransferScheduler::new(db.clone(), gw.clone(), SchedulerConfig::default())
        .with_split_settings(10 * 1024 * 1024, dir.join("tmp"))
        .with_vault_session(Arc::clone(&vault));

    let now = current_timestamp_secs();
    scheduler
        .enqueue(&TransferTask {
            id: "enc-up".into(),
            direction: TransferDirection::Upload,
            status: TransferStatus::Queued,
            local_path: src_path.to_string_lossy().to_string(),
            target_folder_id: None,
            file_id: Some("vault-item-1".into()),
            file_name: "secret-doc.bin".into(),
            total_bytes: payload.len() as u64,
            transferred_bytes: 0,
            priority: 1,
            retry_count: 0,
            next_retry_at: None,
            last_error: None,
            encrypt_vault: true,
            created_at: now,
            updated_at: now,
        })
        .expect("enqueue upload");

    for h in scheduler.dispatch_available().expect("dispatch") {
        h.await.expect("join upload");
    }

    let indexed = db.get_file("vault-item-1").expect("get").expect("exists");
    assert!(indexed.is_encrypted);
    assert_eq!(indexed.size_bytes, payload.len() as u64);
    assert!(indexed.encrypted_size_bytes.expect("enc size") > payload.len() as u64);

    // Remote stored bytes must be TDV1 ciphertext, NOT plaintext.
    let remote = gw.get_blob(indexed.telegram_message_id).expect("remote blob");
    assert_eq!(&remote[..4], b"TDV1");
    assert_ne!(&remote[HEADER_SIZE..HEADER_SIZE + 16], &payload[..16]);

    // Download fails cleanly if Vault is locked.
    vault.lock();
    let dl_locked_path = dir.join("should-not-exist.bin");
    scheduler
        .enqueue(&TransferTask {
            id: "enc-dl-locked".into(),
            direction: TransferDirection::Download,
            status: TransferStatus::Queued,
            local_path: dl_locked_path.to_string_lossy().to_string(),
            target_folder_id: None,
            file_id: Some("vault-item-1".into()),
            file_name: "secret-doc.bin".into(),
            total_bytes: payload.len() as u64,
            transferred_bytes: 0,
            priority: 1,
            retry_count: 0,
            next_retry_at: None,
            last_error: None,
            encrypt_vault: false,
            created_at: now,
            updated_at: now,
        })
        .expect("enqueue locked dl");
    for h in scheduler.dispatch_available().expect("dispatch") {
        h.await.expect("join locked dl");
    }
    let failed = db.get_transfer("enc-dl-locked").expect("get").expect("exists");
    assert_eq!(failed.status, TransferStatus::Failed);
    assert!(!dl_locked_path.exists());

    // Unlock and decrypt-download successfully.
    vault.unlock("correct-horse-battery").expect("unlock");
    let dl_path = dir.join("restored-secret.bin");
    scheduler
        .enqueue(&TransferTask {
            id: "enc-dl-ok".into(),
            direction: TransferDirection::Download,
            status: TransferStatus::Queued,
            local_path: dl_path.to_string_lossy().to_string(),
            target_folder_id: None,
            file_id: Some("vault-item-1".into()),
            file_name: "secret-doc.bin".into(),
            total_bytes: payload.len() as u64,
            transferred_bytes: 0,
            priority: 1,
            retry_count: 0,
            next_retry_at: None,
            last_error: None,
            encrypt_vault: false,
            created_at: now,
            updated_at: now,
        })
        .expect("enqueue ok dl");
    for h in scheduler.dispatch_available().expect("dispatch") {
        h.await.expect("join ok dl");
    }
    assert_eq!(std::fs::read(&dl_path).expect("read restored"), payload);

    let _ = std::fs::remove_dir_all(&dir);
}

#[tokio::test(flavor = "multi_thread", worker_threads = 2)]
async fn media_stream_reader_handles_manifest_boundaries_and_tdv1_seeks() {
    let db = Database::open_in_memory().expect("open db");
    let gw = Arc::new(InMemoryGateway::default());
    let vault = Arc::new(VaultSession::new(db.clone()));
    vault.setup("stream-secret-pass").expect("setup");
    let key = vault.key_copy().expect("key");
    let reader = MediaStreamReader::new();

    // 1. Multi-part ChunkManifest random-access seek across part boundaries.
    let plain: Vec<u8> = (0..10_000).map(|i| ((i * 31 + 5) % 251) as u8).collect();
    gw.insert_blob(101, plain[0..4000].to_vec());
    gw.insert_blob(102, plain[4000..7500].to_vec());
    gw.insert_blob(103, plain[7500..10_000].to_vec());

    let manifest = ChunkManifest {
        version: 1,
        original_size: plain.len() as u64,
        original_sha256: "unused".into(),
        chunk_size: 4000,
        parts: vec![
            ChunkPart { index: 0, message_id: 101, size_bytes: 4000, sha256: "a".into() },
            ChunkPart { index: 1, message_id: 102, size_bytes: 3500, sha256: "b".into() },
            ChunkPart { index: 2, message_id: 103, size_bytes: 2500, sha256: "c".into() },
        ],
    };
    let mut split_file = sample_file("split-vid", "movie.mp4", "video/mp4", plain.len() as u64, false, None);
    split_file.telegram_message_id = 101;
    split_file.manifest_json = Some(serde_json::to_string(&manifest).expect("manifest json"));
    db.upsert_file(&split_file).expect("upsert split");

    let cross_slice = reader
        .read_range(&db, gw.as_ref(), &vault, "split-vid", 3900, 3800)
        .await
        .expect("cross-part read");
    assert_eq!(cross_slice, plain[3900..7700]);

    let tail_slice = reader
        .read_range(&db, gw.as_ref(), &vault, "split-vid", 9950, 500)
        .await
        .expect("clamped tail read");
    assert_eq!(tail_slice, plain[9950..10_000]);

    // 2. Encrypted TDV1 (small chunk_size = 1024) random-access mid-chunk + cross-chunk seeks.
    let mut enc_buf = Vec::new();
    let salt = generate_salt();
    encrypt_stream(&mut Cursor::new(&plain), &mut enc_buf, key.as_bytes(), salt, 1024)
        .expect("encrypt stream");
    let expected_enc_size = encrypted_file_size(plain.len() as u64, 1024).expect("size");
    assert_eq!(enc_buf.len() as u64, expected_enc_size);
    assert_eq!(enc_buf.len(), HEADER_SIZE + plain.len() + 10 * TAG_SIZE);

    // Store the TDV1 stream split across 2 manifest parts to prove combined split+encrypted seeking.
    let split_at = enc_buf.len() / 2;
    gw.insert_blob(201, enc_buf[..split_at].to_vec());
    gw.insert_blob(202, enc_buf[split_at..].to_vec());
    let enc_manifest = ChunkManifest {
        version: 1,
        original_size: enc_buf.len() as u64,
        original_sha256: "unused".into(),
        chunk_size: split_at as u64,
        parts: vec![
            ChunkPart { index: 0, message_id: 201, size_bytes: split_at as u64, sha256: "x".into() },
            ChunkPart { index: 1, message_id: 202, size_bytes: (enc_buf.len() - split_at) as u64, sha256: "y".into() },
        ],
    };
    let mut enc_file = sample_file(
        "vault-vid",
        "private.mp4",
        "video/mp4",
        plain.len() as u64,
        true,
        Some(enc_buf.len() as u64),
    );
    enc_file.telegram_message_id = 201;
    enc_file.manifest_json = Some(serde_json::to_string(&enc_manifest).expect("enc manifest"));
    db.upsert_file(&enc_file).expect("upsert enc");

    // Mid-chunk read.
    let mid = reader
        .read_range(&db, gw.as_ref(), &vault, "vault-vid", 100, 300)
        .await
        .expect("mid read");
    assert_eq!(mid, plain[100..400]);

    // Cross-chunk read straddling final chunk and manifest split boundary.
    let cross = reader
        .read_range(&db, gw.as_ref(), &vault, "vault-vid", 900, 8900)
        .await
        .expect("cross encrypted read");
    assert_eq!(cross, plain[900..9800]);

    // Final chunk tail read clamped to plaintext size.
    let final_tail = reader
        .read_range(&db, gw.as_ref(), &vault, "vault-vid", 9900, 500)
        .await
        .expect("final tail");
    assert_eq!(final_tail, plain[9900..10_000]);

    // Locking clears header cache and blocks subsequent reads.
    vault.lock();
    reader.clear_header_cache();
    assert!(reader
        .read_range(&db, gw.as_ref(), &vault, "vault-vid", 0, 64)
        .await
        .is_err());
}

#[test]
fn image_magic_bytes_and_vault_caption_codec_validate_strictly() {
    assert!(is_valid_image_bytes(&[0xFF, 0xD8, 0xFF, 0xE0]));
    assert!(is_valid_image_bytes(&[0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A]));
    assert!(is_valid_image_bytes(b"RIFF1234WEBP"));
    assert!(is_valid_image_bytes(b"GIF89a"));
    assert!(!is_valid_image_bytes(&[]));
    assert!(!is_valid_image_bytes(b"TDV1\x01\x00\x00"));
    assert!(!is_valid_image_bytes(&[0x01, 0x10, 0x10, 0xAA])); // raw stripped bytes

    let encoded = encode_vault_caption(
        None,
        Some("/Vault/Photos"),
        &VaultCaptionMeta {
            original_size: 42_123,
            mime_type: "image/jpeg".into(),
            original_name: "trip;2026 [1].jpg".into(),
        },
    );
    let decoded = decode_vault_caption(&encoded).expect("decode vault caption");
    assert_eq!(decoded.original_size, 42_123);
    assert_eq!(decoded.mime_type, "image/jpeg");
    assert_eq!(decoded.original_name, "trip;2026 [1].jpg");
}

#[tokio::test(flavor = "multi_thread", worker_threads = 2)]
async fn regression_vault_jpeg_survives_sync_source_and_streams_byte_for_byte() {
    let dir = std::env::temp_dir().join(format!("drive-p6a-jpeg-{}", Uuid::new_v4()));
    std::fs::create_dir_all(&dir).expect("mkdir");
    let db = Database::open_in_memory().expect("open db");
    let vault = Arc::new(VaultSession::new(db.clone()));
    vault.setup("vault-photo-pass").expect("setup vault");

    // Synthetic valid JPEG header/body/footer spanning multiple stream read chunks.
    let mut jpeg = vec![0xFF, 0xD8, 0xFF, 0xE0, 0x00, 0x10, b'J', b'F', b'I', b'F', 0x00, 0x01];
    jpeg.extend((0..(180 * 1024)).map(|i| ((i * 29 + 11) % 250) as u8));
    jpeg.extend_from_slice(&[0xFF, 0xD9]);
    let src_path = dir.join("vacation_photo.jpg");
    std::fs::write(&src_path, &jpeg).expect("write jpeg");

    let gw = Arc::new(InMemoryGateway::default());
    let scheduler = TransferScheduler::new(db.clone(), gw.clone(), SchedulerConfig::default())
        .with_split_settings(10 * 1024 * 1024, dir.join("tmp"))
        .with_vault_session(Arc::clone(&vault));

    let now = current_timestamp_secs();
    scheduler
        .enqueue(&TransferTask {
            id: "vault-jpg-up".into(),
            direction: TransferDirection::Upload,
            status: TransferStatus::Queued,
            local_path: src_path.to_string_lossy().to_string(),
            target_folder_id: None,
            file_id: Some("vault-jpg-id".into()),
            file_name: "vacation_photo.jpg".into(),
            total_bytes: jpeg.len() as u64,
            transferred_bytes: 0,
            priority: 1,
            retry_count: 0,
            next_retry_at: None,
            last_error: None,
            encrypt_vault: true,
            created_at: now,
            updated_at: now,
        })
        .expect("enqueue");
    for h in scheduler.dispatch_available().expect("dispatch") {
        h.await.expect("upload finish");
    }

    // Run SyncEngine over the uploaded .tdv1 message (simulating pull-to-refresh).
    SyncEngine::sync_source(&db, gw.as_ref(), &StorageSource::SavedMessages, 50)
        .await
        .expect("sync existing");

    let after_sync = db.get_file("vault-jpg-id").expect("get").expect("exists");
    assert!(after_sync.is_encrypted);
    assert_eq!(after_sync.name, "vacation_photo.jpg");
    assert_eq!(after_sync.mime_type, "image/jpeg");
    assert_eq!(after_sync.size_bytes, jpeg.len() as u64);
    assert!(after_sync.encrypted_size_bytes.expect("enc size") > jpeg.len() as u64);

    // Stream back in 64 KiB chunks via MediaStreamReader and verify exact JPEG equality.
    let reader = MediaStreamReader::new();
    let mut restored = Vec::with_capacity(jpeg.len());
    let mut offset = 0u64;
    while offset < after_sync.size_bytes {
        let chunk = reader
            .read_range(&db, gw.as_ref(), &vault, "vault-jpg-id", offset, 64 * 1024)
            .await
            .expect("stream range");
        assert!(!chunk.is_empty());
        offset += chunk.len() as u64;
        restored.extend_from_slice(&chunk);
    }
    assert_eq!(restored, jpeg);

    // Also simulate a brand-new empty DB syncing from Telegram captions alone.
    let fresh_db = Database::open_in_memory().expect("fresh db");
    SyncEngine::sync_source(&fresh_db, gw.as_ref(), &StorageSource::SavedMessages, 50)
        .await
        .expect("fresh sync");
    let fresh_files = fresh_db.list_vault_files(10, 0).expect("list vault");
    assert_eq!(fresh_files.len(), 1);
    assert!(fresh_files[0].is_encrypted);
    assert_eq!(fresh_files[0].name, "vacation_photo.jpg");
    assert_eq!(fresh_files[0].mime_type, "image/jpeg");
    assert_eq!(fresh_files[0].size_bytes, jpeg.len() as u64);

    let mut fresh_restored = Vec::with_capacity(jpeg.len());
    let mut fresh_offset = 0u64;
    while fresh_offset < fresh_files[0].size_bytes {
        let chunk = reader
            .read_range(&fresh_db, gw.as_ref(), &vault, &fresh_files[0].id, fresh_offset, 48 * 1024)
            .await
            .expect("fresh stream range");
        fresh_offset += chunk.len() as u64;
        fresh_restored.extend_from_slice(&chunk);
    }
    assert_eq!(fresh_restored, jpeg);

    let _ = std::fs::remove_dir_all(&dir);
}
