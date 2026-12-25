//! Core local-first storage, crypto, MTProto transport, splitting, sync, and transfer engine.

pub mod config;
pub mod crypto;
pub mod db;
pub mod error;
pub mod gateway;
pub mod models;
pub mod sync;
pub mod telegram;
pub mod transfer;

pub use config::{AppCredentials, ClientConfig};
pub use crypto::session::{zeroize_key, VaultSession, VaultStatus, ZeroizingKey, MIN_VAULT_PASSPHRASE_LEN};
pub use crypto::vault::{
    decrypt_chunk, decrypt_stream, derive_key, encrypt_stream, encrypted_file_size, generate_salt,
    read_header_from_slice, VaultHeader, DEFAULT_CHUNK_SIZE, HEADER_SIZE, TAG_SIZE, TDV1_MAGIC,
    TDV1_VERSION,
};
pub use db::Database;
pub use error::DriveError;
pub use gateway::{ProgressCallback, RemoteFileEntry, TelegramGateway, UploadedFile};
pub use models::{
    current_timestamp_secs, ChunkManifest, ChunkPart, ContinueWatchingEntry, FileNode,
    FileSortField, FolderDeleteSummary, FolderNode, MediaFilter, PlaybackPosition, ProxyConfig,
    SortOrder, StorageBreakdown, StorageSource, TransferDirection, TransferStatus, TransferTask,
};
pub use sync::{
    decode_vault_caption, decode_virtual_path_caption, encode_vault_caption,
    encode_virtual_path_caption, update_caption_virtual_path, SyncEngine, SyncReport,
    VaultCaptionMeta,
};
pub use telegram::{
    fetch_aligned_range, is_valid_image_bytes, map_invocation_error, map_rpc_error,
    map_rpc_message, plan_aligned_requests, AlignedRequest, AuthState, DriveChannel, FileSession,
    GrammersGateway, TelegramClient, MTPROTO_MAX_CHUNK_SIZE, MTPROTO_OFFSET_ALIGNMENT,
    UPLOAD_CHUNK_SIZE,
};
pub use transfer::scheduler::{SchedulerConfig, TransferEvent, TransferScheduler};
pub use transfer::splitter::{ChunkSplitter, DEFAULT_MAX_PART_BYTES, STREAM_BUFFER_SIZE};
pub use transfer::stream::{read_manifest_range, MediaStreamReader};

#[cfg(test)]
mod tests {
    #[test]
    fn core_smoke_test() {
        assert_eq!(2 + 2, 4);
    }
}
