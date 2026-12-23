//! Core local-first storage, crypto, and transfer engine for Telegram Cloud Drive.

pub mod crypto;
pub mod db;
pub mod error;
pub mod gateway;
pub mod models;
pub mod transfer;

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
pub use transfer::scheduler::{SchedulerConfig, TransferEvent, TransferScheduler};

#[cfg(test)]
mod tests {
    #[test]
    fn core_smoke_test() {
        assert_eq!(2 + 2, 4);
    }
}
