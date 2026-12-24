//! Error types for `drive-core`.

use thiserror::Error;

/// Unified error type returned across storage, crypto, scheduling, and gateway operations.
#[derive(Debug, Clone, PartialEq, Eq, Error)]
pub enum DriveError {
    #[error("storage error: {0}")]
    Storage(String),

    #[error("crypto error: {0}")]
    Crypto(String),

    #[error("invalid input: {0}")]
    InvalidInput(String),

    #[error("not found: {0}")]
    NotFound(String),

    #[error("network error: {0}")]
    Network(String),

    #[error("authentication required")]
    AuthRequired,

    #[error("flood wait: retry after {seconds}s")]
    FloodWait { seconds: u32 },

    #[error("transfer cancelled")]
    TransferCancelled,

    #[error("transfer paused")]
    TransferPaused,

    #[error("internal error: {0}")]
    Internal(String),
}

impl From<rusqlite::Error> for DriveError {
    fn from(err: rusqlite::Error) -> Self {
        Self::Storage(err.to_string())
    }
}

impl From<std::io::Error> for DriveError {
    fn from(err: std::io::Error) -> Self {
        Self::Storage(err.to_string())
    }
}

impl From<serde_json::Error> for DriveError {
    fn from(err: serde_json::Error) -> Self {
        Self::InvalidInput(err.to_string())
    }
}
