use std::collections::HashMap;
use std::path::PathBuf;
use std::sync::atomic::{AtomicI64, Ordering};
use std::sync::{Arc, Mutex};

use async_trait::async_trait;
use drive_core::{
    decode_virtual_path_caption, encode_virtual_path_caption, fetch_aligned_range,
    map_rpc_error, map_rpc_message, plan_aligned_requests, AppCredentials, ChunkSplitter,
    ClientConfig, Database, DriveError, ProgressCallback, ProxyConfig, RemoteFileEntry,
    StorageSource, SyncEngine, TelegramGateway, TransferTask, UploadedFile,
    MTPROTO_MAX_CHUNK_SIZE, MTPROTO_OFFSET_ALIGNMENT,
};
use grammers_mtsender::RpcError;
use sha2::{Digest, Sha256};
use uuid::Uuid;

fn make_temp_dir(label: &str) -> PathBuf {
    let dir = std::env::temp_dir().join(format!("drive-core-p2-{label}-{}", Uuid::new_v4()));
    std::fs::create_dir_all(&dir).expect("create temp dir");
    dir
}

fn sha256_hex(bytes: &[u8]) -> String {
    let digest = Sha256::digest(bytes);
    const HEX: &[u8; 16] = b"0123456789abcdef";
    let mut out = String::with_capacity(digest.len() * 2);
    for b in digest {
        out.push(HEX[(b >> 4) as usize] as char);
        out.push(HEX[(b & 0x0f) as usize] as char);
    }
    out
}

// -----------------------------------------------------------------------------
// 1. AppCredentials & ClientConfig
// -----------------------------------------------------------------------------

#[test]
fn credentials_resolve_prefers_override_and_validates() {
    let override_creds = AppCredentials {
        api_id: 111,
        api_hash: "override-hash".into(),
    };
    let env_creds = AppCredentials {
        api_id: 222,
        api_hash: "env-hash".into(),
    };

    // Debug must never leak api_hash.
    let dbg = format!("{override_creds:?}");
    assert!(!dbg.contains("override-hash"));
    assert!(dbg.contains("REDACTED"));

    let resolved = AppCredentials::resolve_with_fallback(
        Some(override_creds.clone()),
        Some(env_creds.clone()),
    )
    .expect("override wins");
    assert_eq!(resolved, override_creds);

    let fallback = AppCredentials::resolve_with_fallback(None, Some(env_creds.clone()))
        .expect("fallback to build env");
    assert_eq!(fallback, env_creds);

    let missing = AppCredentials::resolve_with_fallback(None, None)
        .expect_err("missing credentials must fail");
    assert!(matches!(missing, DriveError::InvalidInput(_)));

    let bad_id = AppCredentials::resolve_with_fallback(
        Some(AppCredentials {
            api_id: 0,
            api_hash: "abc".into(),
        }),
        None,
    )
    .expect_err("non-positive api_id must fail");
    assert!(matches!(bad_id, DriveError::InvalidInput(_)));

    let bad_cfg = ClientConfig {
        credentials: env_creds,
        session_path: PathBuf::from("/tmp/test.session"),
        proxy: Some(ProxyConfig {
            host: "socks5://bad-host".into(),
            port: 1080,
            username: None,
            password: None,
        }),
        device_model: "Test".into(),
        app_version: "0.1.0".into(),
    };
    assert!(matches!(bad_cfg.validate(), Err(DriveError::InvalidInput(_))));
}

// -----------------------------------------------------------------------------
// 2. Telegram RPC error mapping
// -----------------------------------------------------------------------------

#[test]
fn rpc_error_mapping_handles_flood_wait_auth_and_not_found() {
    let normalized = RpcError {
        code: 420,
        name: "FLOOD_WAIT".into(),
        value: Some(42),
        caused_by: None,
    };
    assert_eq!(map_rpc_error(&normalized), DriveError::FloodWait { seconds: 42 });

    let raw_flood = RpcError {
        code: 420,
        name: "FLOOD_WAIT_42".into(),
        value: None,
        caused_by: None,
    };
    assert_eq!(map_rpc_error(&raw_flood), DriveError::FloodWait { seconds: 42 });

    assert_eq!(
        map_rpc_message(420, "FLOOD_PREMIUM_WAIT_15"),
        DriveError::FloodWait { seconds: 15 }
    );
    assert_eq!(
        map_rpc_message(401, "AUTH_KEY_UNREGISTERED"),
        DriveError::AuthRequired
    );
    assert_eq!(
        map_rpc_message(400, "SESSION_REVOKED"),
        DriveError::AuthRequired
    );
    assert!(matches!(
        map_rpc_message(400, "MESSAGE_ID_INVALID"),
        DriveError::NotFound(_)
    ));
    assert!(matches!(
        map_rpc_message(400, "PHONE_CODE_INVALID"),
        DriveError::InvalidInput(_)
    ));
}

