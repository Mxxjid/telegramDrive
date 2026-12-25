use std::sync::Arc;

use tauri::ipc::Response;
use tauri::{AppHandle, State};

use crate::config::{normalize_e164, DesktopProxyConfig};
use crate::engine::DesktopEngine;
use crate::models::{
    AuthStateDto, BootstrapStateDto, FileDto, FolderContentsDto, FolderDeleteSummaryDto, FolderDto,
    StorageBreakdownDto, TransferDto,
};

type EngineState<'a> = State<'a, Arc<DesktopEngine>>;

#[tauri::command]
pub async fn get_bootstrap_state(engine: EngineState<'_>) -> Result<BootstrapStateDto, String> {
    engine.bootstrap_state().await
}

#[tauri::command]
pub fn save_api_credentials(
    engine: EngineState<'_>,
    api_id: i32,
    api_hash: String,
) -> Result<(), String> {
    engine.save_api_credentials(api_id, api_hash)
}

#[tauri::command]
pub fn clear_api_credentials(engine: EngineState<'_>) -> Result<(), String> {
    engine.clear_api_credentials()
}

#[tauri::command]
pub fn save_proxy_config(
    engine: EngineState<'_>,
    proxy: Option<DesktopProxyConfig>,
) -> Result<(), String> {
    engine.save_proxy_config(proxy)
}

#[tauri::command]
pub fn save_theme(engine: EngineState<'_>, theme: String) -> Result<(), String> {
    engine.save_theme(theme)
}

#[tauri::command]
pub fn save_download_dir(engine: EngineState<'_>, dir: String) -> Result<(), String> {
    engine.save_download_dir(dir)
}

#[tauri::command]
pub async fn connect_telegram(
    app: AppHandle,
    engine: EngineState<'_>,
) -> Result<AuthStateDto, String> {
    engine.connect(app).await
}

#[tauri::command]
pub async fn request_login_code(
    app: AppHandle,
    engine: EngineState<'_>,
    phone: String,
) -> Result<AuthStateDto, String> {
    let e164 = normalize_e164("", &phone).unwrap_or(phone);
    engine.request_login_code(app, e164).await
}

#[tauri::command]
pub async fn submit_login_code(
    app: AppHandle,
    engine: EngineState<'_>,
    code: String,
) -> Result<AuthStateDto, String> {
    engine.submit_login_code(app, code).await
}

#[tauri::command]
pub async fn submit_2fa_password(
    app: AppHandle,
    engine: EngineState<'_>,
    password: String,
) -> Result<AuthStateDto, String> {
    engine.submit_2fa_password(app, password).await
}

#[tauri::command]
pub async fn sign_out(app: AppHandle, engine: EngineState<'_>) -> Result<(), String> {
    engine.sign_out(app).await
}

#[tauri::command]
pub async fn sync_drive(engine: EngineState<'_>) -> Result<u64, String> {
    engine.sync_drive().await
}

#[tauri::command]
pub fn list_folder_contents(
    engine: EngineState<'_>,
    folder_id: Option<String>,
    sort_by: Option<String>,
    sort_dir: Option<String>,
) -> Result<FolderContentsDto, String> {
    engine.list_folder_contents(folder_id, sort_by, sort_dir)
}

#[tauri::command]
pub fn list_all_folders(engine: EngineState<'_>) -> Result<Vec<FolderDto>, String> {
    engine.list_all_folders()
}

#[tauri::command]
pub fn search_files(engine: EngineState<'_>, query: String) -> Result<Vec<FileDto>, String> {
    engine.search_files(query)
}

#[tauri::command]
pub fn list_media_files(engine: EngineState<'_>, filter: String) -> Result<Vec<FileDto>, String> {
    engine.list_media_files(filter)
}

#[tauri::command]
pub fn list_doc_files(engine: EngineState<'_>, filter: String) -> Result<Vec<FileDto>, String> {
    engine.list_doc_files(filter)
}

#[tauri::command]
pub fn create_folder(
    engine: EngineState<'_>,
    parent_id: Option<String>,
    name: String,
) -> Result<FolderDto, String> {
    engine.create_folder(parent_id, name)
}

#[tauri::command]
pub async fn rename_folder(
    engine: EngineState<'_>,
    folder_id: String,
    new_name: String,
) -> Result<FolderDto, String> {
    engine.rename_folder(folder_id, new_name).await
}

#[tauri::command]
pub async fn move_folder(
    engine: EngineState<'_>,
    folder_id: String,
    target_parent_id: Option<String>,
) -> Result<FolderDto, String> {
    engine.move_folder(folder_id, target_parent_id).await
}

#[tauri::command]
pub fn get_folder_stats(
    engine: EngineState<'_>,
    folder_id: String,
) -> Result<FolderDeleteSummaryDto, String> {
    engine.folder_stats(folder_id)
}

