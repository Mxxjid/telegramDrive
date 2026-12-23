use std::io::Cursor;
use std::path::PathBuf;
use std::sync::atomic::{AtomicUsize, Ordering};
use std::sync::Arc;
use std::time::Duration;

use async_trait::async_trait;
use drive_core::{
    current_timestamp_secs, decrypt_chunk, decrypt_stream, derive_key, encrypt_stream,
    generate_salt, ChunkManifest, ChunkPart, Database, DriveError, FileNode, FileSortField,
    FolderNode, ProgressCallback, ProxyConfig, RemoteFileEntry, SchedulerConfig, SortOrder,
    StorageSource, TelegramGateway, TransferDirection, TransferEvent, TransferScheduler,
    TransferStatus, TransferTask, UploadedFile, VaultHeader, HEADER_SIZE, TAG_SIZE,
};
use tokio::sync::watch;
use uuid::Uuid;

fn make_temp_dir(label: &str) -> PathBuf {
    let dir = std::env::temp_dir().join(format!("drive-core-{label}-{}", Uuid::new_v4()));
    std::fs::create_dir_all(&dir).expect("create temp dir");
    dir
}

fn make_folder(id: &str, parent_id: Option<&str>, name: &str) -> FolderNode {
    let now = current_timestamp_secs();
    FolderNode {
        id: id.to_string(),
        parent_id: parent_id.map(str::to_string),
        name: name.to_string(),
        source: StorageSource::SavedMessages,
        created_at: now,
        updated_at: now,
    }
}

fn make_file(id: &str, folder_id: Option<&str>, name: &str, mime: &str, size: u64) -> FileNode {
    let now = current_timestamp_secs();
    FileNode {
        id: id.to_string(),
        folder_id: folder_id.map(str::to_string),
        name: name.to_string(),
        mime_type: mime.to_string(),
        size_bytes: size,
        telegram_chat_id: 1001,
        telegram_message_id: 42,
        telegram_file_unique_id: Some(format!("uniq-{id}")),
        sha256: None,
        is_encrypted: false,
        encrypted_size_bytes: None,
        manifest_json: None,
        created_at: now,
        updated_at: now,
    }
}

fn make_transfer(
    id: &str,
    direction: TransferDirection,
    status: TransferStatus,
    local_path: &str,
    file_id: Option<&str>,
    total_bytes: u64,
    transferred_bytes: u64,
) -> TransferTask {
    let now = current_timestamp_secs();
    TransferTask {
        id: id.to_string(),
        direction,
        status,
        local_path: local_path.to_string(),
        target_folder_id: None,
        file_id: file_id.map(str::to_string),
        file_name: format!("{id}.bin"),
        total_bytes,
        transferred_bytes,
        priority: 0,
        retry_count: 0,
        next_retry_at: None,
        last_error: None,
        encrypt_vault: false,
        created_at: now,
        updated_at: now,
    }
}

// -----------------------------------------------------------------------------
// 1. SQLite WAL, folders, constraints, and FTS5 search
// -----------------------------------------------------------------------------

#[test]
fn sqlite_wal_mode_and_schema_migrations_are_idempotent() {
    let dir = make_temp_dir("wal");
    let db_path = dir.join("index.db");

    {
        let db = Database::open(&db_path).expect("open file-backed db");
        assert_eq!(db.journal_mode().expect("journal mode").to_lowercase(), "wal");
        assert_eq!(db.schema_version().expect("schema version"), 2);
        db.set_setting("proxy_enabled", "false")
            .expect("set setting");
    }

    {
        let db = Database::open(&db_path).expect("reopen db");
        assert_eq!(db.schema_version().expect("schema version"), 2);
        assert_eq!(
            db.get_setting("proxy_enabled").expect("get setting").as_deref(),
            Some("false")
        );
    }

    let _ = std::fs::remove_dir_all(&dir);
}

