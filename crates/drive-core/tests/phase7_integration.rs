use drive_core::{
    current_timestamp_secs, Database, FileNode, FileSortField, SortOrder, TransferDirection,
    TransferStatus, TransferTask,
};
use uuid::Uuid;

fn make_file(name: &str, is_encrypted: bool, msg_id: i64) -> FileNode {
    let now = current_timestamp_secs();
    FileNode {
        id: Uuid::new_v4().to_string(),
        folder_id: None,
        name: name.to_string(),
        mime_type: if is_encrypted {
            "application/octet-stream".to_string()
        } else {
            "image/heic".to_string()
        },
        size_bytes: 1024,
        sha256: None,
        telegram_chat_id: 0,
        telegram_message_id: msg_id,
        telegram_file_unique_id: Some(format!("uniq-{msg_id}")),
        is_encrypted,
        encrypted_size_bytes: if is_encrypted { Some(1088) } else { None },
        manifest_json: None,
        created_at: now,
        updated_at: now,
    }
}

fn make_upload_task(file_name: &str) -> TransferTask {
    let now = current_timestamp_secs();
    TransferTask {
        id: Uuid::new_v4().to_string(),
        file_id: None,
        direction: TransferDirection::Upload,
        status: TransferStatus::Queued,
        local_path: format!("/tmp/{file_name}"),
        target_folder_id: None,
        file_name: file_name.to_string(),
        total_bytes: 2 * 1024 * 1024,
        transferred_bytes: 0,
        priority: 0,
        retry_count: 0,
        next_retry_at: None,
        last_error: None,
        encrypt_vault: false,
        created_at: now,
        updated_at: now,
    }
}

#[test]
fn db_v3_upload_resume_state_roundtrip_and_clear() {
    let db = Database::open_in_memory().expect("open in-memory db");
    let task = make_upload_task("big_video.mp4");
    db.enqueue_transfer(&task).expect("enqueue transfer");

    assert_eq!(
        db.get_upload_resume_state(&task.id).expect("initial state"),
        None
    );

    db.save_upload_resume_state(&task.id, 987_654_321, &[0, 1, 3], 2, 1_572_864)
        .expect("save resume state");

    let loaded = db
        .get_upload_resume_state(&task.id)
        .expect("get resume state")
        .expect("expected saved state");
    assert_eq!(loaded, (987_654_321, vec![0, 1, 3], 2));

    let fetched_task = db
        .get_transfer(&task.id)
        .expect("get transfer")
        .expect("task exists");
    assert_eq!(fetched_task.transferred_bytes, 1_572_864);

    db.clear_upload_resume_state(&task.id)
        .expect("clear resume state");
    assert_eq!(
        db.get_upload_resume_state(&task.id).expect("cleared state"),
        None
    );
}

#[test]
fn regular_drive_list_and_search_hide_encrypted_vault_files() {
    let db = Database::open_in_memory().expect("open in-memory db");
    let visible = make_file("holiday_photo.heic", false, 101);
    let vault_secret = make_file("holiday_secret.tdv1", true, 102);

    db.upsert_file(&visible).expect("upsert visible file");
    db.upsert_file(&vault_secret).expect("upsert vault file");

    let listed = db
        .list_files_in_folder(None, FileSortField::CreatedAt, SortOrder::Desc, 50, 0)
        .expect("list root folder files");
    assert_eq!(listed.len(), 1);
    assert_eq!(listed[0].name, "holiday_photo.heic");
    assert!(!listed[0].is_encrypted);

    let searched = db.search_files("holiday", 50).expect("search files");
    assert_eq!(searched.len(), 1);
    assert_eq!(searched[0].name, "holiday_photo.heic");
    assert!(!searched[0].is_encrypted);
}

#[test]
fn move_file_moves_nested_root_and_rejects_missing_folder() {
    use drive_core::{DriveError, FolderNode, StorageSource};

    let db = Database::open_in_memory().expect("open in-memory db");
    let now = current_timestamp_secs();

    let work = FolderNode {
        id: Uuid::new_v4().to_string(),
        parent_id: None,
        name: "Work".to_string(),
        source: StorageSource::SavedMessages,
        created_at: now,
        updated_at: now,
    };
    let invoices = FolderNode {
        id: Uuid::new_v4().to_string(),
        parent_id: Some(work.id.clone()),
        name: "Invoices".to_string(),
        source: StorageSource::SavedMessages,
        created_at: now,
        updated_at: now,
    };
    db.upsert_folder(&work).expect("upsert work");
    db.upsert_folder(&invoices).expect("upsert invoices");

    let all = db.list_all_folders().expect("list all folders");
    assert_eq!(all.len(), 2);

    let file = make_file("receipt.heic", false, 201);
    db.upsert_file(&file).expect("upsert file");

    let moved_nested = db
        .move_file(&file.id, Some(&invoices.id))
        .expect("move to nested folder");
    assert_eq!(moved_nested.folder_id.as_deref(), Some(invoices.id.as_str()));

    let root_files = db
        .list_files_in_folder(None, FileSortField::CreatedAt, SortOrder::Desc, 50, 0)
        .expect("list root files");
    assert!(root_files.is_empty());

    let invoice_files = db
        .list_files_in_folder(
            Some(&invoices.id),
            FileSortField::CreatedAt,
            SortOrder::Desc,
            50,
            0,
        )
        .expect("list invoice files");
    assert_eq!(invoice_files.len(), 1);
    assert_eq!(invoice_files[0].id, file.id);

    let moved_root = db.move_file(&file.id, None).expect("move back to root");
    assert_eq!(moved_root.folder_id, None);

    let missing_err = db
        .move_file(&file.id, Some("does-not-exist"))
        .expect_err("reject missing folder");
    assert!(matches!(missing_err, DriveError::NotFound(_)));
}

#[test]
fn update_caption_virtual_path_preserves_vault_metadata_and_user_text() {
    use drive_core::{
        decode_vault_caption, decode_virtual_path_caption, encode_vault_caption,
        update_caption_virtual_path, VaultCaptionMeta,
    };

    let meta = VaultCaptionMeta {
        original_size: 4096,
        mime_type: "image/heic".to_string(),
        original_name: "passport.heic".to_string(),
    };
    let original = encode_vault_caption(Some("Keep safe"), Some("/Personal"), &meta);

    let moved = update_caption_virtual_path(Some(&original), Some("/Work/Travel"))
        .expect("updated caption");
    let (new_path, remainder) = decode_virtual_path_caption(&moved);
    assert_eq!(new_path.as_deref(), Some("/Work/Travel"));
    assert!(remainder.contains("Keep safe"));
    assert_eq!(decode_vault_caption(&moved), Some(meta.clone()));

    let to_root =
        update_caption_virtual_path(Some(&moved), None).expect("root caption keeps vault tag");
    let (root_path, _) = decode_virtual_path_caption(&to_root);
    assert_eq!(root_path, None);
    assert_eq!(decode_vault_caption(&to_root), Some(meta));
}
