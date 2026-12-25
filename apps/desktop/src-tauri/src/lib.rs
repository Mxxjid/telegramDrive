pub mod commands;
pub mod config;
pub mod engine;
pub mod models;
pub mod updater;

use engine::DesktopEngine;

#[cfg_attr(mobile, tauri::mobile_entry_point)]
pub fn run() {
    let _ = tracing_subscriber::fmt()
        .with_max_level(tracing::Level::INFO)
        .try_init();

    let engine = DesktopEngine::open_default()
        .expect("failed to initialize TelegramDrive local storage engine");

    tauri::Builder::default()
        .plugin(tauri_plugin_dialog::init())
        .plugin(tauri_plugin_opener::init())
        .manage(engine)
        .invoke_handler(tauri::generate_handler![
            commands::get_bootstrap_state,
            commands::save_api_credentials,
            commands::clear_api_credentials,
            commands::save_proxy_config,
            commands::save_theme,
            commands::save_download_dir,
            commands::connect_telegram,
            commands::request_login_code,
            commands::submit_login_code,
            commands::submit_2fa_password,
            commands::sign_out,
            commands::sync_drive,
            commands::list_folder_contents,
            commands::list_all_folders,
            commands::search_files,
            commands::list_media_files,
            commands::list_doc_files,
            commands::create_folder,
            commands::rename_folder,
            commands::move_folder,
            commands::get_folder_stats,
            commands::delete_folder,
            commands::move_file,
            commands::delete_file,
            commands::get_storage_breakdown,
            commands::get_cache_size,
            commands::clear_preview_cache,
            commands::get_file_preview,
            commands::enqueue_uploads,
            commands::enqueue_download,
            commands::pause_transfer,
            commands::resume_transfer,
            commands::retry_transfer,
            commands::cancel_transfer,
            commands::pause_all_transfers,
            commands::clear_completed_transfers,
            commands::list_transfers,
            commands::vault_status,
            commands::vault_setup,
            commands::vault_unlock,
            commands::vault_lock,
            commands::list_vault_files,
            commands::check_for_updates,
            commands::download_and_install_update,
            commands::relaunch_app,
        ])
        .run(tauri::generate_context!())
        .expect("error while running TelegramDrive Desktop");
}