#[test]
fn folder_hierarchy_breadcrumbs_uniqueness_and_cycle_guard() {
    let db = Database::open_in_memory().expect("open in-memory db");

    db.upsert_folder(&make_folder("f-root", None, "Work"))
        .expect("insert root");
    // Root duplicate name must fail even though parent_id IS NULL.
    assert!(db
        .upsert_folder(&make_folder("f-root-dup", None, "Work"))
        .is_err());

    db.upsert_folder(&make_folder("f-proj", Some("f-root"), "Projects"))
        .expect("insert child");
    assert!(db
        .upsert_folder(&make_folder("f-proj-dup", Some("f-root"), "Projects"))
        .is_err());

    db.upsert_folder(&make_folder("f-2026", Some("f-proj"), "2026"))
        .expect("insert grandchild");

    let breadcrumbs = db
        .resolve_folder_path("f-2026")
        .expect("resolve breadcrumb path");
    let names: Vec<&str> = breadcrumbs.iter().map(|f| f.name.as_str()).collect();
    assert_eq!(names, vec!["Work", "Projects", "2026"]);

    // Reparenting root under its own grandchild must fail.
    let err = db
        .upsert_folder(&make_folder("f-root", Some("f-2026"), "Work"))
        .expect_err("cycle must fail");
    assert!(matches!(err, DriveError::InvalidInput(_)));
}

#[test]
fn fts5_search_handles_updates_deletes_and_special_characters() {
    let db = Database::open_in_memory().expect("open in-memory db");
    db.upsert_folder(&make_folder("f-docs", None, "Docs"))
        .expect("insert folder");

    let file_a = make_file(
        "file-1",
        Some("f-docs"),
        "my-quarterly-report-2026.pdf",
        "application/pdf",
        4096,
    );
    let file_b = make_file(
        "file-2",
        Some("f-docs"),
        "O'Brien \"final\" notes (v2).txt",
        "text/plain",
        512,
    );
    let file_c = make_file("file-3", None, "sunset_photo.png", "image/png", 2048);

    db.upsert_file(&file_a).expect("insert file_a");
    db.upsert_file(&file_b).expect("insert file_b");
    db.upsert_file(&file_c).expect("insert file_c");

    // Prefix search on hyphenated name.
    let hits = db.search_files("my-quart", 10).expect("search hyphen prefix");
    assert_eq!(hits.len(), 1);
    assert_eq!(hits[0].id, "file-1");

    // Special characters and FTS5 operator words must never error.
    let hits = db
        .search_files("O'Brien \"final\" (v2)", 10)
        .expect("search quotes/apostrophe/parens");
    assert_eq!(hits.len(), 1);
    assert_eq!(hits[0].id, "file-2");

    assert!(db.search_files("NOT AND OR NEAR * :", 10).is_ok());
    assert!(db.search_files("--- \"\"\" *** ()", 10).expect("punctuation only").is_empty());

    // Mime type prefix search.
    let hits = db.search_files("image/pn", 10).expect("search mime type");
    assert_eq!(hits.len(), 1);
    assert_eq!(hits[0].id, "file-3");

    // Rename triggers FTS5 update.
    let mut renamed = file_c.clone();
    renamed.name = "aurora_wallpaper.png".to_string();
    renamed.updated_at += 10;
    db.upsert_file(&renamed).expect("rename file_c");
    assert!(db.search_files("sunset", 10).expect("old name removed").is_empty());
    assert_eq!(db.search_files("aurora", 10).expect("new name indexed").len(), 1);

    // Pagination and sorting.
    let paged = db
        .list_files_in_folder(Some("f-docs"), FileSortField::SizeBytes, SortOrder::Desc, 1, 0)
        .expect("list page 0");
    assert_eq!(paged.len(), 1);
    assert_eq!(paged[0].id, "file-1");

    // Delete removes row from FTS5 index.
    assert!(db.delete_file("file-1").expect("delete file_a"));
    assert!(db.search_files("quarterly", 10).expect("deleted removed from fts").is_empty());
}

#[test]
fn proxy_config_redacts_password_and_manifest_round_trips() {
    let proxy = ProxyConfig {
        host: "127.0.0.1".into(),
        port: 1080,
        username: Some("alice".into()),
        password: Some("super-secret-password".into()),
    };
    let debug = format!("{proxy:?}");
    assert!(!debug.contains("super-secret-password"));
    assert!(debug.contains("REDACTED"));

    let manifest = ChunkManifest {
        version: 1,
        original_size: 3_000_000_000,
        original_sha256: "abc".into(),
        chunk_size: 1_500_000_000,
        parts: vec![
            ChunkPart {
                index: 0,
                message_id: 101,
                size_bytes: 1_500_000_000,
                sha256: "p0".into(),
            },
            ChunkPart {
                index: 1,
                message_id: 102,
                size_bytes: 1_500_000_000,
                sha256: "p1".into(),
            },
        ],
    };
    let json = serde_json::to_string(&manifest).expect("serialize manifest");
    let decoded: ChunkManifest = serde_json::from_str(&json).expect("deserialize manifest");
    assert_eq!(decoded, manifest);
}

