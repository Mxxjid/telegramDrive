import { useCallback, useEffect, useState } from "react";
import { listen } from "@tauri-apps/api/event";
import { getCurrentWebview } from "@tauri-apps/api/webview";
import {
  FileText,
  Folder,
  Image as ImageIcon,
  Lock,
  Settings,
  Upload,
} from "lucide-react";
import type {
  AuthState,
  BootstrapState,
  FileItem,
  FolderContents,
  FolderItem,
  NavTab,
  ProxyConfig,
  SortDir,
  SortField,
  StorageBreakdown,
  ThemeMode,
  ToastKind,
  ToastMessage,
  TransferItem,
  UpdateCheckResult,
  VaultStatus,
} from "./types";
import { api } from "./lib/api";
import { extractErrorMessage, formatBytes } from "./lib/format";
import { BrandMark } from "./components/BrandMark";
import { ToastHost } from "./components/ToastHost";
import { ProxyModal } from "./components/ProxyModal";
import { TransferPillAndDrawer } from "./components/TransferDrawer";
import { UpdateModal } from "./components/UpdateModal";
import { FileDetailsModal, LightboxModal } from "./components/Modals";
import { AuthView } from "./views/AuthView";
import { DriveView } from "./views/DriveView";
import { MediaView } from "./views/MediaView";
import { DocsView } from "./views/DocsView";
import { VaultView } from "./views/VaultView";
import { SettingsView } from "./views/SettingsView";

const EMPTY_CONTENTS: FolderContents = {
  currentFolderId: null,
  breadcrumbs: [],
  folders: [],
  files: [],
};

