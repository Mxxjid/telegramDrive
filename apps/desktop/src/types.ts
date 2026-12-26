export type ThemeMode = "dark" | "light";
export type NavTab = "drive" | "media" | "docs" | "vault" | "settings";
export type MediaFilter = "all" | "photos" | "videos" | "audio";
export type DocsFilter = "all" | "pdf" | "archives" | "apps" | "other";
export type SortField = "date" | "name" | "size";
export type SortDir = "asc" | "desc";
export type VaultStatus = "uninitialized" | "locked" | "unlocked";

export interface ProxyConfig {
  enabled: boolean;
  host: string;
  port: number;
  username: string | null;
  password: string | null;
}

export interface UserProfile {
  userId: number;
  firstName: string;
  username: string | null;
  phone: string | null;
}

export type AuthState =
  | { kind: "signedOut" }
  | { kind: "awaitingCode"; phone: string }
  | { kind: "awaitingPassword"; hint: string | null }
  | { kind: "authorized"; user: UserProfile };

export interface BootstrapState {
  version: string;
  hasApiCredentials: boolean;
  apiId: number | null;
  hasSavedSession: boolean;
  isConnected: boolean;
  authState: AuthState;
  proxy: ProxyConfig | null;
  theme: ThemeMode;
  downloadDir: string;
  vaultStatus: VaultStatus;
}

export interface FolderItem {
  id: string;
  parentId: string | null;
  name: string;
  createdAt: number;
  updatedAt: number;
}

export interface FileItem {
  id: string;
  folderId: string | null;
  name: string;
  mimeType: string;
  sizeBytes: number;
  isEncrypted: boolean;
  hasManifest: boolean;
  createdAt: number;
  updatedAt: number;
  docKind: string | null;
}

export interface FolderContents {
  currentFolderId: string | null;
  breadcrumbs: FolderItem[];
  folders: FolderItem[];
  files: FileItem[];
}

export interface FolderDeleteSummary {
  deletedFolders: number;
  deletedFiles: number;
  subfolders: number;
}

export interface StorageBreakdown {
  totalBytes: number;
  totalFiles: number;
  photosBytes: number;
  videosBytes: number;
  docsBytes: number;
  audioBytes: number;
  vaultBytes: number;
  otherBytes: number;
}

export type TransferStatus =
  | "queued"
  | "running"
  | "paused"
  | "rate_limited"
  | "completed"
  | "failed"
  | "cancelled";

export interface TransferItem {
  id: string;
  direction: "upload" | "download";
  status: TransferStatus;
  fileName: string;
  localPath: string;
  totalBytes: number;
  transferredBytes: number;
  speedBytesPerSec: number;
  nextRetryAt: number | null;
  lastError: string | null;
  encryptVault: boolean;
  createdAt: number;
  updatedAt: number;
}

export type ToastKind = "info" | "success" | "error";

export interface ToastMessage {
  id: number;
  text: string;
  kind: ToastKind;
}

export interface UpdateCheckResult {
  currentVersion: string;
  latestVersion: string;
  updateAvailable: boolean;
  platform: string;
  releaseNotes: string;
  releaseUrl: string;
  assetName: string | null;
  assetUrl: string | null;
  assetSize: number;
}

export interface UpdateProgressEvent {
  downloadedBytes: number;
  totalBytes: number;
  stage: "downloading" | "installing" | "done";
}

export interface InstallUpdateResult {
  installed: boolean;
  fallbackOpened: boolean;
  message: string;
}