// -----------------------------------------------------------------------------
// 2. Crash recovery
// -----------------------------------------------------------------------------

#[test]
fn crash_recovery_resets_running_transfer_and_preserves_progress() {
    let db = Database::open_in_memory().expect("open in-memory db");

    db.enqueue_transfer(&make_transfer(
        "tx-running",
        TransferDirection::Download,
        TransferStatus::Running,
        "/tmp/a.bin",
        Some("file-1"),
        1_048_576,
        512_000,
    ))
    .expect("enqueue running");
    db.enqueue_transfer(&make_transfer(
        "tx-done",
        TransferDirection::Upload,
        TransferStatus::Completed,
        "/tmp/b.bin",
        None,
        1024,
        1024,
    ))
    .expect("enqueue done");

    let recovered = db
        .recover_interrupted_transfers()
        .expect("recover interrupted transfers");
    assert_eq!(recovered, 1);

    let running = db
        .get_transfer("tx-running")
        .expect("get recovered")
        .expect("exists");
    assert_eq!(running.status, TransferStatus::Queued);
    assert_eq!(running.transferred_bytes, 512_000);

    let done = db
        .get_transfer("tx-done")
        .expect("get done")
        .expect("exists");
    assert_eq!(done.status, TransferStatus::Completed);
}

// -----------------------------------------------------------------------------
// 3. Streaming TDV1 Vault Crypto
// -----------------------------------------------------------------------------

