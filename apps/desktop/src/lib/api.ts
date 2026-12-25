import { invoke } from "@tauri-apps/api/core";
import type {
  AuthState,
  BootstrapState,
  DocsFilter,
  FileItem,
  FolderContents,
  FolderDeleteSummary,
  FolderItem,
  MediaFilter,
  ProxyConfig,
  SortDir,
  SortField,
  StorageBreakdown,
  ThemeMode,
  TransferItem,
  UpdateCheckResult,
  InstallUpdateResult,
  VaultStatus,
} from "../types";

export const api = {
  getBootstrapState: () => invoke<BootstrapState>("get_bootstrap_state"),
  saveApiCredentials: (apiId: number, apiHash: string) =>
    invoke<void>("save_api_credentials", { apiId, apiHash }),
  clearApiCredentials: () => invoke<void>("clear_api_credentials"),
  saveProxyConfig: (proxy: ProxyConfig | null) =>
    invoke<void>("save_proxy_config", { proxy }),
  saveTheme: (theme: ThemeMode) => invoke<void>("save_theme", { theme }),
  saveDownloadDir: (dir: string) => invoke<void>("save_download_dir", { dir }),

  connectTelegram: () => invoke<AuthState>("connect_telegram"),
  requestLoginCode: (phone: string) => invoke<AuthState>("request_login_code", { phone }),
  submitLoginCode: (code: string) => invoke<AuthState>("submit_login_code", { code }),
  submit2faPassword: (password: string) => invoke<AuthState>("submit_2fa_password", { password }),
  signOut: () => invoke<void>("sign_out"),

  syncDrive: () => invoke<number>("sync_drive"),
  listFolderContents: (folderId: string | null, sortBy: SortField, sortDir: SortDir) =>
    invoke<FolderContents>("list_folder_contents", { folderId, sortBy, sortDir }),
  listAllFolders: () => invoke<FolderItem[]>("list_all_folders"),
  searchFiles: (query: string) => invoke<FileItem[]>("search_files", { query }),
  listMediaFiles: (filter: MediaFilter) => invoke<FileItem[]>("list_media_files", { filter }),
  listDocFiles: (filter: DocsFilter) => invoke<FileItem[]>("list_doc_files", { filter }),

  createFolder: (parentId: string | null, name: string) =>
    invoke<FolderItem>("create_folder", { parentId, name }),
  renameFolder: (folderId: string, newName: string) =>
    invoke<FolderItem>("rename_folder", { folderId, newName }),
  moveFolder: (folderId: string, targetParentId: string | null) =>
    invoke<FolderItem>("move_folder", { folderId, targetParentId }),
  getFolderStats: (folderId: string) =>
    invoke<FolderDeleteSummary>("get_folder_stats", { folderId }),
  deleteFolder: (folderId: string, deleteRemote: boolean) =>
    invoke<FolderDeleteSummary>("delete_folder", { folderId, deleteRemote }),

  moveFile: (fileId: string, targetFolderId: string | null) =>
    invoke<FileItem>("move_file", { fileId, targetFolderId }),
  deleteFile: (fileId: string, deleteRemote: boolean) =>
    invoke<boolean>("delete_file", { fileId, deleteRemote }),

  getStorageBreakdown: () => invoke<StorageBreakdown>("get_storage_breakdown"),
  getCacheSize: () => invoke<number>("get_cache_size"),
  clearPreviewCache: () => invoke<number>("clear_preview_cache"),

  enqueueUploads: (filePaths: string[], folderId: string | null, toVault: boolean) =>
    invoke<TransferItem[]>("enqueue_uploads", { filePaths, folderId, toVault }),
  enqueueDownload: (fileId: string, destPath: string | null) =>
    invoke<TransferItem>("enqueue_download", { fileId, destPath }),
  pauseTransfer: (id: string) => invoke<boolean>("pause_transfer", { id }),
  resumeTransfer: (id: string) => invoke<boolean>("resume_transfer", { id }),
  retryTransfer: (id: string) => invoke<boolean>("retry_transfer", { id }),
  cancelTransfer: (id: string) => invoke<boolean>("cancel_transfer", { id }),
  pauseAllTransfers: () => invoke<number>("pause_all_transfers"),
  clearCompletedTransfers: () => invoke<number>("clear_completed_transfers"),
  listTransfers: () => invoke<TransferItem[]>("list_transfers"),

  vaultStatus: () => invoke<VaultStatus>("vault_status"),
  vaultSetup: (passphrase: string) => invoke<VaultStatus>("vault_setup", { passphrase }),
  vaultUnlock: (passphrase: string) => invoke<VaultStatus>("vault_unlock", { passphrase }),
  vaultLock: () => invoke<VaultStatus>("vault_lock"),
  listVaultFiles: () => invoke<FileItem[]>("list_vault_files"),

  checkForUpdates: () => invoke<UpdateCheckResult>("check_for_updates"),
  downloadAndInstallUpdate: (assetUrl: string, assetName: string) =>
    invoke<InstallUpdateResult>("download_and_install_update", { assetUrl, assetName }),
  relaunchApp: () => invoke<void>("relaunch_app"),
};

// Lightweight in-memory Blob URL cache backed by Rust's 64 MiB LRU disk cache.
const previewCache = new Map<string, string>();
const MAX_MEM_PREVIEWS = 180;

export async function loadFilePreviewUrl(fileId: string): Promise<string | null> {
  const hit = previewCache.get(fileId);
  if (hit) return hit;
  try {
    const raw = await invoke<ArrayBuffer | Uint8Array>("get_file_preview", { fileId });
    const bytes = raw instanceof Uint8Array ? raw : new Uint8Array(raw);
    if (bytes.byteLength === 0) return null;
    const blob = new Blob([bytes as BlobPart]);
    const url = URL.createObjectURL(blob);
    if (previewCache.size >= MAX_MEM_PREVIEWS) {
      const oldestKey = previewCache.keys().next().value;
      if (oldestKey) {
        URL.revokeObjectURL(previewCache.get(oldestKey)!);
        previewCache.delete(oldestKey);
      }
    }
    previewCache.set(fileId, url);
    return url;
  } catch {
    return null;
  }
}

export function clearMemoryPreviewCache() {
  for (const url of previewCache.values()) {
    URL.revokeObjectURL(url);
  }
  previewCache.clear();
}
