use std::path::PathBuf;
use std::time::{Duration, Instant};

use futures_util::StreamExt;
use serde::{Deserialize, Serialize};
use tauri::{AppHandle, Emitter};
use tokio::io::AsyncWriteExt;
use tokio::process::Command;

use crate::config::DesktopProxyConfig;

const RELEASES_API_URL: &str =
    "https://api.github.com/repos/Mxxjid/telegramDrive/releases?per_page=20";
const DESKTOP_TAG_PREFIX: &str = "desktop-v";
const FALLBACK_RELEASES_URL: &str = "https://github.com/Mxxjid/telegramDrive/releases";

#[derive(Debug, Clone, Deserialize)]
pub struct GitHubAsset {
    pub name: String,
    pub browser_download_url: String,
    pub size: u64,
}

#[derive(Debug, Clone, Deserialize)]
pub struct GitHubRelease {
    pub tag_name: String,
    pub html_url: String,
    #[serde(default)]
    pub body: Option<String>,
    #[serde(default)]
    pub draft: bool,
    #[serde(default)]
    pub prerelease: bool,
    #[serde(default)]
    pub assets: Vec<GitHubAsset>,
}

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Eq)]
#[serde(rename_all = "camelCase")]
pub struct UpdateCheckResult {
    pub current_version: String,
    pub latest_version: String,
    pub update_available: bool,
    pub release_notes: String,
    pub release_url: String,
    pub asset_name: Option<String>,
    pub asset_url: Option<String>,
    pub asset_size: u64,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct UpdateProgressEvent {
    pub downloaded_bytes: u64,
    pub total_bytes: u64,
    pub stage: String,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct InstallUpdateResult {
    pub installed: bool,
    pub fallback_opened: bool,
    pub message: String,
}

/// Parses a `major.minor.patch` version string, stripping optional `desktop-v` or `v` prefixes.
pub fn parse_semver(raw: &str) -> Option<(u64, u64, u64)> {
    let trimmed = raw.trim();
    let stripped = trimmed
        .strip_prefix(DESKTOP_TAG_PREFIX)
        .or_else(|| trimmed.strip_prefix('v'))
        .unwrap_or(trimmed);
    let core = stripped.split('-').next()?;
    let mut parts = core.split('.');
    let major = parts.next()?.parse::<u64>().ok()?;
    let minor = parts.next()?.parse::<u64>().ok()?;
    let patch = parts.next()?.parse::<u64>().ok()?;
    if parts.next().is_some() {
        return None;
    }
    Some((major, minor, patch))
}

pub fn is_newer_version(current: &str, candidate: &str) -> bool {
    match (parse_semver(current), parse_semver(candidate)) {
        (Some(cur), Some(cand)) => cand > cur,
        _ => false,
    }
}

fn select_deb_asset(assets: &[GitHubAsset]) -> Option<&GitHubAsset> {
    assets
        .iter()
        .find(|a| a.name.to_ascii_lowercase().ends_with("amd64.deb"))
        .or_else(|| assets.iter().find(|a| a.name.to_ascii_lowercase().ends_with(".deb")))
}

/// Selects the highest valid non-draft, non-prerelease `desktop-v*` release with a `.deb` asset.
pub fn pick_latest_desktop_release(
    releases: &[GitHubRelease],
    current_version: &str,
) -> UpdateCheckResult {
    let mut best: Option<((u64, u64, u64), &GitHubRelease, &GitHubAsset)> = None;

    for release in releases {
        if release.draft || release.prerelease {
            continue;
        }
        if !release.tag_name.starts_with(DESKTOP_TAG_PREFIX) {
            continue;
        }
        let Some(ver) = parse_semver(&release.tag_name) else {
            continue;
        };
        let Some(asset) = select_deb_asset(&release.assets) else {
            continue;
        };
        match best {
            Some((best_ver, _, _)) if ver <= best_ver => {}
            _ => best = Some((ver, release, asset)),
        }
    }

    if let Some((ver, release, asset)) = best {
        let latest = format!("{}.{}.{}", ver.0, ver.1, ver.2);
        let update_available = is_newer_version(current_version, &latest);
        UpdateCheckResult {
            current_version: current_version.to_string(),
            latest_version: latest,
            update_available,
            release_notes: release.body.clone().unwrap_or_default(),
            release_url: release.html_url.clone(),
            asset_name: Some(asset.name.clone()),
            asset_url: Some(asset.browser_download_url.clone()),
            asset_size: asset.size,
        }
    } else {
        UpdateCheckResult {
            current_version: current_version.to_string(),
            latest_version: current_version.to_string(),
            update_available: false,
            release_notes: String::new(),
            release_url: FALLBACK_RELEASES_URL.to_string(),
            asset_name: None,
            asset_url: None,
            asset_size: 0,
        }
    }
}

fn build_http_client(
    current_version: &str,
    proxy_cfg: Option<&DesktopProxyConfig>,
) -> Result<reqwest::Client, String> {
    let mut builder = reqwest::Client::builder()
        .user_agent(format!("TelegramDrive-Desktop/{current_version}"))
        .timeout(Duration::from_secs(60));

    if let Some(p) = proxy_cfg.and_then(|c| c.to_core_proxy()) {
        let url = format!("socks5h://{}:{}", p.host.trim(), p.port);
        let mut proxy = reqwest::Proxy::all(&url).map_err(|e| format!("invalid proxy URL: {e}"))?;
        if let (Some(u), Some(pw)) = (p.username.as_deref(), p.password.as_deref()) {
            proxy = proxy.basic_auth(u, pw);
        }
        builder = builder.proxy(proxy);
    }

    builder
        .build()
        .map_err(|e| format!("failed to build HTTP client: {e}"))
}

pub async fn check_for_updates(
    proxy_cfg: Option<&DesktopProxyConfig>,
) -> Result<UpdateCheckResult, String> {
    let current = env!("CARGO_PKG_VERSION");
    let client = build_http_client(current, proxy_cfg)?;
    let response = client
        .get(RELEASES_API_URL)
        .header("Accept", "application/vnd.github+json")
        .send()
        .await
        .map_err(|e| format!("update check failed: {e}"))?;

    if !response.status().is_success() {
        return Err(format!("GitHub API returned status {}", response.status()));
    }

    let releases: Vec<GitHubRelease> = response
        .json()
        .await
        .map_err(|e| format!("failed to parse releases response: {e}"))?;

    Ok(pick_latest_desktop_release(&releases, current))
}

fn sanitize_deb_filename(raw: &str) -> String {
    let clean: String = raw
        .chars()
        .filter(|c| c.is_ascii_alphanumeric() || matches!(c, '.' | '-' | '_'))
        .collect();
    if clean.ends_with(".deb") && clean.len() > 4 {
        clean
    } else {
        "TelegramDrive-update-amd64.deb".to_string()
    }
}

pub async fn download_and_install_update(
    asset_url: String,
    asset_name: String,
    proxy_cfg: Option<&DesktopProxyConfig>,
    app: AppHandle,
) -> Result<InstallUpdateResult, String> {
    let current = env!("CARGO_PKG_VERSION");
    let client = reqwest::Client::builder()
        .user_agent(format!("TelegramDrive-Desktop/{current}"))
        .timeout(Duration::from_secs(600));
    let client = if let Some(p) = proxy_cfg.and_then(|c| c.to_core_proxy()) {
        let url = format!("socks5h://{}:{}", p.host.trim(), p.port);
        let mut proxy = reqwest::Proxy::all(&url).map_err(|e| format!("invalid proxy URL: {e}"))?;
        if let (Some(u), Some(pw)) = (p.username.as_deref(), p.password.as_deref()) {
            proxy = proxy.basic_auth(u, pw);
        }
        client.proxy(proxy)
    } else {
        client
    }
    .build()
    .map_err(|e| format!("failed to build download client: {e}"))?;

    let response = client
        .get(&asset_url)
        .send()
        .await
        .map_err(|e| format!("failed to download update: {e}"))?;
    if !response.status().is_success() {
        return Err(format!("Download failed with status {}", response.status()));
    }

    let total_bytes = response.content_length().unwrap_or(0);
    let safe_name = sanitize_deb_filename(&asset_name);
    let deb_path = PathBuf::from("/tmp").join(safe_name);

    let mut file = tokio::fs::File::create(&deb_path)
        .await
        .map_err(|e| format!("failed to create temp package: {e}"))?;

    let mut stream = response.bytes_stream();
    let mut downloaded: u64 = 0;
    let mut last_emit = Instant::now() - Duration::from_secs(1);

    while let Some(chunk_res) = stream.next().await {
        let chunk = chunk_res.map_err(|e| format!("download stream error: {e}"))?;
        file.write_all(&chunk)
            .await
            .map_err(|e| format!("failed to write package chunk: {e}"))?;
        downloaded = downloaded.saturating_add(chunk.len() as u64);

        if last_emit.elapsed() >= Duration::from_millis(120)
            || (total_bytes > 0 && downloaded >= total_bytes)
        {
            last_emit = Instant::now();
            let _ = app.emit(
                "update:progress",
                UpdateProgressEvent {
                    downloaded_bytes: downloaded,
                    total_bytes,
                    stage: "downloading".to_string(),
                },
            );
        }
    }

    file.flush()
        .await
        .map_err(|e| format!("failed to flush downloaded package: {e}"))?;
    drop(file);

    // Ensure Debian's `_apt` user can read the downloaded package cleanly without warnings.
    #[cfg(unix)]
    {
        use std::os::unix::fs::PermissionsExt;
        std::fs::set_permissions(&deb_path, std::fs::Permissions::from_mode(0o644))
            .map_err(|e| format!("failed to set package permissions: {e}"))?;
    }

    let _ = app.emit(
        "update:progress",
        UpdateProgressEvent {
            downloaded_bytes: downloaded,
            total_bytes: total_bytes.max(downloaded),
            stage: "installing".to_string(),
        },
    );

    let deb_str = deb_path.to_string_lossy().to_string();
    match Command::new("pkexec")
        .args(["apt-get", "install", "-y", "--allow-downgrades", &deb_str])
        .output()
        .await
    {
        Ok(out) if out.status.success() => {
            let _ = app.emit(
                "update:progress",
                UpdateProgressEvent {
                    downloaded_bytes: downloaded,
                    total_bytes: total_bytes.max(downloaded),
                    stage: "done".to_string(),
                },
            );
            Ok(InstallUpdateResult {
                installed: true,
                fallback_opened: false,
                message: "Update installed cleanly. Restart TelegramDrive to apply.".to_string(),
            })
        }
        Ok(out) => {
            let stderr = String::from_utf8_lossy(&out.stderr).trim().to_string();
            let msg = if stderr.is_empty() {
                "Installation was cancelled or failed.".to_string()
            } else {
                stderr
            };
            Err(msg)
        }
        Err(_) => {
            // pkexec unavailable — open downloaded .deb in system installer cleanly.
            let _ = Command::new("xdg-open").arg(&deb_str).spawn();
            Ok(InstallUpdateResult {
                installed: false,
                fallback_opened: true,
                message: format!(
                    "pkexec unavailable — opened {deb_str} with the system installer."
                ),
            })
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn mk_release(tag: &str, draft: bool, prerelease: bool, assets: Vec<(&str, u64)>) -> GitHubRelease {
        GitHubRelease {
            tag_name: tag.to_string(),
            html_url: format!("https://github.com/Mxxjid/telegramDrive/releases/tag/{tag}"),
            body: Some(format!("Notes for {tag}")),
            draft,
            prerelease,
            assets: assets
                .into_iter()
                .map(|(name, size)| GitHubAsset {
                    name: name.to_string(),
                    browser_download_url: format!("https://example.com/{name}"),
                    size,
                })
                .collect(),
        }
    }

    #[test]
    fn semver_comparison_handles_multi_digit_versions() {
        assert_eq!(parse_semver("desktop-v0.2.0"), Some((0, 2, 0)));
        assert_eq!(parse_semver("v1.10.3"), Some((1, 10, 3)));
        assert_eq!(parse_semver("invalid"), None);
        assert!(is_newer_version("0.2.0", "0.2.1"));
        assert!(is_newer_version("0.2.0", "0.10.0"));
        assert!(!is_newer_version("0.2.0", "0.2.0"));
        assert!(!is_newer_version("0.10.0", "0.2.0"));
    }

    #[test]
    fn picker_ignores_android_drafts_prereleases_and_selects_amd64_deb() {
        let releases = vec![
            mk_release("android-v9.9.9", false, false, vec![("TelegramDrive-android-v9.9.9.apk", 12_000)]),
            mk_release("v1.2.0", false, false, vec![("TelegramDrive-v1.2.0-amd64.deb", 9_000)]),
            mk_release("desktop-v0.9.0", true, false, vec![("TelegramDrive-linux-v0.9.0-amd64.deb", 9_000)]),
            mk_release("desktop-v0.8.0", false, true, vec![("TelegramDrive-linux-v0.8.0-amd64.deb", 9_000)]),
            mk_release(
                "desktop-v0.10.0",
                false,
                false,
                vec![
                    ("checksums.txt", 100),
                    ("TelegramDrive-linux-v0.10.0-arm64.deb", 8_000),
                    ("TelegramDrive-linux-v0.10.0-amd64.deb", 9_500_000),
                ],
            ),
            mk_release("desktop-v0.2.0", false, false, vec![("TelegramDrive-linux-v0.2.0-amd64.deb", 9_300_000)]),
        ];

        let res = pick_latest_desktop_release(&releases, "0.2.0");
        assert!(res.update_available);
        assert_eq!(res.latest_version, "0.10.0");
        assert_eq!(res.asset_name.as_deref(), Some("TelegramDrive-linux-v0.10.0-amd64.deb"));
        assert_eq!(res.asset_size, 9_500_000);
        assert_eq!(res.release_notes, "Notes for desktop-v0.10.0");
    }

    #[test]
    fn sanitize_deb_filename_strips_traversal_characters() {
        assert_eq!(
            sanitize_deb_filename("../../evil/TelegramDrive-linux-v0.2.0-amd64.deb"),
            "....evilTelegramDrive-linux-v0.2.0-amd64.deb"
        );
        assert_eq!(sanitize_deb_filename("not-a-deb.txt"), "TelegramDrive-update-amd64.deb");
    }
}
