//! Telegram MTProto 2.0 integration backed by `grammers` 0.12 (pure Rust, no OpenSSL).

pub mod auth;
pub mod gateway;
pub mod range;
pub mod session;

use grammers_mtsender::{InvocationError, RpcError};

use crate::config::validate_proxy_config;
use crate::error::DriveError;
use crate::models::ProxyConfig;

pub use auth::{AuthState, TelegramClient};
pub use gateway::{is_valid_image_bytes, DriveChannel, GrammersGateway, UPLOAD_CHUNK_SIZE};
pub use range::{
    fetch_aligned_range, plan_aligned_requests, AlignedRequest, MTPROTO_MAX_CHUNK_SIZE,
    MTPROTO_OFFSET_ALIGNMENT,
};
pub use session::FileSession;

/// Builds a `socks5://` proxy URL for `grammers-mtsender` without ever logging credentials.
pub(crate) fn build_proxy_url(proxy: &ProxyConfig) -> Result<String, DriveError> {
    validate_proxy_config(proxy)?;
    let raw_host = proxy.host.trim();
    let host = if raw_host.contains(':') && !raw_host.starts_with('[') {
        format!("[{raw_host}]")
    } else {
        raw_host.to_string()
    };

    let url = match proxy.username.as_deref().filter(|u| !u.is_empty()) {
        Some(user) => match proxy.password.as_deref() {
            Some(pass) => format!("socks5://{user}:{pass}@{host}:{}", proxy.port),
            None => format!("socks5://{user}@{host}:{}", proxy.port),
        },
        None => format!("socks5://{host}:{}", proxy.port),
    };
    Ok(url)
}

/// Maps a raw Telegram RPC `(code, error_message)` pair into a structured [`DriveError`].
pub fn map_rpc_message(code: i32, message: &str) -> DriveError {
    let trimmed = message.trim();
    if let Some(seconds) = parse_flood_wait_seconds(trimmed) {
        return DriveError::FloodWait { seconds };
    }

    if code == 401
        || trimmed.starts_with("AUTH_KEY_")
        || trimmed.starts_with("AUTH_TOKEN_")
        || trimmed.starts_with("USER_DEACTIVATED")
        || matches!(
            trimmed,
            "SESSION_REVOKED" | "SESSION_EXPIRED" | "SESSION_PASSWORD_NEEDED"
        )
    {
        return DriveError::AuthRequired;
    }

    if code == 404
        || matches!(
            trimmed,
            "MESSAGE_ID_INVALID"
                | "MSG_ID_INVALID"
                | "CHANNEL_INVALID"
                | "CHAT_ID_INVALID"
                | "PEER_ID_INVALID"
                | "USER_ID_INVALID"
                | "FILE_ID_INVALID"
                | "USERNAME_NOT_OCCUPIED"
        )
    {
        return DriveError::NotFound(format!("telegram entity not found: {trimmed}"));
    }

    if matches!(
        trimmed,
        "PHONE_NUMBER_INVALID"
            | "PHONE_NUMBER_BANNED"
            | "PHONE_CODE_INVALID"
            | "PHONE_CODE_EXPIRED"
            | "PHONE_CODE_EMPTY"
            | "PASSWORD_HASH_INVALID"
            | "CHAT_TITLE_EMPTY"
    ) {
        return DriveError::InvalidInput(format!("telegram rejected input: {trimmed}"));
    }

    DriveError::Network(format!("telegram rpc error {code}: {trimmed}"))
}

/// Maps a `grammers_mtsender::RpcError` into a structured [`DriveError`].
///
/// Handles both normalized `RpcError { name: "FLOOD_WAIT", value: Some(42), .. }`
/// and unnormalized names like `"FLOOD_WAIT_42"` or `"FLOOD_PREMIUM_WAIT_15"`.
pub fn map_rpc_error(err: &RpcError) -> DriveError {
    if matches!(err.name.as_str(), "FLOOD_WAIT" | "FLOOD_PREMIUM_WAIT") {
        let seconds = err.value.unwrap_or(1).max(1);
        return DriveError::FloodWait { seconds };
    }
    map_rpc_message(err.code, &err.name)
}

/// Maps a `grammers_mtsender::InvocationError` into a structured [`DriveError`].
pub fn map_invocation_error(err: &InvocationError) -> DriveError {
    match err {
        InvocationError::Rpc(rpc) => map_rpc_error(rpc),
        InvocationError::Authentication(_) => DriveError::AuthRequired,
        InvocationError::Session(e) => DriveError::Storage(format!("session error: {e}")),
        InvocationError::Io(e) => DriveError::Network(e.to_string()),
        InvocationError::Transport(e) => DriveError::Network(e.to_string()),
        InvocationError::Deserialize(e) => DriveError::Network(format!("protocol error: {e}")),
        InvocationError::Dropped(reason) => DriveError::Network(format!("request dropped: {reason}")),
        InvocationError::InvalidDc => DriveError::Network("invalid Telegram datacenter".into()),
    }
}

fn parse_flood_wait_seconds(name: &str) -> Option<u32> {
    let suffix = name
        .strip_prefix("FLOOD_PREMIUM_WAIT_")
        .or_else(|| name.strip_prefix("FLOOD_WAIT_"))?;
    let digits: String = suffix.chars().take_while(|c| c.is_ascii_digit()).collect();
    if digits.is_empty() {
        return None;
    }
    digits.parse::<u32>().ok().map(|s| s.max(1))
}
