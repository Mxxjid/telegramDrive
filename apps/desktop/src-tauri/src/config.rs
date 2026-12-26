use std::fs::{self, OpenOptions};
use std::io::Write;
use std::path::{Path, PathBuf};

use serde::{Deserialize, Serialize};

/// Persisted user configuration stored at `$XDG_CONFIG_HOME/telegram-drive/config.json`
/// with strict `0600` POSIX permissions on Unix.
#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Eq)]
#[serde(rename_all = "camelCase")]
pub struct DesktopConfig {
    #[serde(default)]
    pub api_id: Option<i32>,
    #[serde(default)]
    pub api_hash: Option<String>,
    #[serde(default)]
    pub proxy: Option<DesktopProxyConfig>,
    #[serde(default = "default_theme")]
    pub theme: String,
    #[serde(default)]
    pub download_dir: Option<String>,
}

fn default_theme() -> String {
    "dark".to_string()
}

impl Default for DesktopConfig {
    fn default() -> Self {
        Self {
            api_id: None,
            api_hash: None,
            proxy: None,
            theme: default_theme(),
            download_dir: None,
        }
    }
}

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Eq)]
#[serde(rename_all = "camelCase")]
pub struct DesktopProxyConfig {
    pub enabled: bool,
    pub host: String,
    pub port: u16,
    pub username: Option<String>,
    pub password: Option<String>,
}

impl DesktopProxyConfig {
    pub fn to_core_proxy(&self) -> Option<drive_core::ProxyConfig> {
        if !self.enabled || self.host.trim().is_empty() || self.port == 0 {
            return None;
        }
        Some(drive_core::ProxyConfig {
            host: self.host.trim().to_string(),
            port: self.port,
            username: self
                .username
                .as_deref()
                .map(str::trim)
                .filter(|s| !s.is_empty())
                .map(str::to_string),
            password: self
                .password
                .as_deref()
                .filter(|s| !s.is_empty())
                .map(str::to_string),
        })
    }
}

pub fn default_config_path() -> PathBuf {
    dirs::config_dir()
        .unwrap_or_else(|| PathBuf::from("."))
        .join("telegram-drive")
        .join("config.json")
}

/// Local application data directory (`%LOCALAPPDATA%\telegram-drive` on Windows,
/// `$XDG_DATA_HOME/telegram-drive` on Linux) for SQLite DB, session, temp parts, and cache.
pub fn default_data_dir() -> PathBuf {
    dirs::data_local_dir()
        .or_else(dirs::data_dir)
        .unwrap_or_else(|| PathBuf::from("."))
        .join("telegram-drive")
}

/// Default downloads directory (`%USERPROFILE%\Downloads\TelegramDrive` on Windows).
pub fn default_download_dir() -> PathBuf {
    dirs::download_dir()
        .unwrap_or_else(|| PathBuf::from("."))
        .join("TelegramDrive")
}

pub fn load_config(path: &Path) -> DesktopConfig {
    let Ok(bytes) = fs::read(path) else {
        return DesktopConfig::default();
    };
    serde_json::from_slice(&bytes).unwrap_or_default()
}

/// Atomically writes `config` to `path`, enforcing `0600` POSIX permissions on Unix.
pub fn save_config(path: &Path, config: &DesktopConfig) -> Result<(), String> {
    if let Some(parent) = path.parent() {
        fs::create_dir_all(parent).map_err(|e| format!("failed to create config dir: {e}"))?;
        #[cfg(unix)]
        {
            use std::os::unix::fs::PermissionsExt;
            let _ = fs::set_permissions(parent, fs::Permissions::from_mode(0o700));
        }
    }

    let serialized = serde_json::to_vec_pretty(config)
        .map_err(|e| format!("failed to serialize config: {e}"))?;

    let tmp_path = path.with_extension("json.tmp");
    {
        let mut opts = OpenOptions::new();
        opts.write(true).create(true).truncate(true);
        #[cfg(unix)]
        {
            use std::os::unix::fs::OpenOptionsExt;
            opts.mode(0o600);
        }
        let mut file = opts
            .open(&tmp_path)
            .map_err(|e| format!("failed to open temp config file: {e}"))?;
        file.write_all(&serialized)
            .map_err(|e| format!("failed to write temp config file: {e}"))?;
        file.sync_all()
            .map_err(|e| format!("failed to sync temp config file: {e}"))?;
    }

    #[cfg(unix)]
    {
        use std::os::unix::fs::PermissionsExt;
        fs::set_permissions(&tmp_path, fs::Permissions::from_mode(0o600))
            .map_err(|e| format!("failed to set config permissions: {e}"))?;
    }

    fs::rename(&tmp_path, path).map_err(|e| format!("failed to commit config file: {e}"))?;
    Ok(())
}

/// Normalizes a split country dial code + local phone input into strict E.164 format.
pub fn normalize_e164(dial_code: &str, local_number: &str) -> Result<String, String> {
    let trimmed_local = local_number.trim();
    if trimmed_local.is_empty() {
        return Err("Enter your phone number.".into());
    }

    let combined = if trimmed_local.starts_with('+') {
        let digits: String = trimmed_local.chars().filter(|c| c.is_ascii_digit()).collect();
        format!("+{digits}")
    } else {
        let code_digits: String = dial_code.chars().filter(|c| c.is_ascii_digit()).collect();
        if code_digits.is_empty() {
            return Err("Select a valid country dial code.".into());
        }
        let local_digits: String = trimmed_local
            .chars()
            .filter(|c| c.is_ascii_digit())
            .collect();
        let stripped = local_digits.trim_start_matches('0');
        if stripped.is_empty() {
            return Err("Enter a valid phone number.".into());
        }
        format!("+{code_digits}{stripped}")
    };

    let total_digits = combined.len().saturating_sub(1);
    if !(7..=15).contains(&total_digits) {
        return Err("Phone number must contain 7 to 15 digits.".into());
    }
    Ok(combined)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn config_persists_with_0600_permissions() {
        let tmp_dir = std::env::temp_dir().join(format!("td-cfg-test-{}", uuid::Uuid::new_v4()));
        let cfg_path = tmp_dir.join("config.json");

        let cfg = DesktopConfig {
            api_id: Some(123456),
            api_hash: Some("0123456789abcdef0123456789abcdef".into()),
            proxy: Some(DesktopProxyConfig {
                enabled: true,
                host: "127.0.0.1".into(),
                port: 1080,
                username: Some("alice".into()),
                password: Some("secret".into()),
            }),
            theme: "light".into(),
            download_dir: Some("/tmp/dl".into()),
        };

        save_config(&cfg_path, &cfg).expect("save config");
        let loaded = load_config(&cfg_path);
        assert_eq!(loaded, cfg);

        #[cfg(unix)]
        {
            use std::os::unix::fs::PermissionsExt;
            let mode = fs::metadata(&cfg_path).expect("metadata").permissions().mode() & 0o777;
            assert_eq!(mode, 0o600, "config.json must be strictly 0600");
        }

        let _ = fs::remove_dir_all(&tmp_dir);
    }

    #[test]
    fn normalize_e164_strips_leading_zero_and_handles_international_paste() {
        assert_eq!(normalize_e164("+98", "0912 345 6789").unwrap(), "+989123456789");
        assert_eq!(normalize_e164("+1", "(415) 555-0199").unwrap(), "+14155550199");
        assert_eq!(normalize_e164("+1", "+44 7700 900077").unwrap(), "+447700900077");
        assert!(normalize_e164("+98", "").is_err());
        assert!(normalize_e164("+98", "123").is_err());
    }
}
