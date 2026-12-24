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