#[test]
fn vault_streaming_round_trip_random_access_and_tamper_detection() {
    let chunk_size: u32 = 1024;
    let salt = generate_salt();
    let key = derive_key("correct horse battery staple", &salt).expect("derive key");
    let key_again = derive_key("correct horse battery staple", &salt).expect("derive key again");
    let wrong_key = derive_key("wrong passphrase", &salt).expect("derive wrong key");
    assert_eq!(key, key_again);
    assert_ne!(key, wrong_key);

    // 3 full chunks + 1 partial chunk = 4 chunks total.
    let plaintext: Vec<u8> = (0..(chunk_size as usize * 3 + 317))
        .map(|i| (i % 251) as u8)
        .collect();

    let mut encrypted = Vec::new();
    let header = encrypt_stream(
        &mut Cursor::new(&plaintext),
        &mut encrypted,
        &key,
        salt,
        chunk_size,
    )
    .expect("encrypt multi-chunk stream");

    let mut header_bytes = [0u8; HEADER_SIZE];
    header_bytes.copy_from_slice(&encrypted[..HEADER_SIZE]);
    assert_eq!(VaultHeader::from_bytes(&header_bytes).expect("parse header"), header);

    // Full stream decrypt round-trip.
    let mut decrypted = Vec::new();
    decrypt_stream(&mut Cursor::new(&encrypted), &mut decrypted, &key).expect("decrypt stream");
    assert_eq!(decrypted, plaintext);

    // Random-access single-chunk decryption for chunk 1 (middle) and chunk 3 (final).
    let stride = chunk_size as usize + TAG_SIZE;
    let c1_start = header.encrypted_chunk_offset(1).expect("offset 1") as usize;
    let c1_plain = decrypt_chunk(&header, &key, 1, false, &encrypted[c1_start..c1_start + stride])
        .expect("decrypt middle chunk");
    assert_eq!(c1_plain, plaintext[1024..2048]);

    let c3_start = header.encrypted_chunk_offset(3).expect("offset 3") as usize;
    let c3_plain = decrypt_chunk(&header, &key, 3, true, &encrypted[c3_start..])
        .expect("decrypt final chunk");
    assert_eq!(c3_plain, plaintext[3072..]);

    // Wrong finality flag or wrong chunk index must fail authentication.
    assert!(matches!(
        decrypt_chunk(&header, &key, 1, true, &encrypted[c1_start..c1_start + stride]),
        Err(DriveError::Crypto(_))
    ));
    assert!(matches!(
        decrypt_chunk(&header, &key, 2, false, &encrypted[c1_start..c1_start + stride]),
        Err(DriveError::Crypto(_))
    ));

    // Tampered ciphertext byte must fail.
    let mut tampered = encrypted.clone();
    tampered[HEADER_SIZE + 10] ^= 0x01;
    let mut out = Vec::new();
    assert!(matches!(
        decrypt_stream(&mut Cursor::new(&tampered), &mut out, &key),
        Err(DriveError::Crypto(_))
    ));

    // Wrong key must fail.
    let mut out = Vec::new();
    assert!(matches!(
        decrypt_stream(&mut Cursor::new(&encrypted), &mut out, &wrong_key),
        Err(DriveError::Crypto(_))
    ));

    // Truncated final chunk (drop last 5 bytes) must fail.
    let mut out = Vec::new();
    assert!(matches!(
        decrypt_stream(
            &mut Cursor::new(&encrypted[..encrypted.len() - 5]),
            &mut out,
            &key
        ),
        Err(DriveError::Crypto(_))
    ));

    // Dropped entire final chunk (chunk 2 becomes EOF) must fail due to is_final AAD mismatch.
    let mut out = Vec::new();
    assert!(matches!(
        decrypt_stream(&mut Cursor::new(&encrypted[..c3_start]), &mut out, &key),
        Err(DriveError::Crypto(_))
    ));

    // Exact chunk-multiple plaintext round-trip.
    let exact: Vec<u8> = (0..(chunk_size as usize * 3))
        .map(|i| (i % 199) as u8)
        .collect();
    let mut exact_enc = Vec::new();
    encrypt_stream(
        &mut Cursor::new(&exact),
        &mut exact_enc,
        &key,
        salt,
        chunk_size,
    )
    .expect("encrypt exact multiple");
    let mut exact_dec = Vec::new();
    decrypt_stream(&mut Cursor::new(&exact_enc), &mut exact_dec, &key)
        .expect("decrypt exact multiple");
    assert_eq!(exact_dec, exact);

    // Empty plaintext round-trip + header-only truncation failure.
    let mut empty_enc = Vec::new();
    encrypt_stream(
        &mut Cursor::new(&[] as &[u8]),
        &mut empty_enc,
        &key,
        salt,
        chunk_size,
    )
    .expect("encrypt empty");
    let mut empty_dec = Vec::new();
    decrypt_stream(&mut Cursor::new(&empty_enc), &mut empty_dec, &key).expect("decrypt empty");
    assert!(empty_dec.is_empty());

    let mut out = Vec::new();
    assert!(matches!(
        decrypt_stream(&mut Cursor::new(&empty_enc[..HEADER_SIZE]), &mut out, &key),
        Err(DriveError::Crypto(_))
    ));
}

// -----------------------------------------------------------------------------
// 4. TransferScheduler concurrency bounds, resume, and FLOOD_WAIT handling
// -----------------------------------------------------------------------------

struct MockGateway {
    active_uploads: AtomicUsize,
    max_active_uploads: AtomicUsize,
    active_downloads: AtomicUsize,
    max_active_downloads: AtomicUsize,
    delay: Duration,
    payload: Vec<u8>,
    flood_wait_seconds: Option<u32>,
}

impl MockGateway {
    fn new(delay: Duration, payload: Vec<u8>, flood_wait_seconds: Option<u32>) -> Self {
        Self {
            active_uploads: AtomicUsize::new(0),
            max_active_uploads: AtomicUsize::new(0),
            active_downloads: AtomicUsize::new(0),
            max_active_downloads: AtomicUsize::new(0),
            delay,
            payload,
            flood_wait_seconds,
        }
    }
}

