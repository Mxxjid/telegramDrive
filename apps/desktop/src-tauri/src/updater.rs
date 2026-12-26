use std::path::Path;
use std::time::{Duration, Instant};

use futures_util::StreamExt;
use serde::{Deserialize, Serialize};
use tauri::{AppHandle, Emitter};
use tokio::io::AsyncWriteExt;

use crate::config::DesktopProxyConfig;

const RELEASES_API_URL: &str =
    "https://api.github.com/repos/Mxxjid/telegramDrive/releases?per_page=20";
const DESKTOP_TAG_PREFIX: &str = "desktop-v";
const FALLBACK_RELEASES_URL: &str = "https://github.com/Mxxjid/telegramDrive/releases";

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum UpdatePlatform {
    Linux,
    Windows,
}

impl UpdatePlatform {
    pub fn current() -> Self {
        #[cfg(target_os = "windows")]
        {
            Self::Windows
        }
        #[cfg(not(target_os = "windows"))]
        {
            Self::Linux
        }
    }

    pub fn as_str(self) -> &'static str {
        match self {
            Self::Linux => "linux",
            Self::Windows => "windows",
        }
    }
}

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
    pub platform: String,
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

pub fn select_asset_for_platform(
    assets: &[GitHubAsset],
    platform: UpdatePlatform,
) -> Option<&GitHubAsset> {
    match platform {
        UpdatePlatform::Linux => assets
            .iter()
            .find(|a| a.name.to_ascii_lowercase().ends_with("amd64.deb"))
            .or_else(|| assets.iter().find(|a| a.name.to_ascii_lowercase().ends_with(".deb"))),
        UpdatePlatform::Windows => assets
            .iter()
            .find(|a| a.name.to_ascii_lowercase().ends_with("x64-setup.exe"))
            .or_else(|| {
                assets
                    .iter()
                    .find(|a| a.name.to_ascii_lowercase().ends_with("-setup.exe"))
            })
            .or_else(|| assets.iter().find(|a| a.name.to_ascii_lowercase().ends_with(".exe"))),
    }
}

/// Selects the highest valid non-draft, non-prerelease `desktop-v*` release with a matching OS asset.
pub fn pick_latest_desktop_release_for_platform(
    releases: &[GitHubRelease],
    current_version: &str,
    platform: UpdatePlatform,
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
        let Some(asset) = select_asset_for_platform(&release.assets, platform) else {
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
            platform: platform.as_str().to_string(),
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
            platform: platform.as_str().to_string(),
            release_notes: String::new(),
            release_url: FALLBACK_RELEASES_URL.to_string(),
            asset_name: None,
            asset_url: None,
            asset_size: 0,
        }
    }
}

pub fn pick_latest_desktop_release(
    releases: &[GitHubRelease],
    current_version: &str,
) -> UpdateCheckResult {
    pick_latest_desktop_release_for_platform(releases, current_version, UpdatePlatform::current())
}

