//! Application credentials and Telegram client configuration.

use std::fmt;
use std::path::PathBuf;

use crate::error::DriveError;
use crate::models::ProxyConfig;

/// Telegram API credentials (`api_id` and `api_hash`).
///
/// For end-user builds, CI injects these via `TG_API_ID` and `TG_API_HASH` at compile time
/// so the public repository never stores secrets. Power users may still supply an override.
#[derive(Clone, PartialEq, Eq)]
pub struct AppCredentials {
    pub api_id: i32,
    pub api_hash: String,
}

impl fmt::Debug for AppCredentials {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        f.debug_struct("AppCredentials")
            .field("api_id", &self.api_id)
            .field("api_hash", &"[REDACTED]")
            .finish()
    }
}

impl AppCredentials {
    /// Reads credentials injected at compile time via `TG_API_ID` and `TG_API_HASH`.
    pub fn from_build_env() -> Option<Self> {
        let api_id_raw = option_env!("TG_API_ID")?.trim();
        let api_hash_raw = option_env!("TG_API_HASH")?.trim();
        if api_id_raw.is_empty() || api_hash_raw.is_empty() {
            return None;
        }
        let api_id = api_id_raw.parse::<i32>().ok()?;
        if api_id <= 0 {
            return None;
        }
        Some(Self {
            api_id,
            api_hash: api_hash_raw.to_string(),
        })
    }

    /// Resolves effective credentials, preferring an explicit override over build-time env values.
    pub fn resolve(custom_override: Option<Self>) -> Result<Self, DriveError> {
        Self::resolve_with_fallback(custom_override, Self::from_build_env())
    }

    /// Internal helper enabling deterministic offline testing of credential precedence.
    pub fn resolve_with_fallback(
        custom_override: Option<Self>,
        build_env: Option<Self>,
    ) -> Result<Self, DriveError> {
        let chosen = custom_override.or(build_env).ok_or_else(|| {
            DriveError::InvalidInput(
                "missing Telegram API credentials: configure TG_API_ID/TG_API_HASH at build time or provide a custom override".into(),
            )
        })?;
        chosen.validate()?;
        Ok(chosen)
    }

    /// Validates that `api_id` is positive and `api_hash` is non-empty.
    pub fn validate(&self) -> Result<(), DriveError> {
        if self.api_id <= 0 {
            return Err(DriveError::InvalidInput(
                "api_id must be a positive integer".into(),
            ));
        }
        if self.api_hash.trim().is_empty() {
            return Err(DriveError::InvalidInput(
                "api_hash must not be empty".into(),
            ));
        }
        Ok(())
    }
}

/// Configuration used to initialize a live MTProto Telegram client.
#[derive(Debug, Clone)]
pub struct ClientConfig {
    pub credentials: AppCredentials,
    pub session_path: PathBuf,
    pub proxy: Option<ProxyConfig>,
    pub device_model: String,
    pub app_version: String,
}

impl ClientConfig {
    /// Validates credentials and optional proxy fields without logging sensitive values.
    pub fn validate(&self) -> Result<(), DriveError> {
        self.credentials.validate()?;
        if self.session_path.as_os_str().is_empty() {
            return Err(DriveError::InvalidInput(
                "session_path must not be empty".into(),
            ));
        }
        if let Some(ref proxy) = self.proxy {
            validate_proxy_config(proxy)?;
        }
        Ok(())
    }
}

/// Validates a SOCKS5 proxy configuration.
pub(crate) fn validate_proxy_config(proxy: &ProxyConfig) -> Result<(), DriveError> {
    let host = proxy.host.trim();
    if host.is_empty() {
        return Err(DriveError::InvalidInput(
            "proxy host must not be empty".into(),
        ));
    }
    if host.contains("://") || host.contains('/') || host.contains('@') || host.chars().any(char::is_whitespace) {
        return Err(DriveError::InvalidInput(
            "proxy host must be a hostname or IP address without scheme or path".into(),
        ));
    }
    if proxy.port == 0 {
        return Err(DriveError::InvalidInput(
            "proxy port must be greater than zero".into(),
        ));
    }
    Ok(())
}
