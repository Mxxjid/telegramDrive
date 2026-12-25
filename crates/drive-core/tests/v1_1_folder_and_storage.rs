use drive_core::{
    current_timestamp_secs, Database, DriveError, FileNode, FolderDeleteSummary, FolderNode,
    StorageSource,
};
use uuid::Uuid;

fn make_folder(parent_id: Option<&str>, name: &str) -> FolderNode {
    let now = current_timestamp_secs();
    FolderNode {
        id: Uuid::new_v4().to_string(),
        parent_id: parent_id.map(str::to_string),
        name: name.to_string(),
        source: StorageSource::SavedMessages,
        created_at: now,
        updated_at: now,
    }
}

fn make_file(
    folder_id: Option<&str>,
    name: &str,
    mime_type: &str,
    size_bytes: u64,
    is_encrypted: bool,
    msg_id: i64,
) -> FileNode {
    let now = current_timestamp_secs();
    FileNode {
        id: Uuid::new_v4().to_string(),
        folder_id: folder_id.map(str::to_string),
        name: name.to_string(),
        mime_type: mime_type.to_string(),
        size_bytes,
        telegram_chat_id: 0,
        telegram_message_id: msg_id,
        telegram_file_unique_id: Some(format!("u-{msg_id}")),
        sha256: None,
        is_encrypted,
        encrypted_size_bytes: is_encrypted.then_some(size_bytes + 64),
        manifest_json: None,
        created_at: now,
        updated_at: now,
    }
}

#[test]
fn rename_folder_validates_and_rejects_invalid_or_duplicate_names() {
    let db = Database::open_in_memory().expect("open in-memory db");
    let work = make_folder(None, "Work");
    let personal = make_folder(None, "Personal");
    db.upsert_folder(&work).expect("upsert work");
    db.upsert_folder(&personal).expect("upsert personal");

    // Valid trimmed rename
    let renamed = db
        .rename_folder(&work.id, "  Projects  ")
        .expect("valid rename");
    assert_eq!(renamed.name, "Projects");

    // Case-only self rename allowed
    let recased = db
        .rename_folder(&work.id, "projects")
        .expect("case-only rename");
    assert_eq!(recased.name, "projects");

    // Empty / slash / dot-dot rejected
    assert!(matches!(
        db.rename_folder(&work.id, "   "),
        Err(DriveError::InvalidInput(_))
    ));
    assert!(matches!(
        db.rename_folder(&work.id, "a/b"),
        Err(DriveError::InvalidInput(_))
    ));
    assert!(matches!(
        db.rename_folder(&work.id, ".."),
        Err(DriveError::InvalidInput(_))
    ));
    assert!(matches!(
        db.rename_folder(&work.id, "foo..bar"),
        Err(DriveError::InvalidInput(_))
    ));

    // Duplicate sibling name (case-insensitive) rejected
    assert!(matches!(
        db.rename_folder(&work.id, "personal"),
        Err(DriveError::InvalidInput(_))
    ));

    // Missing folder rejected
    assert!(matches!(
        db.rename_folder("missing-id", "Valid"),
        Err(DriveError::NotFound(_))
    ));
}

#[test]
fn move_folder_handles_nested_root_and_rejects_cycles() {
    let db = Database::open_in_memory().expect("open in-memory db");
    let root_a = make_folder(None, "A");
    let child_b = make_folder(Some(&root_a.id), "B");
    let grand_c = make_folder(Some(&child_b.id), "C");
    let root_other = make_folder(None, "Other");
    let dup_child = make_folder(Some(&root_other.id), "B");

    for f in [&root_a, &child_b, &grand_c, &root_other, &dup_child] {
        db.upsert_folder(f).expect("upsert folder");
    }

    // Strict cycle rejection: cannot move into self
    assert!(matches!(
        db.move_folder(&root_a.id, Some(&root_a.id)),
        Err(DriveError::InvalidInput(_))
    ));

    // Strict cycle rejection: cannot move into child or grandchild
    assert!(matches!(
        db.move_folder(&root_a.id, Some(&child_b.id)),
        Err(DriveError::InvalidInput(_))
    ));
    assert!(matches!(
        db.move_folder(&root_a.id, Some(&grand_c.id)),
        Err(DriveError::InvalidInput(_))
    ));

    // Duplicate sibling name rejection in target parent
    assert!(matches!(
        db.move_folder(&child_b.id, Some(&root_other.id)),
        Err(DriveError::InvalidInput(_))
    ));

    // Valid move to root
    let moved_root = db
        .move_folder(&grand_c.id, None)
        .expect("move grandchild to root");
    assert_eq!(moved_root.parent_id, None);

    // Valid move to nested folder
    let moved_nested = db
        .move_folder(&grand_c.id, Some(&root_other.id))
        .expect("move into Other");
    assert_eq!(moved_nested.parent_id.as_deref(), Some(root_other.id.as_str()));

    // Missing destination rejected
    assert!(matches!(
        db.move_folder(&grand_c.id, Some("does-not-exist")),
        Err(DriveError::NotFound(_))
    ));
}