// -----------------------------------------------------------------------------
// 3. MTProto 4 KiB-aligned byte-range math & slicing
// -----------------------------------------------------------------------------

#[tokio::test]
async fn mtproto_range_alignment_and_slicing_are_exact() {
    // Reject unaligned max_chunk_size.
    assert!(matches!(
        plan_aligned_requests(0, 100, 5000),
        Err(DriveError::InvalidInput(_))
    ));

    // Build deterministic 1.5 MiB synthetic remote file.
    let total_size = 1_500_000usize;
    let file_data: Vec<u8> = (0..total_size).map(|i| ((i * 31 + 17) % 256) as u8).collect();

    let cases: &[(u64, u64)] = &[
        (0, 0),
        (17, 123),                  // smaller than 4 KiB
        (4095, 10),                 // straddles 4 KiB boundary
        (524_280, 32),              // straddles 512 KiB boundary
        (100, 1_200_000),           // spans multiple 512 KiB chunks with unaligned start & end
        (1_499_500, 2_000),         // hits EOF mid-request
        (1_600_000, 4_096),         // starts past EOF
    ];

    for &(offset, limit) in cases {
        let plan = plan_aligned_requests(offset, limit, MTPROTO_MAX_CHUNK_SIZE)
            .expect("plan aligned requests");
        for req in &plan {
            assert_eq!(req.offset % MTPROTO_OFFSET_ALIGNMENT, 0);
            assert_eq!(req.limit % MTPROTO_OFFSET_ALIGNMENT, 0);
            assert!(req.limit >= MTPROTO_OFFSET_ALIGNMENT);
            assert!(req.limit <= MTPROTO_MAX_CHUNK_SIZE);
        }

        let got = fetch_aligned_range(offset, limit, MTPROTO_MAX_CHUNK_SIZE, |off, lim| {
            let start = (off as usize).min(file_data.len());
            let end = start.saturating_add(lim as usize).min(file_data.len());
            let slice = file_data[start..end].to_vec();
            async move { Ok(slice) }
        })
        .await
        .expect("fetch aligned range");

        let expected_start = (offset as usize).min(file_data.len());
        let expected_end = expected_start
            .saturating_add(limit as usize)
            .min(file_data.len());
        assert_eq!(got, &file_data[expected_start..expected_end]);
    }
}

// -----------------------------------------------------------------------------
// 4. Virtual path caption encoder/decoder
// -----------------------------------------------------------------------------

#[test]
fn virtual_path_caption_codec_round_trips_unicode_spaces_and_plain_text() {
    let encoded = encode_virtual_path_caption(Some("Q4 invoice"), "/Work/Invoices");
    assert_eq!(encoded, "Q4 invoice\n[td:path=/Work/Invoices]");
    assert_eq!(
        decode_virtual_path_caption(&encoded),
        (Some("/Work/Invoices".into()), "Q4 invoice".into())
    );

    let spaces = encode_virtual_path_caption(None, "Work//2026 Reports/Final/");
    assert_eq!(
        decode_virtual_path_caption(&spaces),
        (Some("/Work/2026 Reports/Final".into()), "".into())
    );

    let persian = encode_virtual_path_caption(Some("فاکتور دی"), "/کارها/فاکتور ۱۴۰۴");
    assert_eq!(
        decode_virtual_path_caption(&persian),
        (Some("/کارها/فاکتور ۱۴۰۴".into()), "فاکتور دی".into())
    );

    let brackets = encode_virtual_path_caption(None, "/Docs/Project [v2]/Notes");
    assert_eq!(
        decode_virtual_path_caption(&brackets),
        (Some("/Docs/Project [v2]/Notes".into()), "".into())
    );

    // Plain user captions without tags must be untouched.
    assert_eq!(
        decode_virtual_path_caption("Just a note [with brackets]"),
        (None, "Just a note [with brackets]".into())
    );

    // Root path collapses cleanly.
    let root = encode_virtual_path_caption(Some("Root note"), "/");
    assert_eq!(root, "Root note");
    assert_eq!(decode_virtual_path_caption("[td:path=/]"), (None, "".into()));
}