#[tauri::command]
pub async fn delete_folder(
    engine: EngineState<'_>,
    folder_id: String,
    delete_remote: bool,
) -> Result<FolderDeleteSummaryDto, String> {
    engine.delete_folder(folder_id, delete_remote).await
}

#[tauri::command]
pub async fn move_file(
    engine: EngineState<'_>,
    file_id: String,
    target_folder_id: Option<String>,
) -> Result<FileDto, String> {
    engine.move_file(file_id, target_folder_id).await
}

#[tauri::command]
pub async fn delete_file(
    engine: EngineState<'_>,
    file_id: String,
    delete_remote: bool,
) -> Result<bool, String> {
    engine.delete_file(file_id, delete_remote).await
}

#[tauri::command]
pub fn get_storage_breakdown(engine: EngineState<'_>) -> Result<StorageBreakdownDto, String> {
    engine.get_storage_breakdown()
}

#[tauri::command]
pub fn get_cache_size(engine: EngineState<'_>) -> u64 {
    engine.get_cache_size()
}

#[tauri::command]
pub fn clear_preview_cache(engine: EngineState<'_>) -> Result<u64, String> {
    engine.clear_preview_cache()
}

#[tauri::command]
pub async fn get_file_preview(
    engine: EngineState<'_>,
    file_id: String,
) -> Result<Response, String> {
    let bytes = engine.get_file_preview(file_id).await?;
    Ok(Response::new(bytes))
}

#[tauri::command]
pub async fn enqueue_uploads(
    app: AppHandle,
    engine: EngineState<'_>,
    file_paths: Vec<String>,
    folder_id: Option<String>,
    to_vault: bool,
) -> Result<Vec<TransferDto>, String> {
    engine
        .enqueue_uploads(app, file_paths, folder_id, to_vault)
        .await
}

#[tauri::command]
pub async fn enqueue_download(
    app: AppHandle,
    engine: EngineState<'_>,
    file_id: String,
    dest_path: Option<String>,
) -> Result<TransferDto, String> {
    engine.enqueue_download(app, file_id, dest_path).await
}

#[tauri::command]
pub async fn pause_transfer(
    app: AppHandle,
    engine: EngineState<'_>,
    id: String,
) -> Result<bool, String> {
    engine.pause_transfer(app, id).await
}

#[tauri::command]
pub async fn resume_transfer(
    app: AppHandle,
    engine: EngineState<'_>,
    id: String,
) -> Result<bool, String> {
    engine.resume_transfer(app, id).await
}

#[tauri::command]
pub async fn retry_transfer(
    app: AppHandle,
    engine: EngineState<'_>,
    id: String,
) -> Result<bool, String> {
    engine.retry_transfer(app, id).await
}

#[tauri::command]
pub async fn cancel_transfer(
    app: AppHandle,
    engine: EngineState<'_>,
    id: String,
) -> Result<bool, String> {
    engine.cancel_transfer(app, id).await
}

#[tauri::command]
pub async fn pause_all_transfers(
    app: AppHandle,
    engine: EngineState<'_>,
) -> Result<u64, String> {
    engine.pause_all_transfers(app).await
}

#[tauri::command]
pub fn clear_completed_transfers(
    app: AppHandle,
    engine: EngineState<'_>,
) -> Result<u64, String> {
    engine.clear_completed_transfers(app)
}

#[tauri::command]
pub fn list_transfers(engine: EngineState<'_>) -> Result<Vec<TransferDto>, String> {
    engine.list_transfers()
}

#[tauri::command]
pub fn vault_status(engine: EngineState<'_>) -> Result<String, String> {
    engine.vault_status()
}

#[tauri::command]
pub async fn vault_setup(engine: EngineState<'_>, passphrase: String) -> Result<String, String> {
    engine.vault_setup(passphrase).await
}

#[tauri::command]
pub async fn vault_unlock(engine: EngineState<'_>, passphrase: String) -> Result<String, String> {
    engine.vault_unlock(passphrase).await
}

#[tauri::command]
pub fn vault_lock(engine: EngineState<'_>) -> Result<String, String> {
    engine.vault_lock()
}

#[tauri::command]
pub fn list_vault_files(engine: EngineState<'_>) -> Result<Vec<FileDto>, String> {
    engine.list_vault_files()
}

#[tauri::command]
pub async fn check_for_updates(
    engine: EngineState<'_>,
) -> Result<crate::updater::UpdateCheckResult, String> {
    let proxy = engine.current_config().proxy;
    crate::updater::check_for_updates(proxy.as_ref()).await
}

#[tauri::command]
pub async fn download_and_install_update(
    app: AppHandle,
    engine: EngineState<'_>,
    asset_url: String,
    asset_name: String,
) -> Result<crate::updater::InstallUpdateResult, String> {
    let proxy = engine.current_config().proxy;
    crate::updater::download_and_install_update(asset_url, asset_name, proxy.as_ref(), app).await
}

#[tauri::command]
pub fn relaunch_app(app: AppHandle) {
    app.restart();
}
