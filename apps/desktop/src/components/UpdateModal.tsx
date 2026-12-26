import { useEffect, useState } from "react";
import { listen } from "@tauri-apps/api/event";
import { openUrl } from "@tauri-apps/plugin-opener";
import {
  CheckCircle2,
  Download,
  ExternalLink,
  RefreshCw,
  X,
} from "lucide-react";
import type { UpdateCheckResult, UpdateProgressEvent } from "../types";
import { api } from "../lib/api";
import { extractErrorMessage, formatBytes } from "../lib/format";

interface UpdateModalProps {
  update: UpdateCheckResult;
  onClose: () => void;
  onToast: (text: string, kind: "info" | "success" | "error") => void;
}

export function UpdateModal({ update, onClose, onToast }: UpdateModalProps) {
  const [stage, setStage] = useState<"idle" | "downloading" | "installing" | "installed" | "fallback">("idle");
  const [progress, setProgress] = useState<UpdateProgressEvent | null>(null);
  const [error, setError] = useState<string | null>(null);

  const isWindows =
    update.platform === "windows" || (update.assetName?.toLowerCase().endsWith(".exe") ?? false);

  useEffect(() => {
    const unlisten = listen<UpdateProgressEvent>("update:progress", (event) => {
      setProgress(event.payload);
      if (event.payload.stage === "downloading") setStage("downloading");
      if (event.payload.stage === "installing") setStage("installing");
      if (event.payload.stage === "done") setStage("installed");
    });
    return () => {
      unlisten.then((fn) => fn());
    };
  }, []);

  const handleInstall = async () => {
    if (!update.assetUrl || !update.assetName) {
      openUrl(update.releaseUrl);
      return;
    }
    setError(null);
    setStage("downloading");
    try {
      const res = await api.downloadAndInstallUpdate(update.assetUrl, update.assetName);
      if (res.installed) {
        setStage("installed");
        onToast(
          isWindows
            ? "Launching installer — app will close to finish updating..."
            : "Update installed — ready to restart",
          "success",
        );
      } else if (res.fallbackOpened) {
        setStage("fallback");
        onToast(res.message, "info");
      }
    } catch (err) {
      setStage("idle");
      setError(extractErrorMessage(err));
    }
  };

  const totalBytes = progress?.totalBytes || update.assetSize;
  const pct =
    totalBytes > 0 && progress
      ? Math.min(100, Math.round((progress.downloadedBytes / totalBytes) * 100))
      : 0;

  return (
    <div
      className="fixed inset-0 z-[80] flex items-center justify-center bg-black/60 p-4 backdrop-blur-sm"
      onClick={() => {
        if (stage !== "downloading" && stage !== "installing") onClose();
      }}
    >
      <div
        onClick={(e) => e.stopPropagation()}
        className="w-full max-w-md rounded-2xl border border-[var(--td-border)] bg-[var(--td-elevated)] p-6 shadow-2xl"
      >
        <div className="mb-4 flex items-start justify-between gap-3">
          <div>
            <span className="inline-flex items-center gap-1.5 rounded-full bg-[var(--td-accent-soft)] px-2.5 py-0.5 text-[11px] font-bold text-[var(--td-accent)]">
              Update Available
            </span>
            <h3 className="tnum mt-2 text-lg font-extrabold text-[var(--td-text)]">
              TelegramDrive v{update.latestVersion}
            </h3>
            <p className="tnum text-xs text-[var(--td-text-muted)]">
              Current v{update.currentVersion}
              {update.assetSize > 0 ? ` · ${formatBytes(update.assetSize)}` : ""}
            </p>
          </div>
          {stage !== "downloading" && stage !== "installing" && (
            <button
              type="button"
              onClick={onClose}
              className="rounded-lg p-1.5 text-[var(--td-text-muted)] hover:bg-[var(--td-surface)]"
            >
              <X className="h-4 w-4" />
            </button>
          )}
        </div>

        {update.releaseNotes.trim() && (
          <div className="mb-4 max-h-40 overflow-y-auto whitespace-pre-wrap rounded-xl bg-[var(--td-surface)] p-3.5 text-xs leading-relaxed text-[var(--td-text-secondary)]">
            {update.releaseNotes.trim()}
          </div>
        )}

        {(stage === "downloading" || stage === "installing") && (
          <div className="mb-4 space-y-2 rounded-xl bg-[var(--td-surface)] p-3.5">
            <div className="flex items-center justify-between text-xs font-semibold text-[var(--td-text)]">
              <span className="flex items-center gap-2">
                <RefreshCw className="h-3.5 w-3.5 animate-spin text-[var(--td-accent)]" />
                {stage === "downloading"
                  ? `Downloading ${formatBytes(progress?.downloadedBytes ?? 0)}${totalBytes > 0 ? ` / ${formatBytes(totalBytes)}` : ""}…`
                  : isWindows
                    ? "Launching installer…"
                    : "Waiting for system authorization…"}
              </span>
              {stage === "downloading" && totalBytes > 0 && (
                <span className="tnum text-[var(--td-accent)]">{pct}%</span>
              )}
            </div>
            <div className="h-2 w-full overflow-hidden rounded-full bg-[var(--td-bg)]">
              <div
                className={`h-full rounded-full bg-[var(--td-accent)] transition-all duration-200 ${
                  stage === "installing" ? "w-full animate-pulse" : ""
                }`}
                style={stage === "downloading" ? { width: `${Math.max(4, pct)}%` } : undefined}
              />
            </div>
          </div>
        )}

        {stage === "installed" && (
          <div className="mb-4 flex items-center gap-2.5 rounded-xl bg-emerald-500/12 p-3.5 text-xs font-semibold text-emerald-400">
            <CheckCircle2 className="h-4 w-4 shrink-0" />
            {isWindows
              ? "Launching installer — app will close to finish updating..."
              : `Update installed! Restart TelegramDrive to launch v${update.latestVersion}.`}
          </div>
        )}

        {stage === "fallback" && (
          <div className="mb-4 rounded-xl bg-[var(--td-accent-soft)] p-3.5 text-xs font-semibold text-[var(--td-text)]">
            Opened the downloaded package in your system installer.
          </div>
        )}

        {error && (
          <p className="mb-4 rounded-xl bg-rose-500/12 p-3 text-xs font-semibold text-rose-400">
            {error}
          </p>
        )}

        <div className="flex items-center justify-between gap-2">
          <button
            type="button"
            onClick={() => openUrl(update.releaseUrl)}
            className="inline-flex items-center gap-1.5 rounded-xl px-3 py-2 text-xs font-semibold text-[var(--td-text-secondary)] transition hover:bg-[var(--td-surface)] hover:text-[var(--td-text)]"
          >
            Open Release Page
            <ExternalLink className="h-3 w-3" />
          </button>

          <div className="flex items-center gap-2">
            {stage === "installed" ? (
              isWindows ? null : (
                <button
                  type="button"
                  onClick={() => api.relaunchApp()}
                  className="rounded-xl bg-emerald-500 px-4 py-2 text-xs font-bold text-slate-950 transition hover:bg-emerald-400"
                >
                  Restart Now
                </button>
              )
            ) : (
              <>
                {stage !== "downloading" && stage !== "installing" && (
                  <button
                    type="button"
                    onClick={onClose}
                    className="rounded-xl px-3.5 py-2 text-xs font-semibold text-[var(--td-text-secondary)] hover:bg-[var(--td-surface)]"
                  >
                    Later
                  </button>
                )}
                {stage === "idle" && (
                  <button
                    type="button"
                    onClick={handleInstall}
                    className="inline-flex items-center gap-1.5 rounded-xl bg-[var(--td-accent)] px-4 py-2 text-xs font-bold text-slate-950 transition hover:brightness-110"
                  >
                    <Download className="h-3.5 w-3.5" />
                    {isWindows ? "Download & Run Installer" : "Download & Install"}
                  </button>
                )}
              </>
            )}
          </div>
        </div>
      </div>
    </div>
  );
}