#[async_trait]
impl TelegramGateway for MockGateway {
    async fn upload_file(
        &self,
        task: &TransferTask,
        _source: &StorageSource,
        on_progress: ProgressCallback,
    ) -> Result<UploadedFile, DriveError> {
        let active = self.active_uploads.fetch_add(1, Ordering::SeqCst) + 1;
        self.max_active_uploads.fetch_max(active, Ordering::SeqCst);

        if let Some(seconds) = self.flood_wait_seconds {
            self.active_uploads.fetch_sub(1, Ordering::SeqCst);
            return Err(DriveError::FloodWait { seconds });
        }

        tokio::time::sleep(self.delay).await;
        on_progress(task.total_bytes);
        self.active_uploads.fetch_sub(1, Ordering::SeqCst);

        Ok(UploadedFile {
            telegram_chat_id: 1001,
            telegram_message_id: 500,
            telegram_file_unique_id: Some(format!("u-{}", task.id)),
            size_bytes: task.total_bytes,
        })
    }

    async fn download_range(
        &self,
        _chat_id: i64,
        _message_id: i64,
        offset: u64,
        limit: u64,
    ) -> Result<Vec<u8>, DriveError> {
        let active = self.active_downloads.fetch_add(1, Ordering::SeqCst) + 1;
        self.max_active_downloads.fetch_max(active, Ordering::SeqCst);

        if let Some(seconds) = self.flood_wait_seconds {
            self.active_downloads.fetch_sub(1, Ordering::SeqCst);
            return Err(DriveError::FloodWait { seconds });
        }

        tokio::time::sleep(self.delay).await;
        self.active_downloads.fetch_sub(1, Ordering::SeqCst);

        let start = offset as usize;
        let end = start.saturating_add(limit as usize).min(self.payload.len());
        if start >= self.payload.len() {
            Ok(Vec::new())
        } else {
            Ok(self.payload[start..end].to_vec())
        }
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

#[tokio::test(flavor = "multi_thread", worker_threads = 4)]
async fn scheduler_enforces_concurrency_limits_and_completes_transfers() {
    let dir = make_temp_dir("scheduler");
    let db = Database::open_in_memory().expect("open in-memory db");
    let payload = b"0123456789".to_vec();
    db.upsert_file(&make_file(
        "file-dl",
        None,
        "sample.bin",
        "application/octet-stream",
        payload.len() as u64,
    ))
    .expect("insert file");

    let gateway = Arc::new(MockGateway::new(
        Duration::from_millis(60),
        payload.clone(),
        None,
    ));
    let scheduler = Arc::new(TransferScheduler::new(
        db.clone(),
        gateway.clone(),
        SchedulerConfig {
            max_concurrent_uploads: 2,
            max_concurrent_downloads: 3,
            download_chunk_size: 5,
            poll_interval: Duration::from_millis(50),
            max_flood_wait_retries: 4,
        },
    ));
    let mut rx = scheduler.subscribe();

    for i in 0..5 {
        scheduler
            .enqueue(&make_transfer(
                &format!("up-{i}"),
                TransferDirection::Upload,
                TransferStatus::Queued,
                "",
                None,
                100,
                0,
            ))
            .expect("enqueue upload");
    }

    for i in 0..6 {
        let dest = dir.join(format!("dl-{i}.bin"));
        scheduler
            .enqueue(&make_transfer(
                &format!("dl-{i}"),
                TransferDirection::Download,
                TransferStatus::Queued,
                dest.to_str().expect("utf8 path"),
                Some("file-dl"),
                payload.len() as u64,
                0,
            ))
            .expect("enqueue download");
    }

    let (shutdown_tx, shutdown_rx) = watch::channel(false);
    let runner = Arc::clone(&scheduler);
    let loop_handle = tokio::spawn(async move {
        runner.run_until_shutdown(shutdown_rx).await;
    });

    tokio::time::timeout(Duration::from_secs(10), async {
        loop {
            let all_done = db
                .list_transfers()
                .expect("list transfers")
                .iter()
                .all(|t| t.status == TransferStatus::Completed);
            if all_done {
                break;
            }
            tokio::time::sleep(Duration::from_millis(25)).await;
        }
    })
    .await
    .expect("all transfers should complete before timeout");

    let _ = shutdown_tx.send(true);
    loop_handle.await.expect("scheduler loop exit cleanly");

    assert!(gateway.max_active_uploads.load(Ordering::SeqCst) <= 2);
    assert!(gateway.max_active_downloads.load(Ordering::SeqCst) <= 3);
    assert_eq!(gateway.max_active_uploads.load(Ordering::SeqCst), 2);
    assert_eq!(gateway.max_active_downloads.load(Ordering::SeqCst), 3);

    for i in 0..6 {
        let data = std::fs::read(dir.join(format!("dl-{i}.bin"))).expect("read downloaded file");
        assert_eq!(data, payload);
    }

    let mut saw_completed = false;
    while let Ok(evt) = rx.try_recv() {
        if matches!(
            evt,
            TransferEvent::StatusChanged {
                status: TransferStatus::Completed,
                ..
            }
        ) {
            saw_completed = true;
        }
    }
    assert!(saw_completed);

    let _ = std::fs::remove_dir_all(&dir);
}

#[tokio::test(flavor = "multi_thread", worker_threads = 2)]
async fn scheduler_resumes_partial_download_from_saved_offset() {
    let dir = make_temp_dir("resume");
    let db = Database::open_in_memory().expect("open in-memory db");
    let payload = b"helloWORLD".to_vec();
    db.upsert_file(&make_file(
        "file-resume",
        None,
        "resume.bin",
        "application/octet-stream",
        payload.len() as u64,
    ))
    .expect("insert file");

    let dest = dir.join("partial.bin");
    std::fs::write(&dest, &payload[..5]).expect("seed partial file");

    let gateway = Arc::new(MockGateway::new(Duration::from_millis(5), payload.clone(), None));
    let scheduler = TransferScheduler::new(db.clone(), gateway, SchedulerConfig::default());
    scheduler
        .enqueue(&make_transfer(
            "dl-resume",
            TransferDirection::Download,
            TransferStatus::Queued,
            dest.to_str().expect("utf8 path"),
            Some("file-resume"),
            payload.len() as u64,
            5,
        ))
        .expect("enqueue resume download");

    let handles = scheduler.dispatch_available().expect("dispatch");
    assert_eq!(handles.len(), 1);
    for h in handles {
        h.await.expect("task finish");
    }

    assert_eq!(std::fs::read(&dest).expect("read resumed file"), payload);
    let task = db
        .get_transfer("dl-resume")
        .expect("get task")
        .expect("task exists");
    assert_eq!(task.status, TransferStatus::Completed);
    assert_eq!(task.transferred_bytes, payload.len() as u64);

    let _ = std::fs::remove_dir_all(&dir);
}

#[tokio::test(flavor = "multi_thread", worker_threads = 2)]
async fn scheduler_marks_flood_wait_as_rate_limited_with_backoff() {
    let db = Database::open_in_memory().expect("open in-memory db");
    let gateway = Arc::new(MockGateway::new(Duration::ZERO, Vec::new(), Some(42)));
    let scheduler = TransferScheduler::new(db.clone(), gateway, SchedulerConfig::default());
    let mut rx = scheduler.subscribe();

    let before = current_timestamp_secs();
    scheduler
        .enqueue(&make_transfer(
            "up-flood",
            TransferDirection::Upload,
            TransferStatus::Queued,
            "",
            None,
            1024,
            0,
        ))
        .expect("enqueue upload");

    let handles = scheduler.dispatch_available().expect("dispatch flood task");
    assert_eq!(handles.len(), 1);
    for h in handles {
        h.await.expect("join flood task");
    }

    let task = db
        .get_transfer("up-flood")
        .expect("get task")
        .expect("task exists");
    assert_eq!(task.status, TransferStatus::RateLimited);
    assert_eq!(task.retry_count, 1);
    let retry_at = task.next_retry_at.expect("next_retry_at set");
    assert!(retry_at >= before + 42);
    assert!(task.last_error.as_deref().unwrap_or("").contains("42"));

    // Must not immediately re-dispatch while backoff window is active.
    assert!(scheduler
        .dispatch_available()
        .expect("re-dispatch check")
        .is_empty());

    let mut saw_rate_limited = false;
    while let Ok(evt) = rx.try_recv() {
        if matches!(
            evt,
            TransferEvent::StatusChanged {
                status: TransferStatus::RateLimited,
                next_retry_at: Some(_),
                ..
            }
        ) {
            saw_rate_limited = true;
        }
    }
    assert!(saw_rate_limited);
}