#[test]
fn delete_folder_recursive_removes_subtree_and_returns_exact_counts() {
    let db = Database::open_in_memory().expect("open in-memory db");
    let work = make_folder(None, "Work");
    let sub1 = make_folder(Some(&work.id), "Reports");
    let sub2 = make_folder(Some(&sub1.id), "2026");
    let keep = make_folder(None, "Personal");

    for f in [&work, &sub1, &sub2, &keep] {
        db.upsert_folder(f).expect("upsert folder");
    }

    let f1 = make_file(Some(&work.id), "budget.xlsx", "application/vnd.ms-excel", 100, false, 1);
    let f2 = make_file(Some(&sub1.id), "q1_report.pdf", "application/pdf", 200, false, 2);
    let f3 = make_file(Some(&sub2.id), "q2_report.pdf", "application/pdf", 300, false, 3);
    let f_keep = make_file(Some(&keep.id), "vacation.jpg", "image/jpeg", 400, false, 4);

    for file in [&f1, &f2, &f3, &f_keep] {
        db.upsert_file(file).expect("upsert file");
    }

    let stats = db.folder_stats(&work.id).expect("folder stats");
    assert_eq!(
        stats,
        FolderDeleteSummary {
            deleted_folders: 3,
            deleted_files: 3,
        }
    );

    let summary = db
        .delete_folder_recursive(&work.id)
        .expect("recursive delete");
    assert_eq!(summary, stats);

    // Work subtree & its files + FTS5 entries are completely gone
    assert_eq!(db.get_folder(&work.id).expect("check work"), None);
    assert_eq!(db.get_folder(&sub1.id).expect("check sub1"), None);
    assert_eq!(db.get_folder(&sub2.id).expect("check sub2"), None);
    assert_eq!(db.count_files().expect("remaining files"), 1);
    assert!(db.search_files("report", 20).expect("fts after delete").is_empty());

    // Sibling folder remains completely intact
    assert!(db.get_folder(&keep.id).expect("keep folder").is_some());
    assert!(db.get_file(&f_keep.id).expect("keep file").is_some());
}

#[test]
fn storage_breakdown_aggregates_all_categories_and_isolates_vault() {
    let db = Database::open_in_memory().expect("open in-memory db");

    db.upsert_file(&make_file(None, "photo.heic", "image/heic", 1000, false, 10))
        .unwrap();
    db.upsert_file(&make_file(None, "clip.mp4", "video/mp4", 2000, false, 11))
        .unwrap();
    db.upsert_file(&make_file(None, "spec.pdf", "application/pdf", 3000, false, 12))
        .unwrap();
    db.upsert_file(&make_file(None, "song.flac", "audio/flac", 4000, false, 13))
        .unwrap();
    db.upsert_file(&make_file(None, "secret.mp4", "video/mp4", 5000, true, 14))
        .unwrap();
    db.upsert_file(&make_file(None, "app.apk", "application/vnd.android.package-archive", 6000, false, 15))
        .unwrap();

    let stats = db.storage_breakdown().expect("storage breakdown");
    assert_eq!(stats.total_files, 6);
    assert_eq!(stats.total_bytes, 21_000);
    assert_eq!(stats.photos_bytes, 1_000);
    assert_eq!(stats.videos_bytes, 2_000);
    assert_eq!(stats.docs_bytes, 3_000);
    assert_eq!(stats.audio_bytes, 4_000);
    assert_eq!(stats.vault_bytes, 5_000);
    assert_eq!(stats.other_bytes, 6_000);
}
