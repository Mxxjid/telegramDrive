import { useEffect, useState } from "react";
import { open } from "@tauri-apps/plugin-dialog";
import { openUrl } from "@tauri-apps/plugin-opener";
import {
  Download,
  FolderOpen,
  KeyRound,
  LogOut,
  Monitor,
  Moon,
  RefreshCw,
  Shield,
  Sun,
  Trash2,
} from "lucide-react";
import type {
  AuthState,
  ProxyConfig,
  StorageBreakdown,
  ThemeMode,
  UpdateCheckResult,
} from "../types";
import { api, clearMemoryPreviewCache } from "../lib/api";
import { formatBytes } from "../lib/format";

export function SettingsView({
  version,
  authState,
  isConnected,
  theme,
  downloadDir,
  proxy,
  apiId,
  onThemeChange,
  onDownloadDirChange,
  onOpenProxy,
  onEditApiKeys,
  onSignOut,
  updateInfo,
  checkingUpdate,
  onCheckUpdate,
  onOpenUpdateModal,
  onToast,
}: {
  version: string;
  authState: AuthState;
  isConnected: boolean;
  theme: ThemeMode;
  downloadDir: string;
  proxy: ProxyConfig | null;
  apiId: number | null;
  onThemeChange: (mode: ThemeMode) => Promise<void>;
  onDownloadDirChange: (dir: string) => Promise<void>;
  onOpenProxy: () => void;
  onEditApiKeys: () => void;
  onSignOut: () => Promise<void>;
  updateInfo: UpdateCheckResult | null;
  checkingUpdate: boolean;
  onCheckUpdate: () => Promise<void>;
  onOpenUpdateModal: () => void;
  onToast: (text: string, kind: "info" | "success" | "error") => void;
}) {
  const [breakdown, setBreakdown] = useState<StorageBreakdown | null>(null);
  const [cacheBytes, setCacheBytes] = useState(0);
  const [confirmSignOut, setConfirmSignOut] = useState(false);

  const loadStats = async () => {
    const [b, c] = await Promise.all([api.getStorageBreakdown(), api.getCacheSize()]);
    setBreakdown(b);
    setCacheBytes(c);
  };

  useEffect(() => {
    loadStats();
  }, []);

  const handleClearCache = async () => {
    const freed = await api.clearPreviewCache();
    clearMemoryPreviewCache();
    setCacheBytes(0);
    onToast(freed > 0 ? `Cleared ${formatBytes(freed)} cache` : "Cache already empty", "success");
  };

  const handlePickDownloadDir = async () => {
    const chosen = await open({ directory: true, multiple: false, defaultPath: downloadDir });
    if (typeof chosen === "string" && chosen.trim()) {
      await onDownloadDirChange(chosen);
      onToast("Download folder updated", "success");
    }
  };

  const user = authState.kind === "authorized" ? authState.user : null;

  const segments = breakdown
    ? [
        { label: "Photos", bytes: breakdown.photosBytes, color: "#38BDF8" },
        { label: "Videos", bytes: breakdown.videosBytes, color: "#818CF8" },
        { label: "Docs", bytes: breakdown.docsBytes, color: "#F59E0B" },
        { label: "Audio", bytes: breakdown.audioBytes, color: "#FB7185" },
        { label: "Vault", bytes: breakdown.vaultBytes, color: "#10B981" },
        { label: "Other", bytes: breakdown.otherBytes, color: "#94A3B8" },
      ].filter((s) => s.bytes > 0)
    : [];

  return (
    <div className="h-full overflow-y-auto px-8 py-7">
      <div className="mx-auto max-w-2xl">
        <h2 className="mb-6 text-2xl font-extrabold text-[var(--td-text)]">Settings</h2>

        {/* Borderless Account Header */}
        <div className="flex items-center gap-4 pb-6">
          <div className="relative flex h-14 w-14 shrink-0 items-center justify-center rounded-full bg-[var(--td-accent-soft)] text-xl font-extrabold text-[var(--td-accent)]">
            {(user?.firstName?.[0] ?? "T").toUpperCase()}
            <span
              className={`absolute bottom-0 right-0 h-3.5 w-3.5 rounded-full border-2 border-[var(--td-bg)] ${
                isConnected ? "bg-emerald-400" : "bg-amber-400"
              }`}
            />
          </div>
          <div className="min-w-0 flex-1">
            <h3 className="truncate text-lg font-bold text-[var(--td-text)]">
              {user?.firstName ?? "Offline Session"}
            </h3>
            <p className="tnum truncate text-xs text-[var(--td-text-secondary)]">
              {[user?.username ? `@${user.username}` : null, user?.phone]
                .filter(Boolean)
                .join(" · ") || "Not signed in"}
            </p>
            <span
              className={`mt-1 inline-flex items-center gap-1.5 rounded-full px-2.5 py-0.5 text-[11px] font-semibold ${
                isConnected
                  ? "bg-emerald-500/14 text-emerald-400"
                  : "bg-amber-500/14 text-amber-400"
              }`}
            >
              <span className={`h-1.5 w-1.5 rounded-full ${isConnected ? "bg-emerald-400" : "bg-amber-400"}`} />
              {isConnected ? "Connected" : "Offline"}
            </span>
          </div>
        </div>

        <hr className="border-[var(--td-border)]/60" />

        {/* STORAGE */}
        <section className="py-6">
          <h4 className="mb-3 text-[11px] font-bold uppercase tracking-widest text-[var(--td-text-muted)]">
            Storage
          </h4>
          <div>
            <p className="tnum text-3xl font-extrabold text-[var(--td-text)]">
              {formatBytes(breakdown?.totalBytes ?? 0)}
            </p>
            <p className="tnum text-xs text-[var(--td-text-muted)]">
              across {breakdown?.totalFiles ?? 0} files in Telegram Cloud
            </p>
          </div>

          <div className="mt-4 flex h-2.5 w-full gap-0.5 overflow-hidden rounded-md bg-[var(--td-surface)]">
            {segments.map((seg) => {
              const total = Math.max(1, breakdown?.totalBytes ?? 1);
              const pct = Math.max(2, (seg.bytes / total) * 100);
              return (
                <div
                  key={seg.label}
                  className="h-full rounded-md transition-all"
                  style={{ width: `${pct}%`, backgroundColor: seg.color }}
                />
              );
            })}
          </div>

          {segments.length > 0 && (
            <div className="mt-4 grid grid-cols-2 gap-x-8 gap-y-2">
              {segments.map((seg) => (
                <div key={seg.label} className="flex items-center justify-between text-xs">
                  <span className="flex items-center gap-2 font-medium text-[var(--td-text-secondary)]">
                    <span className="h-2 w-2 rounded-full" style={{ backgroundColor: seg.color }} />
                    {seg.label}
                  </span>
                  <span className="tnum font-semibold text-[var(--td-text)]">
                    {formatBytes(seg.bytes)}
                  </span>
                </div>
              ))}
            </div>
          )}

          <div className="mt-5 flex items-center justify-between border-t border-[var(--td-border)]/50 pt-4">
            <div>
              <p className="text-sm font-semibold text-[var(--td-text)]">Local Preview Cache</p>
              <p className="tnum text-xs text-[var(--td-text-muted)]">
                {formatBytes(cacheBytes)} stored on disk (max 64 MB)
              </p>
            </div>
            <button
              type="button"
              onClick={handleClearCache}
              className="flex items-center gap-1.5 rounded-full bg-[var(--td-accent-soft)] px-3.5 py-1.5 text-xs font-bold text-[var(--td-accent)] transition hover:brightness-110"
            >
              <Trash2 className="h-3.5 w-3.5" />
              Clear Cache
            </button>
          </div>
        </section>

        <hr className="border-[var(--td-border)]/60" />

        {/* APPEARANCE */}
        <section className="py-6">
          <h4 className="mb-3 text-[11px] font-bold uppercase tracking-widest text-[var(--td-text-muted)]">
            Appearance
          </h4>
          <div className="flex items-center justify-between">
            <div>
              <p className="text-sm font-semibold text-[var(--td-text)]">Theme</p>
              <p className="text-xs text-[var(--td-text-muted)]">Instant Obsidian Dark or Crisp Light</p>
            </div>
            <div className="flex rounded-xl bg-[var(--td-surface)] p-1">
              <button
                type="button"
                onClick={() => onThemeChange("dark")}
                className={`flex items-center gap-1.5 rounded-lg px-3 py-1.5 text-xs font-bold transition ${
                  theme === "dark"
                    ? "bg-[var(--td-card)] text-[var(--td-accent)] shadow-sm"
                    : "text-[var(--td-text-secondary)]"
                }`}
              >
                <Moon className="h-3.5 w-3.5" />
                Dark
              </button>
              <button
                type="button"
                onClick={() => onThemeChange("light")}
                className={`flex items-center gap-1.5 rounded-lg px-3 py-1.5 text-xs font-bold transition ${
                  theme === "light"
                    ? "bg-[var(--td-card)] text-[var(--td-accent)] shadow-sm"
                    : "text-[var(--td-text-secondary)]"
                }`}
              >
                <Sun className="h-3.5 w-3.5" />
                Light
              </button>
            </div>
          </div>

          <div className="mt-5 flex items-center justify-between border-t border-[var(--td-border)]/50 pt-4">
            <div className="min-w-0 pr-4">
              <p className="text-sm font-semibold text-[var(--td-text)]">Download Folder</p>
              <p className="truncate text-xs text-[var(--td-text-muted)]">{downloadDir}</p>
            </div>
            <button
              type="button"
              onClick={handlePickDownloadDir}
              className="flex shrink-0 items-center gap-1.5 rounded-full bg-[var(--td-surface)] px-3.5 py-1.5 text-xs font-bold text-[var(--td-text)] transition hover:brightness-110"
            >
              <FolderOpen className="h-3.5 w-3.5 text-[var(--td-accent)]" />
              Choose
            </button>
          </div>
        </section>

        <hr className="border-[var(--td-border)]/60" />

        {/* NETWORK */}
        <section className="py-6">
          <h4 className="mb-3 text-[11px] font-bold uppercase tracking-widest text-[var(--td-text-muted)]">
            Network
          </h4>
          <button
            type="button"
            onClick={onOpenProxy}
            className="flex w-full items-center justify-between py-2 text-left transition hover:opacity-85"
          >
            <div className="flex items-center gap-3">
              <Shield className={`h-4.5 w-4.5 ${proxy?.enabled ? "text-emerald-400" : "text-[var(--td-text-muted)]"}`} />
              <div>
                <p className="text-sm font-semibold text-[var(--td-text)]">SOCKS5 Proxy</p>
                <p className="text-xs text-[var(--td-text-muted)]">
                  {proxy?.enabled ? `${proxy.host}:${proxy.port}` : "Disabled"}
                </p>
              </div>
            </div>
            <span className="text-xs font-bold text-[var(--td-accent)]">Configure</span>
          </button>

          <button
            type="button"
            onClick={onEditApiKeys}
            className="mt-2 flex w-full items-center justify-between border-t border-[var(--td-border)]/50 pt-4 text-left transition hover:opacity-85"
          >
            <div className="flex items-center gap-3">
              <KeyRound className="h-4.5 w-4.5 text-[var(--td-text-muted)]" />
              <div>
                <p className="text-sm font-semibold text-[var(--td-text)]">Telegram API Credentials</p>
                <p className="tnum text-xs text-[var(--td-text-muted)]">
                  {apiId ? `API ID ${apiId}` : "Not configured"}
                </p>
              </div>
            </div>
            <span className="text-xs font-bold text-[var(--td-accent)]">Edit</span>
          </button>
        </section>

        <hr className="border-[var(--td-border)]/60" />

        {/* ABOUT */}
        <section className="py-6">
          <h4 className="mb-3 text-[11px] font-bold uppercase tracking-widest text-[var(--td-text-muted)]">
            About
          </h4>
          <div className="flex items-center justify-between py-2 text-sm">
            <span className="flex items-center gap-2 font-medium text-[var(--td-text)]">
              <Monitor className="h-4 w-4 text-[var(--td-text-muted)]" />
              TelegramDrive Desktop
            </span>
            <span className="tnum text-xs font-semibold text-[var(--td-text-secondary)]">
              v{version}
            </span>
          </div>

          <div className="mt-2 flex items-center justify-between border-t border-[var(--td-border)]/50 pt-4">
            <div>
              <div className="flex items-center gap-2">
                <p className="text-sm font-semibold text-[var(--td-text)]">Software Update</p>
                {updateInfo?.updateAvailable && (
                  <span className="tnum rounded-full bg-[var(--td-accent-soft)] px-2 py-0.5 text-[10px] font-bold text-[var(--td-accent)]">
                    v{updateInfo.latestVersion}
                  </span>
                )}
              </div>
              <p className="tnum text-xs text-[var(--td-text-muted)]">
                {checkingUpdate
                  ? "Checking GitHub Releases…"
                  : updateInfo?.updateAvailable
                    ? `Update available: v${updateInfo.latestVersion}`
                    : updateInfo
                      ? "You're up to date"
                      : `Current version v${version}`}
              </p>
            </div>
            {updateInfo?.updateAvailable ? (
              <button
                type="button"
                onClick={onOpenUpdateModal}
                className="flex shrink-0 items-center gap-1.5 rounded-full bg-[var(--td-accent)] px-3.5 py-1.5 text-xs font-bold text-slate-950 transition hover:brightness-110"
              >
                <Download className="h-3.5 w-3.5" />
                Install Update
              </button>
            ) : (
              <button
                type="button"
                onClick={onCheckUpdate}
                disabled={checkingUpdate}
                className="flex shrink-0 items-center gap-1.5 rounded-full bg-[var(--td-surface)] px-3.5 py-1.5 text-xs font-bold text-[var(--td-text)] transition hover:brightness-110 disabled:opacity-60"
              >
                <RefreshCw className={`h-3.5 w-3.5 text-[var(--td-accent)] ${checkingUpdate ? "animate-spin" : ""}`} />
                {checkingUpdate ? "Checking…" : "Check for Updates"}
              </button>
            )}
          </div>
        </section>

        {/* Bottom Destructive Sign Out Pill */}
        <button
          type="button"
          onClick={() => setConfirmSignOut(true)}
          className="mt-4 flex h-12 w-full items-center justify-center gap-2 rounded-full bg-rose-500/14 text-sm font-bold text-rose-400 transition hover:bg-rose-500/20"
        >
          <LogOut className="h-4 w-4" />
          Sign Out
        </button>

        {/* GitHub Octocat Footer */}
        <div className="mt-5 flex justify-center">
          <button
            type="button"
            onClick={() => openUrl("https://github.com/Mxxjid")}
            className="inline-flex items-center gap-2 rounded-full px-3 py-1.5 text-xs font-semibold text-[var(--td-text-muted)] transition hover:text-[var(--td-text)]"
          >
            <svg viewBox="0 0 24 24" className="h-4 w-4 fill-current" aria-hidden="true">
              <path d="M12 .5C5.65.5.5 5.65.5 12c0 5.08 3.29 9.39 7.86 10.91.58.11.79-.25.79-.55v-1.93c-3.2.69-3.87-1.54-3.87-1.54-.53-1.33-1.29-1.69-1.29-1.69-1.05-.72.08-.7.08-.7 1.16.08 1.77 1.19 1.77 1.19 1.03 1.77 2.71 1.26 3.36.96.11-.75.4-1.26.73-1.55-2.55-.29-5.23-1.27-5.23-5.68 0-1.25.45-2.28 1.18-3.08-.12-.29-.51-1.46.11-3.04 0 0 .96-.31 3.16 1.18a10.9 10.9 0 0 1 5.75 0c2.2-1.49 3.16-1.18 3.16-1.18.62 1.58.23 2.75.11 3.04.74.8 1.18 1.83 1.18 3.08 0 4.42-2.69 5.39-5.25 5.67.42.36.79 1.07.79 2.15v3.12c0 .31.21.67.8.55A11.51 11.51 0 0 0 23.5 12C23.5 5.65 18.35.5 12 .5Z" />
            </svg>
            github.com/Mxxjid
          </button>
        </div>
      </div>

      {confirmSignOut && (
        <div
          className="fixed inset-0 z-50 flex items-center justify-center bg-black/60 p-4 backdrop-blur-sm"
          onClick={() => setConfirmSignOut(false)}
        >
          <div
            onClick={(e) => e.stopPropagation()}
            className="w-full max-w-sm rounded-2xl border border-[var(--td-border)] bg-[var(--td-elevated)] p-6 shadow-2xl"
          >
            <h3 className="text-base font-bold text-[var(--td-text)]">Sign Out?</h3>
            <p className="mt-2 text-sm text-[var(--td-text-secondary)]">
              This signs out remotely from Telegram, locks your Vault, and removes the local session file.
            </p>
            <div className="mt-5 flex justify-end gap-2">
              <button
                type="button"
                onClick={() => setConfirmSignOut(false)}
                className="rounded-xl px-4 py-2 text-sm font-semibold text-[var(--td-text-secondary)] hover:bg-[var(--td-surface)]"
              >
                Cancel
              </button>
              <button
                type="button"
                onClick={async () => {
                  setConfirmSignOut(false);
                  await onSignOut();
                }}
                className="rounded-xl bg-rose-500 px-4 py-2 text-sm font-bold text-white hover:bg-rose-600"
              >
                Sign Out
              </button>
            </div>
          </div>
        </div>
      )}
    </div>
  );
}