fn build_http_client(
    current_version: &str,
    proxy_cfg: Option<&DesktopProxyConfig>,
    timeout: Duration,
) -> Result<reqwest::Client, String> {
    let mut builder = reqwest::Client::builder()
        .user_agent(format!("TelegramDrive-Desktop/{current_version}"))
        .timeout(timeout);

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
    let client = build_http_client(current, proxy_cfg, Duration::from_secs(60))?;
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

pub fn sanitize_asset_filename_for_platform(raw: &str, platform: UpdatePlatform) -> String {
    let clean: String = raw
        .chars()
        .filter(|c| c.is_ascii_alphanumeric() || matches!(c, '.' | '-' | '_'))
        .collect();
    let lower = clean.to_ascii_lowercase();
    match platform {
        UpdatePlatform::Linux => {
            if lower.ends_with(".deb") && clean.len() > 4 {
                clean
            } else {
                "TelegramDrive-update-amd64.deb".to_string()
            }
        }
        UpdatePlatform::Windows => {
            if lower.ends_with(".exe") && clean.len() > 4 {
                clean
            } else {
                "TelegramDrive-update-x64-setup.exe".to_string()
            }
        }
    }
}

pub async fn download_and_install_update(
    asset_url: String,
    asset_name: String,
    proxy_cfg: Option<&DesktopProxyConfig>,
    app: AppHandle,
) -> Result<InstallUpdateResult, String> {
    let current = env!("CARGO_PKG_VERSION");
    let client = build_http_client(current, proxy_cfg, Duration::from_secs(600))?;

    let response = client
        .get(&asset_url)
        .send()
        .await
        .map_err(|e| format!("failed to download update: {e}"))?;
    if !response.status().is_success() {
        return Err(format!("Download failed with status {}", response.status()));
    }

    let total_bytes = response.content_length().unwrap_or(0);
    let safe_name = sanitize_asset_filename_for_platform(&asset_name, UpdatePlatform::current());
    let package_path = std::env::temp_dir().join(safe_name);

    let mut file = tokio::fs::File::create(&package_path)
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

    install_downloaded_package(&package_path, downloaded, total_bytes, &app).await
}

#[cfg(target_os = "windows")]
async fn install_downloaded_package(
    package_path: &Path,
    downloaded: u64,
    total_bytes: u64,
    app: &AppHandle,
) -> Result<InstallUpdateResult, String> {
    let _ = app.emit(
        "update:progress",
        UpdateProgressEvent {
            downloaded_bytes: downloaded,
            total_bytes: total_bytes.max(downloaded),
            stage: "installing".to_string(),
        },
    );

    // Spawn the NSIS installer detached so it can overwrite TelegramDrive.exe once we exit.
    std::process::Command::new(package_path)
        .spawn()
        .map_err(|e| format!("failed to launch installer: {e}"))?;

    let _ = app.emit(
        "update:progress",
        UpdateProgressEvent {
            downloaded_bytes: downloaded,
            total_bytes: total_bytes.max(downloaded),
            stage: "done".to_string(),
        },
    );

    // Allow the IPC response and final progress event to reach the WebView2 UI before exiting
    // so Windows releases the file lock on the running executable for in-place NSIS upgrade.
    let app_to_exit = app.clone();
    tokio::spawn(async move {
        tokio::time::sleep(Duration::from_millis(600)).await;
        app_to_exit.exit(0);
    });

    Ok(InstallUpdateResult {
        installed: true,
        fallback_opened: false,
        message: "Launching installer — app will close to finish updating...".to_string(),
    })
}

#[cfg(not(target_os = "windows"))]
async fn install_downloaded_package(
    package_path: &Path,
    downloaded: u64,
    total_bytes: u64,
    app: &AppHandle,
) -> Result<InstallUpdateResult, String> {
    use tokio::process::Command;

    // Ensure Debian's `_apt` user can read the downloaded package cleanly without warnings.
    #[cfg(unix)]
    {
        use std::os::unix::fs::PermissionsExt;
        std::fs::set_permissions(package_path, std::fs::Permissions::from_mode(0o644))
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

    let deb_str = package_path.to_string_lossy().to_string();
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

    fn mk_release(
        tag: &str,
        draft: bool,
        prerelease: bool,
        assets: Vec<(&str, u64)>,
    ) -> GitHubRelease {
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
        assert_eq!(parse_semver("desktop-v0.3.0"), Some((0, 3, 0)));
        assert_eq!(parse_semver("v1.10.3"), Some((1, 10, 3)));
        assert_eq!(parse_semver("invalid"), None);
        assert!(is_newer_version("0.2.0", "0.3.0"));
        assert!(is_newer_version("0.2.0", "0.10.0"));
        assert!(!is_newer_version("0.3.0", "0.3.0"));
        assert!(!is_newer_version("0.10.0", "0.3.0"));
    }

    #[test]
    fn picker_selects_platform_specific_assets_from_mixed_release_and_ignores_android() {
        let releases = vec![
            mk_release(
                "android-v9.9.9",
                false,
                false,
                vec![("TelegramDrive-android-v9.9.9.apk", 12_000)],
            ),
            mk_release(
                "v1.2.0",
                false,
                false,
                vec![
                    ("TelegramDrive-v1.2.0-amd64.deb", 9_000),
                    ("TelegramDrive-v1.2.0-x64-setup.exe", 11_000),
                ],
            ),
            mk_release(
                "desktop-v0.9.0",
                true,
                false,
                vec![
                    ("TelegramDrive-linux-v0.9.0-amd64.deb", 9_000),
                    ("TelegramDrive-windows-v0.9.0-x64-setup.exe", 11_000),
                ],
            ),
            mk_release(
                "desktop-v0.8.0",
                false,
                true,
                vec![
                    ("TelegramDrive-linux-v0.8.0-amd64.deb", 9_000),
                    ("TelegramDrive-windows-v0.8.0-x64-setup.exe", 11_000),
                ],
            ),
            mk_release(
                "desktop-v0.3.0",
                false,
                false,
                vec![
                    ("checksums.txt", 100),
                    ("TelegramDrive-linux-v0.3.0-arm64.deb", 8_000),
                    ("TelegramDrive-linux-v0.3.0-amd64.deb", 9_500_000),
                    ("TelegramDrive-windows-v0.3.0-portable.exe", 10_200_000),
                    ("TelegramDrive-windows-v0.3.0-x64-setup.exe", 10_800_000),
                ],
            ),
            mk_release(
                "desktop-v0.2.0",
                false,
                false,
                vec![("TelegramDrive-linux-v0.2.0-amd64.deb", 9_300_000)],
            ),
        ];

        let linux_res =
            pick_latest_desktop_release_for_platform(&releases, "0.2.0", UpdatePlatform::Linux);
        assert!(linux_res.update_available);
        assert_eq!(linux_res.platform, "linux");
        assert_eq!(linux_res.latest_version, "0.3.0");
        assert_eq!(
            linux_res.asset_name.as_deref(),
            Some("TelegramDrive-linux-v0.3.0-amd64.deb")
        );
        assert_eq!(linux_res.asset_size, 9_500_000);
        assert_eq!(linux_res.release_notes, "Notes for desktop-v0.3.0");

        let win_res =
            pick_latest_desktop_release_for_platform(&releases, "0.2.0", UpdatePlatform::Windows);
        assert!(win_res.update_available);
        assert_eq!(win_res.platform, "windows");
        assert_eq!(win_res.latest_version, "0.3.0");
        assert_eq!(
            win_res.asset_name.as_deref(),
            Some("TelegramDrive-windows-v0.3.0-x64-setup.exe")
        );
        assert_eq!(win_res.asset_size, 10_800_000);
        assert_eq!(win_res.release_notes, "Notes for desktop-v0.3.0");

        // Windows skips releases that only contain a Linux .deb asset
        let linux_only = vec![mk_release(
            "desktop-v0.4.0",
            false,
            false,
            vec![("TelegramDrive-linux-v0.4.0-amd64.deb", 9_600_000)],
        )];
        let win_none =
            pick_latest_desktop_release_for_platform(&linux_only, "0.3.0", UpdatePlatform::Windows);
        assert!(!win_none.update_available);
        assert_eq!(win_none.asset_name, None);
    }

    #[test]
    fn windows_asset_matcher_falls_back_cleanly() {
        let setup_assets = vec![
            GitHubAsset {
                name: "TelegramDrive-win.exe".into(),
                browser_download_url: "https://example.com/a".into(),
                size: 1,
            },
            GitHubAsset {
                name: "TelegramDrive-arm64-setup.exe".into(),
                browser_download_url: "https://example.com/b".into(),
                size: 2,
            },
        ];
        assert_eq!(
            select_asset_for_platform(&setup_assets, UpdatePlatform::Windows)
                .map(|a| a.name.as_str()),
            Some("TelegramDrive-arm64-setup.exe")
        );

        let generic_exe = vec![GitHubAsset {
            name: "TelegramDrive-win.exe".into(),
            browser_download_url: "https://example.com/a".into(),
            size: 1,
        }];
        assert_eq!(
            select_asset_for_platform(&generic_exe, UpdatePlatform::Windows)
                .map(|a| a.name.as_str()),
            Some("TelegramDrive-win.exe")
        );
    }

    #[test]
    fn sanitize_asset_filename_strips_traversal_and_enforces_extension() {
        assert_eq!(
            sanitize_asset_filename_for_platform(
                "../../evil/TelegramDrive-linux-v0.3.0-amd64.deb",
                UpdatePlatform::Linux
            ),
            "....evilTelegramDrive-linux-v0.3.0-amd64.deb"
        );
        assert_eq!(
            sanitize_asset_filename_for_platform("not-a-deb.txt", UpdatePlatform::Linux),
            "TelegramDrive-update-amd64.deb"
        );
        assert_eq!(
            sanitize_asset_filename_for_platform(
                "..\\..\\evil\\TelegramDrive-windows-v0.3.0-x64-setup.exe",
                UpdatePlatform::Windows
            ),
            "....evilTelegramDrive-windows-v0.3.0-x64-setup.exe"
        );
        assert_eq!(
            sanitize_asset_filename_for_platform("wrong.deb", UpdatePlatform::Windows),
            "TelegramDrive-update-x64-setup.exe"
        );
    }
}
