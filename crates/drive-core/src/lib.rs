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
pub use crypto::vault::{
    decrypt_chunk, decrypt_stream, derive_key, encrypt_stream, generate_salt, VaultHeader,
    DEFAULT_CHUNK_SIZE, HEADER_SIZE, TAG_SIZE, TDV1_MAGIC, TDV1_VERSION,
};
pub use db::Database;
pub use error::DriveError;
pub use gateway::{ProgressCallback, RemoteFileEntry, TelegramGateway, UploadedFile};
pub use models::{
    current_timestamp_secs, ChunkManifest, ChunkPart, FileNode, FileSortField, FolderNode,
    ProxyConfig, SortOrder, StorageSource, TransferDirection, TransferStatus, TransferTask,
};
pub use sync::{decode_virtual_path_caption, encode_virtual_path_caption, SyncEngine, SyncReport};
pub use telegram::{
    fetch_aligned_range, map_invocation_error, map_rpc_error, map_rpc_message,
    plan_aligned_requests, AlignedRequest, AuthState, DriveChannel, FileSession, GrammersGateway,
    TelegramClient, MTPROTO_MAX_CHUNK_SIZE, MTPROTO_OFFSET_ALIGNMENT, UPLOAD_CHUNK_SIZE,
};
pub use transfer::scheduler::{SchedulerConfig, TransferEvent, TransferScheduler};
pub use transfer::splitter::{ChunkSplitter, DEFAULT_MAX_PART_BYTES, STREAM_BUFFER_SIZE};

#[cfg(test)]
mod tests {
    #[test]
    fn core_smoke_test() {
        assert_eq!(2 + 2, 4);
    }
}