// -----------------------------------------------------------------------------
// 5 & 6. MockGateway for ChunkSplitter & SyncEngine
// -----------------------------------------------------------------------------

#[derive(Default)]
struct InMemoryGateway {
    next_msg_id: AtomicI64,
    blobs: Mutex<HashMap<i64, Vec<u8>>>,
    remote_files: Mutex<Vec<RemoteFileEntry>>,
}

#[async_trait]
impl TelegramGateway for InMemoryGateway {
    async fn upload_file(
        &self,
        task: &TransferTask,
        _source: &StorageSource,
        on_progress: ProgressCallback,
    ) -> Result<UploadedFile, DriveError> {
        let bytes = tokio::fs::read(&task.local_path).await?;
        let msg_id = self.next_msg_id.fetch_add(1, Ordering::SeqCst) + 1;
        self.blobs.lock().expect("lock blobs").insert(msg_id, bytes.clone());
        on_progress(bytes.len() as u64);
        Ok(UploadedFile {
            telegram_chat_id: 0,
            telegram_message_id: msg_id,
            telegram_file_unique_id: Some(format!("doc-{msg_id}")),
            size_bytes: bytes.len() as u64,
        })
    }

    async fn download_range(
        &self,
        _chat_id: i64,
        message_id: i64,
        offset: u64,
        limit: u64,
    ) -> Result<Vec<u8>, DriveError> {
        let blobs = self.blobs.lock().expect("lock blobs");
        let data = blobs
            .get(&message_id)
            .ok_or_else(|| DriveError::NotFound(format!("missing message {message_id}")))?;
        let start = (offset as usize).min(data.len());
        let end = start.saturating_add(limit as usize).min(data.len());
        Ok(data[start..end].to_vec())
    }

    async fn list_remote_files(
        &self,
        _source: &StorageSource,
        limit: usize,
        offset_message_id: Option<i64>,
    ) -> Result<Vec<RemoteFileEntry>, DriveError> {
        let mut items = self.remote_files.lock().expect("lock remote").clone();
        items.sort_by(|a, b| b.telegram_message_id.cmp(&a.telegram_message_id));
        if let Some(oid) = offset_message_id {
            items.retain(|e| e.telegram_message_id < oid);
        }
        items.truncate(limit);
        Ok(items)
    }

    async fn delete_message(&self, _chat_id: i64, message_id: i64) -> Result<(), DriveError> {
        self.blobs.lock().expect("lock blobs").remove(&message_id);
        Ok(())
    }
}

#[tokio::test(flavor = "multi_thread", worker_threads = 2)]
async fn chunk_splitter_round_trips_and_rejects_corrupted_part() {
    let dir = make_temp_dir("splitter");
    let src = dir.join("large.bin");
    let tmp_dir = dir.join("parts");
    let dest = dir.join("reassembled.bin");

    let original: Vec<u8> = (0..(100 * 1024))
        .map(|i| ((i * 13 + 7) % 251) as u8)
        .collect();
    std::fs::write(&src, &original).expect("write source file");

    let gateway = InMemoryGateway::default();
    let manifest = ChunkSplitter::split_and_upload(
        &src,
        "large.bin",
        32 * 1024,
        &gateway,
        &StorageSource::SavedMessages,
        &tmp_dir,
        None,
    )
    .await
    .expect("split and upload");

    assert_eq!(manifest.version, 1);
    assert_eq!(manifest.original_size, original.len() as u64);
    assert_eq!(manifest.original_sha256, sha256_hex(&original));
    assert_eq!(manifest.parts.len(), 4);
    assert_eq!(manifest.parts[0].size_bytes, 32 * 1024);
    assert_eq!(manifest.parts[1].size_bytes, 32 * 1024);
    assert_eq!(manifest.parts[2].size_bytes, 32 * 1024);
    assert_eq!(manifest.parts[3].size_bytes, 4 * 1024);

    // Temp part files must be cleaned up immediately after upload.
    assert!(std::fs::read_dir(&tmp_dir)
        .expect("read tmp dir")
        .next()
        .is_none());

    ChunkSplitter::download_and_reassemble(&manifest, 0, &dest, 16 * 1024, &gateway, None)
        .await
        .expect("download and reassemble");

    let reassembled = std::fs::read(&dest).expect("read reassembled file");
    assert_eq!(reassembled, original);
    assert_eq!(sha256_hex(&reassembled), manifest.original_sha256);

    // Corrupt a single byte in part 2 and verify rejection without writing final destination.
    {
        let mut blobs = gateway.blobs.lock().expect("lock blobs");
        let part2 = blobs
            .get_mut(&manifest.parts[2].message_id)
            .expect("part 2 blob");
        part2[128] ^= 0xFF;
    }

    let corrupt_dest = dir.join("corrupt.bin");
    let err = ChunkSplitter::download_and_reassemble(
        &manifest,
        0,
        &corrupt_dest,
        16 * 1024,
        &gateway,
        None,
    )
    .await
    .expect_err("corrupted part must fail verification");
    assert!(matches!(err, DriveError::Crypto(_)));
    assert!(!corrupt_dest.exists());

    let _ = std::fs::remove_dir_all(&dir);
}

