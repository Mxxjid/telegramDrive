use drive_core::{
    AuthState, FileNode, FolderDeleteSummary, FolderNode, StorageBreakdown, TransferDirection,
    TransferStatus, TransferTask, VaultStatus,
};
use serde::{Deserialize, Serialize};

use crate::config::DesktopProxyConfig;

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct UserProfileDto {
    pub user_id: i64,
    pub first_name: String,
    pub username: Option<String>,
    pub phone: Option<String>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(tag = "kind", rename_all = "camelCase")]
pub enum AuthStateDto {
    SignedOut,
    AwaitingCode { phone: String },
    AwaitingPassword { hint: Option<String> },
    Authorized { user: UserProfileDto },
}

impl From<AuthState> for AuthStateDto {
    fn from(value: AuthState) -> Self {
        match value {
            AuthState::SignedOut => Self::SignedOut,
            AuthState::AwaitingCode { phone } => Self::AwaitingCode { phone },
            AuthState::AwaitingPassword { hint } => Self::AwaitingPassword { hint },
            AuthState::Authorized {
                user_id,
                first_name,
                username,
                phone,
            } => Self::Authorized {
                user: UserProfileDto {
                    user_id,
                    first_name,
                    username,
                    phone,
                },
            },
        }
    }
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct BootstrapStateDto {
    pub version: String,
    pub has_api_credentials: bool,
    pub api_id: Option<i32>,
    pub has_saved_session: bool,
    pub is_connected: bool,
    pub auth_state: AuthStateDto,
    pub proxy: Option<DesktopProxyConfig>,
    pub theme: String,
    pub download_dir: String,
    pub vault_status: String,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct FolderDto {
    pub id: String,
    pub parent_id: Option<String>,
    pub name: String,
    pub created_at: i64,
    pub updated_at: i64,
}

impl From<FolderNode> for FolderDto {
    fn from(value: FolderNode) -> Self {
        Self {
            id: value.id,
            parent_id: value.parent_id,
            name: value.name,
            created_at: value.created_at,
            updated_at: value.updated_at,
        }
    }
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct FileDto {
    pub id: String,
    pub folder_id: Option<String>,
    pub name: String,
    pub mime_type: String,
    pub size_bytes: u64,
    pub is_encrypted: bool,
    pub has_manifest: bool,
    pub created_at: i64,
    pub updated_at: i64,
    pub doc_kind: Option<String>,
}

impl From<FileNode> for FileDto {
    fn from(value: FileNode) -> Self {
        let doc_kind = classify_doc_kind(&value.name, &value.mime_type, value.is_encrypted)
            .map(str::to_string);
        Self {
            id: value.id,
            folder_id: value.folder_id,
            name: value.name,
            mime_type: value.mime_type,
            size_bytes: value.size_bytes,
            is_encrypted: value.is_encrypted,
            has_manifest: value.manifest_json.as_deref().is_some_and(|s| !s.is_empty()),
            created_at: value.created_at,
            updated_at: value.updated_at,
            doc_kind,
        }
    }
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct FolderContentsDto {
    pub current_folder_id: Option<String>,
    pub breadcrumbs: Vec<FolderDto>,
    pub folders: Vec<FolderDto>,
    pub files: Vec<FileDto>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct FolderDeleteSummaryDto {
    pub deleted_folders: u32,
    pub deleted_files: u32,
    pub subfolders: u32,
}

impl From<FolderDeleteSummary> for FolderDeleteSummaryDto {
    fn from(value: FolderDeleteSummary) -> Self {
        Self {
            deleted_folders: value.deleted_folders,
            deleted_files: value.deleted_files,
            subfolders: value.deleted_folders.saturating_sub(1),
        }
    }
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct StorageBreakdownDto {
    pub total_bytes: u64,
    pub total_files: u64,
    pub photos_bytes: u64,
    pub videos_bytes: u64,
    pub docs_bytes: u64,
    pub audio_bytes: u64,
    pub vault_bytes: u64,
    pub other_bytes: u64,
}

impl From<StorageBreakdown> for StorageBreakdownDto {
    fn from(value: StorageBreakdown) -> Self {
        Self {
            total_bytes: value.total_bytes,
            total_files: value.total_files,
            photos_bytes: value.photos_bytes,
            videos_bytes: value.videos_bytes,
            docs_bytes: value.docs_bytes,
            audio_bytes: value.audio_bytes,
            vault_bytes: value.vault_bytes,
            other_bytes: value.other_bytes,
        }
    }
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct TransferDto {
    pub id: String,
    pub direction: String,
    pub status: String,
    pub file_name: String,
    pub local_path: String,
    pub total_bytes: u64,
    pub transferred_bytes: u64,
    pub speed_bytes_per_sec: u64,
    pub next_retry_at: Option<i64>,
    pub last_error: Option<String>,
    pub encrypt_vault: bool,
    pub created_at: i64,
    pub updated_at: i64,
}

impl TransferDto {
    pub fn from_core(task: TransferTask, speed_bytes_per_sec: u64) -> Self {
        let direction = match task.direction {
            TransferDirection::Upload => "upload",
            TransferDirection::Download => "download",
        }
        .to_string();
        let status = match task.status {
            TransferStatus::Queued => "queued",
            TransferStatus::Running => "running",
            TransferStatus::Paused => "paused",
            TransferStatus::RateLimited => "rate_limited",
            TransferStatus::Completed => "completed",
            TransferStatus::Failed => "failed",
            TransferStatus::Cancelled => "cancelled",
        }
        .to_string();

        Self {
            id: task.id,
            direction,
            status,
            file_name: task.file_name,
            local_path: task.local_path,
            total_bytes: task.total_bytes,
            transferred_bytes: task.transferred_bytes,
            speed_bytes_per_sec,
            next_retry_at: task.next_retry_at,
            last_error: task.last_error,
            encrypt_vault: task.encrypt_vault,
            created_at: task.created_at,
            updated_at: task.updated_at,
        }
    }
}

pub fn vault_status_str(status: VaultStatus) -> String {
    match status {
        VaultStatus::Uninitialized => "uninitialized",
        VaultStatus::Locked => "locked",
        VaultStatus::Unlocked => "unlocked",
    }
    .to_string()
}

/// Classifies non-encrypted non-media files into Docs tab buckets (`pdf`, `archives`, `apps`, `office`, `code`, `text`, `other`).
pub fn classify_doc_kind(name: &str, mime_type: &str, is_encrypted: bool) -> Option<&'static str> {
    if is_encrypted {
        return None;
    }
    let mime = mime_type.trim().to_ascii_lowercase();
    let ext = name
        .rsplit_once('.')
        .map(|(_, e)| e.trim().to_ascii_lowercase())
        .unwrap_or_default();

    if mime.starts_with("image/")
        || matches!(
            ext.as_str(),
            "jpg" | "jpeg" | "png" | "webp" | "gif" | "heic" | "heif" | "avif" | "bmp"
        )
    {
        return None;
    }
    if mime.starts_with("video/")
        || matches!(ext.as_str(), "mp4" | "mkv" | "mov" | "webm" | "avi" | "m4v" | "3gp")
    {
        return None;
    }
    if mime.starts_with("audio/")
        || matches!(ext.as_str(), "mp3" | "flac" | "m4a" | "ogg" | "opus" | "wav" | "aac")
    {
        return None;
    }

    if mime == "application/pdf" || ext == "pdf" {
        return Some("pdf");
    }
    if mime == "application/vnd.android.package-archive"
        || matches!(ext.as_str(), "apk" | "apks" | "xapk" | "aab" | "deb" | "appimage")
    {
        return Some("apps");
    }
    if matches!(ext.as_str(), "zip" | "rar" | "7z" | "tar" | "gz" | "bz2" | "xz")
        || mime.contains("zip")
        || mime.contains("compressed")
        || mime.contains("archive")
    {
        return Some("archives");
    }
    if matches!(
        ext.as_str(),
        "doc" | "docx" | "xls" | "xlsx" | "ppt" | "pptx" | "odt" | "ods" | "odp" | "rtf" | "csv" | "epub"
    ) || mime.contains("word")
        || mime.contains("excel")
        || mime.contains("powerpoint")
        || mime.contains("officedocument")
        || mime.contains("opendocument")
    {
        return Some("office");
    }
    if matches!(
        ext.as_str(),
        "kt" | "java"
            | "rs"
            | "py"
            | "js"
            | "ts"
            | "tsx"
            | "jsx"
            | "c"
            | "cpp"
            | "h"
            | "json"
            | "xml"
            | "yaml"
            | "yml"
            | "toml"
            | "sql"
            | "sh"
            | "html"
            | "css"
    ) {
        return Some("code");
    }
    if matches!(ext.as_str(), "txt" | "md" | "log" | "ini" | "cfg") || mime.starts_with("text/") {
        return Some("text");
    }
    Some("other")
}

pub fn matches_doc_filter(kind: &str, filter: &str) -> bool {
    match filter {
        "all" => true,
        "pdf" => kind == "pdf",
        "archives" => kind == "archives",
        "apps" => kind == "apps",
        "other" => matches!(kind, "office" | "code" | "text" | "other"),
        _ => true,
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn doc_classification_excludes_media_and_vault() {
        assert_eq!(classify_doc_kind("secret.pdf", "application/pdf", true), None);
        assert_eq!(classify_doc_kind("pic.heic", "image/heic", false), None);
        assert_eq!(classify_doc_kind("vid.mp4", "video/mp4", false), None);
        assert_eq!(classify_doc_kind("song.mp3", "audio/mpeg", false), None);
        assert_eq!(classify_doc_kind("spec.pdf", "application/pdf", false), Some("pdf"));
        assert_eq!(classify_doc_kind("backup.7z", "application/octet-stream", false), Some("archives"));
        assert_eq!(classify_doc_kind("app.apk", "application/octet-stream", false), Some("apps"));
        assert_eq!(classify_doc_kind("app.deb", "application/octet-stream", false), Some("apps"));
        assert_eq!(classify_doc_kind("budget.xlsx", "application/octet-stream", false), Some("office"));
        assert_eq!(classify_doc_kind("main.rs", "text/plain", false), Some("code"));
        assert_eq!(classify_doc_kind("notes.md", "text/markdown", false), Some("text"));
        assert_eq!(classify_doc_kind("blob.bin", "application/octet-stream", false), Some("other"));
        assert!(matches_doc_filter("office", "other"));
        assert!(matches_doc_filter("pdf", "pdf"));
        assert!(!matches_doc_filter("pdf", "archives"));
    }

    #[test]
    fn auth_state_dto_serializes_cleanly() {
        let dto = AuthStateDto::Authorized {
            user: UserProfileDto {
                user_id: 42,
                first_name: "Alice".into(),
                username: Some("alice".into()),
                phone: Some("+14155550100".into()),
            },
        };
        let json = serde_json::to_string(&dto).expect("serialize");
        assert!(json.contains("\"kind\":\"authorized\""));
        assert!(json.contains("\"firstName\":\"Alice\""));
    }
}