export default function App() {
  const [bootstrap, setBootstrap] = useState<BootstrapState | null>(null);
  const [authState, setAuthState] = useState<AuthState>({ kind: "signedOut" });
  const [isConnected, setIsConnected] = useState(false);
  const [vaultStatus, setVaultStatus] = useState<VaultStatus>("locked");
  const [theme, setTheme] = useState<ThemeMode>("dark");
  const [activeTab, setActiveTab] = useState<NavTab>("drive");

  const [contents, setContents] = useState<FolderContents>(EMPTY_CONTENTS);
  const [allFolders, setAllFolders] = useState<FolderItem[]>([]);
  const [storage, setStorage] = useState<StorageBreakdown | null>(null);
  const [sortBy, setSortBy] = useState<SortField>("date");
  const [sortDir, setSortDir] = useState<SortDir>("desc");
  const [currentFolderId, setCurrentFolderId] = useState<string | null>(null);
  const [syncing, setSyncing] = useState(false);
  const [refreshToken, setRefreshToken] = useState(0);

  const [transfers, setTransfers] = useState<TransferItem[]>([]);
  const [transfersOpen, setTransfersOpen] = useState(false);
  const [proxyOpen, setProxyOpen] = useState(false);
  const [dragActive, setDragActive] = useState(false);
  const [forceAuthView, setForceAuthView] = useState(false);

  const [lightboxFile, setLightboxFile] = useState<FileItem | null>(null);
  const [selectedFileModal, setSelectedFileModal] = useState<FileItem | null>(null);
  const [toast, setToast] = useState<ToastMessage | null>(null);
  const [updateInfo, setUpdateInfo] = useState<UpdateCheckResult | null>(null);
  const [checkingUpdate, setCheckingUpdate] = useState(false);
  const [updateModalOpen, setUpdateModalOpen] = useState(false);

  const showToast = useCallback((text: string, kind: ToastKind = "info") => {
    setToast({ id: Date.now() + Math.random(), text, kind });
  }, []);

  useEffect(() => {
    document.documentElement.classList.toggle("dark", theme === "dark");
    document.documentElement.style.colorScheme = theme;
  }, [theme]);

  // Silent non-blocking background update check shortly after launch
  useEffect(() => {
    const timer = window.setTimeout(() => {
      api
        .checkForUpdates()
        .then((res) => setUpdateInfo(res))
        .catch(() => {});
    }, 2800);
    return () => window.clearTimeout(timer);
  }, []);

  const handleCheckUpdate = useCallback(async () => {
    setCheckingUpdate(true);
    try {
      const res = await api.checkForUpdates();
      setUpdateInfo(res);
      if (res.updateAvailable) {
        setUpdateModalOpen(true);
      } else {
        showToast("You're up to date", "success");
      }
    } catch (err) {
      showToast(extractErrorMessage(err), "error");
    } finally {
      setCheckingUpdate(false);
    }
  }, [showToast]);

  const refreshFolderAndStorage = useCallback(
    async (fid: string | null = currentFolderId, field: SortField = sortBy, dir: SortDir = sortDir) => {
      try {
        const [c, folders, stats] = await Promise.all([
          api.listFolderContents(fid, field, dir),
          api.listAllFolders(),
          api.getStorageBreakdown(),
        ]);
        setContents(c);
        setAllFolders(folders);
        setStorage(stats);
        setRefreshToken((n) => n + 1);
      } catch {
        // Ignore transient offline errors
      }
    },
    [currentFolderId, sortBy, sortDir],
  );

  // Initial bootstrap + auto-connect when saved session + API keys exist
  useEffect(() => {
    let mounted = true;
    (async () => {
      const state = await api.getBootstrapState();
      if (!mounted) return;
      setBootstrap(state);
      setTheme(state.theme);
      setAuthState(state.authState);
      setIsConnected(state.isConnected);
      setVaultStatus(state.vaultStatus);

      const list = await api.listTransfers().catch(() => []);
      if (mounted) setTransfers(list);
      await refreshFolderAndStorage(null, "date", "desc");

      if (state.hasApiCredentials && state.hasSavedSession && !state.isConnected) {
        try {
          const auth = await api.connectTelegram();
          if (!mounted) return;
          setAuthState(auth);
          setIsConnected(auth.kind === "authorized");
        } catch {
          // Stay in offline/cached mode cleanly
        }
      }
    })();
    return () => {
      mounted = false;
    };
  }, []);

  // Subscribe to live Tauri events from Rust backend
  useEffect(() => {
    const unlistenTransfers = listen<TransferItem[]>("transfers:updated", (event) => {
      setTransfers(event.payload);
      if (event.payload.some((t) => t.status === "completed")) {
        refreshFolderAndStorage();
      }
    });
    const unlistenConn = listen<AuthState>("connection:changed", (event) => {
      setAuthState(event.payload);
      setIsConnected(event.payload.kind === "authorized");
    });
    return () => {
      unlistenTransfers.then((fn) => fn());
      unlistenConn.then((fn) => fn());
    };
  }, [refreshFolderAndStorage]);

  const showWorkspace =
    !forceAuthView &&
    bootstrap !== null &&
    (authState.kind === "authorized" || (bootstrap.hasApiCredentials && bootstrap.hasSavedSession));

  const handleUploadPaths = useCallback(
    async (paths: string[], toVault = false) => {
      if (paths.length === 0) return;
      try {
        await api.enqueueUploads(paths, toVault ? null : currentFolderId, toVault);
        showToast(
          toVault
            ? `Encrypting & uploading ${paths.length} file${paths.length === 1 ? "" : "s"}`
            : `Queued ${paths.length} upload${paths.length === 1 ? "" : "s"}`,
          "success",
        );
      } catch (err) {
        showToast(extractErrorMessage(err), "error");
      }
    },
    [currentFolderId, showToast],
  );

  // Native OS Drag & Drop via Tauri v2 webview event
  useEffect(() => {
    if (!showWorkspace) return;
    const unlisten = getCurrentWebview().onDragDropEvent((event) => {
      if (event.payload.type === "over" || event.payload.type === "enter") {
        setDragActive(true);
      } else if (event.payload.type === "leave") {
        setDragActive(false);
      } else if (event.payload.type === "drop") {
        setDragActive(false);
        const paths = event.payload.paths;
        if (paths && paths.length > 0) {
          if (activeTab === "vault" && vaultStatus === "unlocked") {
            handleUploadPaths(paths, true);
          } else {
            handleUploadPaths(paths, false);
          }
        }
      }
    });
    return () => {
      unlisten.then((fn) => fn());
    };
  }, [showWorkspace, activeTab, vaultStatus, handleUploadPaths]);

  const handleDownloadFile = async (file: FileItem) => {
    try {
      await api.enqueueDownload(file.id, null);
      showToast(`Downloading ${file.name}`, "info");
    } catch (err) {
      showToast(extractErrorMessage(err), "error");
    }
  };

  const handleSync = async () => {
    setSyncing(true);
    try {
      const count = await api.syncDrive();
      await refreshFolderAndStorage();
      showToast(`Synced ${count} items`, "success");
    } catch (err) {
      showToast(extractErrorMessage(err), "error");
    } finally {
      setSyncing(false);
    }
  };

  const handleSaveProxy = async (proxy: ProxyConfig | null) => {
    await api.saveProxyConfig(proxy);
    setBootstrap((prev) => (prev ? { ...prev, proxy } : prev));
    showToast(proxy?.enabled ? "SOCKS5 proxy saved" : "Proxy disabled", "success");
  };

  const handleThemeChange = async (next: ThemeMode) => {
    setTheme(next);
    await api.saveTheme(next);
    setBootstrap((prev) => (prev ? { ...prev, theme: next } : prev));
  };

  const handleDownloadDirChange = async (dir: string) => {
    await api.saveDownloadDir(dir);
    setBootstrap((prev) => (prev ? { ...prev, downloadDir: dir } : prev));
  };

  const handleSignOut = async () => {
    await api.signOut();
    setAuthState({ kind: "signedOut" });
    setIsConnected(false);
    setVaultStatus("locked");
    setBootstrap((prev) => (prev ? { ...prev, hasSavedSession: false, isConnected: false } : prev));
    setForceAuthView(true);
    showToast("Signed out", "info");
  };

  if (!bootstrap) {
    return (
      <div className="flex h-full items-center justify-center bg-[var(--td-bg)]">
        <div className="h-8 w-8 animate-spin rounded-full border-2 border-[var(--td-accent)] border-t-transparent" />
      </div>
    );
  }

  if (!showWorkspace) {
    return (
      <>
        <AuthView
          hasApiCredentials={bootstrap.hasApiCredentials}
          savedApiId={bootstrap.apiId}
          authState={authState}
          proxy={bootstrap.proxy}
          onOpenProxy={() => setProxyOpen(true)}
          onSaveApiKeys={async (id, hash) => {
            await api.saveApiCredentials(id, hash);
            setBootstrap((prev) =>
              prev ? { ...prev, hasApiCredentials: true, apiId: id } : prev,
            );
          }}
          onConnect={async () => {
            const st = await api.connectTelegram();
            setAuthState(st);
            setIsConnected(st.kind === "authorized");
            if (st.kind === "authorized") {
              setForceAuthView(false);
              setBootstrap((prev) => (prev ? { ...prev, hasSavedSession: true } : prev));
            }
            return st;
          }}
          onRequestCode={async (e164) => {
            const st = await api.requestLoginCode(e164);
            setAuthState(st);
            return st;
          }}
          onSubmitCode={async (code) => {
            const st = await api.submitLoginCode(code);
            setAuthState(st);
            if (st.kind === "authorized") {
              setIsConnected(true);
              setForceAuthView(false);
              setBootstrap((prev) => (prev ? { ...prev, hasSavedSession: true } : prev));
              await refreshFolderAndStorage();
            }
            return st;
          }}
          onSubmitPassword={async (password) => {
            const st = await api.submit2faPassword(password);
            setAuthState(st);
            if (st.kind === "authorized") {
              setIsConnected(true);
              setForceAuthView(false);
              setBootstrap((prev) => (prev ? { ...prev, hasSavedSession: true } : prev));
              await refreshFolderAndStorage();
            }
            return st;
          }}
          onToast={showToast}
        />
        {proxyOpen && (
          <ProxyModal
            current={bootstrap.proxy}
            onClose={() => setProxyOpen(false)}
            onSave={handleSaveProxy}
          />
        )}
        <ToastHost toast={toast} onDismiss={() => setToast(null)} />
      </>
    );
  }

  const navItems: { id: NavTab; label: string; icon: typeof Folder }[] = [
    { id: "drive", label: "Drive", icon: Folder },
    { id: "media", label: "Media", icon: ImageIcon },
    { id: "docs", label: "Docs", icon: FileText },
    { id: "vault", label: "Vault", icon: Lock },
  ];

  const dropTargetLabel =
    activeTab === "vault" && vaultStatus === "unlocked"
      ? "Encrypted Vault"
      : contents.breadcrumbs.length > 0
        ? contents.breadcrumbs[contents.breadcrumbs.length - 1].name
        : "Drive";

  return (
    <div className="relative flex h-full w-full bg-[var(--td-bg)]">
      {/* Left Sidebar (240px) */}
      <aside className="flex w-60 shrink-0 flex-col border-r border-[var(--td-border)]/70 bg-[var(--td-sidebar)] px-3.5 py-5">
        <div className="mb-6 flex items-center gap-2.5 px-2">
          <BrandMark className="h-9 w-9 shrink-0" />
          <div className="min-w-0">
            <h1 className="truncate text-sm font-extrabold text-[var(--td-text)]">TelegramDrive</h1>
            <div className="flex items-center gap-1.5">
              <span
                className={`h-1.5 w-1.5 rounded-full ${
                  isConnected ? "bg-emerald-400" : "bg-amber-400"
                }`}
              />
              <span className="text-[11px] font-semibold text-[var(--td-text-muted)]">
                {isConnected ? "Connected" : "Offline"}
              </span>
            </div>
          </div>
        </div>

        <nav className="flex-1 space-y-1">
          {navItems.map((item) => {
            const Icon = item.icon;
            const active = activeTab === item.id;
            return (
              <button
                key={item.id}
                type="button"
                onClick={() => {
                  setActiveTab(item.id);
                  if (item.id === "vault") {
                    api.vaultStatus().then(setVaultStatus).catch(() => {});
                  }
                }}
                className={`flex w-full items-center gap-3 rounded-xl px-3 py-2.5 text-sm font-bold transition ${
                  active
                    ? "bg-[var(--td-accent-soft)] text-[var(--td-accent)]"
                    : "text-[var(--td-text-secondary)] hover:bg-[var(--td-surface)] hover:text-[var(--td-text)]"
                }`}
              >
                <Icon className="h-4.5 w-4.5" />
                {item.label}
              </button>
            );
          })}
        </nav>

        {/* Mini Cloud Storage Shortcut */}
        <button
          type="button"
          onClick={() => setActiveTab("settings")}
          className="mb-3 rounded-2xl bg-[var(--td-surface)]/80 p-3 text-left transition hover:bg-[var(--td-surface)]"
        >
          <p className="text-[10px] font-bold uppercase tracking-wider text-[var(--td-text-muted)]">
            Cloud Storage
          </p>
          <p className="tnum mt-0.5 text-sm font-extrabold text-[var(--td-text)]">
            {formatBytes(storage?.totalBytes ?? 0)}
          </p>
          <p className="tnum text-[11px] text-[var(--td-text-muted)]">
            {storage?.totalFiles ?? 0} files indexed
          </p>
        </button>

        {/* Settings Trigger */}
        <button
          type="button"
          onClick={() => setActiveTab("settings")}
          className={`flex w-full items-center gap-3 rounded-xl px-3 py-2.5 text-sm font-bold transition ${
            activeTab === "settings"
              ? "bg-[var(--td-accent-soft)] text-[var(--td-accent)]"
              : "text-[var(--td-text-secondary)] hover:bg-[var(--td-surface)] hover:text-[var(--td-text)]"
          }`}
        >
          <Settings className="h-4.5 w-4.5" />
          <span className="flex-1 text-left">Settings</span>
          {updateInfo?.updateAvailable && (
            <span
              title={`Update available: v${updateInfo.latestVersion}`}
              className="h-2 w-2 rounded-full bg-[var(--td-accent)]"
            />
          )}
        </button>
      </aside>

      {/* Main Workspace */}
      <main className="relative flex-1 overflow-hidden">
        {activeTab === "drive" && (
          <DriveView
            contents={contents}
            allFolders={allFolders}
            sortBy={sortBy}
            sortDir={sortDir}
            syncing={syncing}
            onNavigate={(fid) => {
              setCurrentFolderId(fid);
              refreshFolderAndStorage(fid, sortBy, sortDir);
            }}
            onSortChange={(field, dir) => {
              setSortBy(field);
              setSortDir(dir);
              refreshFolderAndStorage(currentFolderId, field, dir);
            }}
            onSync={handleSync}
            onRefresh={() => refreshFolderAndStorage()}
            onUploadPaths={(paths) => handleUploadPaths(paths, false)}
            onDownloadFile={handleDownloadFile}
            onOpenLightbox={setLightboxFile}
            onToast={showToast}
          />
        )}

        {activeTab === "media" && (
          <MediaView
            refreshToken={refreshToken}
            onOpenLightbox={setLightboxFile}
            onSelectFile={setSelectedFileModal}
          />
        )}

        {activeTab === "docs" && (
          <DocsView
            refreshToken={refreshToken}
            onDownloadFile={handleDownloadFile}
            onSelectFile={setSelectedFileModal}
          />
        )}

        {activeTab === "vault" && (
          <VaultView
            status={vaultStatus}
            refreshToken={refreshToken}
            onStatusChange={setVaultStatus}
            onUploadPaths={(paths) => handleUploadPaths(paths, true)}
            onDownloadFile={handleDownloadFile}
            onToast={showToast}
          />
        )}

        {activeTab === "settings" && (
          <SettingsView
            version={bootstrap.version}
            authState={authState}
            isConnected={isConnected}
            theme={theme}
            downloadDir={bootstrap.downloadDir}
            proxy={bootstrap.proxy}
            apiId={bootstrap.apiId}
            onThemeChange={handleThemeChange}
            onDownloadDirChange={handleDownloadDirChange}
            onOpenProxy={() => setProxyOpen(true)}
            onEditApiKeys={() => setForceAuthView(true)}
            onSignOut={handleSignOut}
            updateInfo={updateInfo}
            checkingUpdate={checkingUpdate}
            onCheckUpdate={handleCheckUpdate}
            onOpenUpdateModal={() => setUpdateModalOpen(true)}
            onToast={showToast}
          />
        )}

        {/* Native Drag & Drop Glow Overlay */}
        {dragActive && (
          <div className="pointer-events-none absolute inset-4 z-40 flex flex-col items-center justify-center rounded-3xl border-2 border-dashed border-[var(--td-accent)] bg-[var(--td-bg)]/85 backdrop-blur-md">
            <div className="mb-3 flex h-16 w-16 items-center justify-center rounded-2xl bg-[var(--td-accent-soft)] text-[var(--td-accent)]">
              <Upload className="h-8 w-8" />
            </div>
            <p className="text-lg font-extrabold text-[var(--td-text)]">
              Drop to upload to {dropTargetLabel}
            </p>
            <p className="mt-1 text-xs text-[var(--td-text-muted)]">
              Streamed directly from disk in 512 KiB chunks
            </p>
          </div>
        )}
      </main>

      {/* Contextual Floating Live Transfers Pill + Slide-Over Drawer */}
      <TransferPillAndDrawer
        transfers={transfers}
        open={transfersOpen}
        onOpenChange={setTransfersOpen}
        onPause={(id) => api.pauseTransfer(id)}
        onResume={(id) => api.resumeTransfer(id)}
        onRetry={(id) => api.retryTransfer(id)}
        onCancel={(id) => api.cancelTransfer(id)}
        onPauseAll={() => api.pauseAllTransfers()}
        onClearCompleted={() => api.clearCompletedTransfers()}
      />

      {proxyOpen && (
        <ProxyModal
          current={bootstrap.proxy}
          onClose={() => setProxyOpen(false)}
          onSave={handleSaveProxy}
        />
      )}

      {selectedFileModal && (
        <FileDetailsModal
          file={selectedFileModal}
          onClose={() => setSelectedFileModal(null)}
          onDownload={() => handleDownloadFile(selectedFileModal)}
          onDelete={async () => {
            try {
              await api.deleteFile(selectedFileModal.id, false);
              showToast("Deleted from local index", "success");
              await refreshFolderAndStorage();
            } catch (err) {
              showToast(extractErrorMessage(err), "error");
            }
          }}
        />
      )}

      {lightboxFile && (
        <LightboxModal
          file={lightboxFile}
          onClose={() => setLightboxFile(null)}
          onDownload={() => handleDownloadFile(lightboxFile)}
        />
      )}

      {updateModalOpen && updateInfo && (
        <UpdateModal
          update={updateInfo}
          onClose={() => setUpdateModalOpen(false)}
          onToast={showToast}
        />
      )}

      <ToastHost toast={toast} onDismiss={() => setToast(null)} />
    </div>
  );
}