#[tokio::test(flavor = "multi_thread", worker_threads = 2)]
async fn sync_engine_reconciles_virtual_folders_fts5_and_stale_entries() {
    let db = Database::open_in_memory().expect("open in-memory db");
    let gateway = InMemoryGateway::default();

    *gateway.remote_files.lock().expect("lock remote") = vec![
        RemoteFileEntry {
            telegram_chat_id: 0,
            telegram_message_id: 30,
            telegram_file_unique_id: Some("u-30".into()),
            name: "invoice_2026_01.pdf".into(),
            mime_type: "application/pdf".into(),
            size_bytes: 2048,
            caption: Some(encode_virtual_path_caption(
                Some("Client A"),
                "/Work/Invoices",
            )),
            created_at: 1_700_000_030,
        },
        RemoteFileEntry {
            telegram_chat_id: 0,
            telegram_message_id: 20,
            telegram_file_unique_id: Some("u-20".into()),
            name: "receipt.png".into(),
            mime_type: "image/png".into(),
            size_bytes: 1024,
            caption: Some(encode_virtual_path_caption(None, "/اسناد/مالی")),
            created_at: 1_700_000_020,
        },
        RemoteFileEntry {
            telegram_chat_id: 0,
            telegram_message_id: 10,
            telegram_file_unique_id: Some("u-10".into()),
            name: "notes.txt".into(),
            mime_type: "text/plain".into(),
            size_bytes: 256,
            caption: Some("Plain message without folder tag".into()),
            created_at: 1_700_000_010,
        },
    ];

    // Page size 2 forces pagination across two requests.
    let report = SyncEngine::sync_source(&db, &gateway, &StorageSource::SavedMessages, 2)
        .await
        .expect("initial sync");
    assert_eq!(report.added_or_updated, 3);
    assert_eq!(report.folders_created, 4); // Work, Invoices, اسناد, مالی
    assert_eq!(report.removed_stale, 0);

    // FTS5 finds synced files immediately.
    let invoice_hits = db.search_files("invoice", 10).expect("fts search invoice");
    assert_eq!(invoice_hits.len(), 1);
    let folder_id = invoice_hits[0]
        .folder_id
        .as_deref()
        .expect("invoice placed in virtual folder");
    let breadcrumbs = db
        .resolve_folder_path(folder_id)
        .expect("resolve invoice path");
    let names: Vec<&str> = breadcrumbs.iter().map(|f| f.name.as_str()).collect();
    assert_eq!(names, vec!["Work", "Invoices"]);

    // Plain message stays at root.
    let notes = db
        .find_file_by_telegram_ref(0, 10)
        .expect("find notes")
        .expect("notes exists");
    assert!(notes.folder_id.is_none());

    // Simulate remote deletion of message 20 and re-sync: zero duplicate folders, 1 stale removed.
    gateway
        .remote_files
        .lock()
        .expect("lock remote")
        .retain(|e| e.telegram_message_id != 20);
    let report2 = SyncEngine::sync_source(&db, &gateway, &StorageSource::SavedMessages, 2)
        .await
        .expect("second sync");
    assert_eq!(report2.added_or_updated, 2);
    assert_eq!(report2.folders_created, 0);
    assert_eq!(report2.removed_stale, 1);
    assert!(db
        .search_files("receipt", 10)
        .expect("deleted file gone from fts")
        .is_empty());
}
