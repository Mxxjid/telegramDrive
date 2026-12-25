import { useEffect, useState } from "react";
import { open } from "@tauri-apps/plugin-dialog";
import {
  Download,
  Lock,
  LockOpen,
  ShieldCheck,
  Trash2,
  Upload,
} from "lucide-react";
import type { FileItem, VaultStatus } from "../types";
import { api } from "../lib/api";
import { cleanDisplayName, extractErrorMessage, formatBytes } from "../lib/format";
import { DeleteConfirmModal } from "../components/Modals";

export function VaultView({
  status,
  refreshToken,
  onStatusChange,
  onUploadPaths,
  onDownloadFile,
  onToast,
}: {
  status: VaultStatus;
  refreshToken: number;
  onStatusChange: (status: VaultStatus) => void;
  onUploadPaths: (paths: string[]) => Promise<void>;
  onDownloadFile: (file: FileItem) => Promise<void>;
  onToast: (text: string, kind: "info" | "success" | "error") => void;
}) {
  const [passphrase, setPassphrase] = useState("");
  const [confirmPassphrase, setConfirmPassphrase] = useState("");
  const [files, setFiles] = useState<FileItem[]>([]);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [deleting, setDeleting] = useState<FileItem | null>(null);

  const loadFiles = async () => {
    if (status !== "unlocked") {
      setFiles([]);
      return;
    }
    try {
      setFiles(await api.listVaultFiles());
    } catch {
      setFiles([]);
    }
  };

  useEffect(() => {
    loadFiles();
  }, [status, refreshToken]);

  const handleSetup = async (e: React.FormEvent) => {
    e.preventDefault();
    setError(null);
    if (passphrase.length < 6) {
      setError("Use at least 6 characters.");
      return;
    }
    if (passphrase !== confirmPassphrase) {
      setError("Passphrases do not match.");
      return;
    }
    setBusy(true);
    try {
      const next = await api.vaultSetup(passphrase);
      setPassphrase("");
      setConfirmPassphrase("");
      onStatusChange(next);
      onToast("Vault initialized (TDV1 AES-256-GCM)", "success");
    } catch (err) {
      setError(extractErrorMessage(err));
    } finally {
      setBusy(false);
    }
  };

  const handleUnlock = async (e: React.FormEvent) => {
    e.preventDefault();
    setError(null);
    if (!passphrase) {
      setError("Enter your Vault passphrase.");
      return;
    }
    setBusy(true);
    try {
      const next = await api.vaultUnlock(passphrase);
      setPassphrase("");
      onStatusChange(next);
      onToast("Vault unlocked", "success");
    } catch (err) {
      setError(extractErrorMessage(err));
    } finally {
      setBusy(false);
    }
  };

  const handleLock = async () => {
    const next = await api.vaultLock();
    onStatusChange(next);
    setFiles([]);
    onToast("Vault locked", "info");
  };

  const handleUpload = async () => {
    const picked = await open({ multiple: true, directory: false });
    if (!picked) return;
    const paths = Array.isArray(picked) ? picked : [picked];
    if (paths.length > 0) await onUploadPaths(paths);
  };

  if (status === "uninitialized" || status === "locked") {
    const isSetup = status === "uninitialized";
    return (
      <div className="flex h-full items-center justify-center p-6">
        <form
          onSubmit={isSetup ? handleSetup : handleUnlock}
          className="w-full max-w-md rounded-3xl border border-[var(--td-border)] bg-[var(--td-card)] p-8 text-center shadow-2xl"
        >
          <div className="mx-auto mb-4 flex h-16 w-16 items-center justify-center rounded-2xl bg-emerald-500/14 text-emerald-400">
            <Lock className="h-8 w-8" />
          </div>
          <h2 className="text-xl font-extrabold text-[var(--td-text)]">
            {isSetup ? "Set up Zero-Knowledge Vault" : "Vault Locked"}
          </h2>
          <p className="mt-1.5 text-xs text-[var(--td-text-secondary)]">
            Client-side TDV1 AES-256-GCM encryption derived with Argon2id.
          </p>

          <div className="mt-4 inline-flex items-center gap-1.5 rounded-full bg-emerald-500/12 px-3 py-1 text-[11px] font-bold text-emerald-400">
            <ShieldCheck className="h-3.5 w-3.5" />
            TDV1 · Zero-Knowledge
          </div>

          <div className="mt-6 space-y-3 text-left">
            <input
              autoFocus
              type="password"
              value={passphrase}
              onChange={(e) => {
                setPassphrase(e.target.value);
                setError(null);
              }}
              placeholder="Vault passphrase"
              className="w-full rounded-xl border border-[var(--td-border)] bg-[var(--td-bg)] px-3.5 py-2.5 text-sm text-[var(--td-text)] outline-none focus:border-emerald-400"
            />
            {isSetup && (
              <input
                type="password"
                value={confirmPassphrase}
                onChange={(e) => {
                  setConfirmPassphrase(e.target.value);
                  setError(null);
                }}
                placeholder="Confirm passphrase"
                className="w-full rounded-xl border border-[var(--td-border)] bg-[var(--td-bg)] px-3.5 py-2.5 text-sm text-[var(--td-text)] outline-none focus:border-emerald-400"
              />
            )}
          </div>

          {error && <p className="mt-3 text-xs font-semibold text-rose-400">{error}</p>}

          <button
            type="submit"
            disabled={busy}
            className="mt-5 w-full rounded-xl bg-emerald-500 py-3 text-sm font-bold text-slate-950 transition hover:bg-emerald-400 disabled:opacity-60"
          >
            {busy ? "Processing…" : isSetup ? "Initialize Vault" : "Unlock Vault"}
          </button>
        </form>
      </div>
    );
  }

  return (
    <div className="flex h-full flex-col">
      <header className="flex items-center justify-between border-b border-[var(--td-border)]/70 px-6 py-4">
        <div className="flex items-center gap-3">
          <h2 className="text-lg font-extrabold text-[var(--td-text)]">Vault</h2>
          <span className="inline-flex items-center gap-1.5 rounded-full bg-emerald-500/14 px-3 py-1 text-xs font-bold text-emerald-400">
            <LockOpen className="h-3.5 w-3.5" />
            Unlocked
          </span>
        </div>

        <div className="flex items-center gap-2">
          <button
            type="button"
            onClick={handleUpload}
            className="flex items-center gap-1.5 rounded-xl bg-emerald-500 px-3.5 py-1.5 text-xs font-bold text-slate-950 transition hover:bg-emerald-400"
          >
            <Upload className="h-3.5 w-3.5" />
            Encrypt & Upload
          </button>
          <button
            type="button"
            onClick={handleLock}
            className="flex items-center gap-1.5 rounded-xl border border-emerald-500/40 px-3 py-1.5 text-xs font-bold text-emerald-400 transition hover:bg-emerald-500/12"
          >
            <Lock className="h-3.5 w-3.5" />
            Lock
          </button>
        </div>
      </header>

      <div className="flex-1 overflow-y-auto px-6 py-5">
        {files.length === 0 ? (
          <div className="flex h-full flex-col items-center justify-center py-20 text-center">
            <ShieldCheck className="mb-3 h-11 w-11 text-emerald-400/70" />
            <p className="text-sm font-bold text-[var(--td-text)]">Your Vault is empty</p>
            <p className="mt-1 max-w-sm text-xs text-[var(--td-text-muted)]">
              Drag and drop files here or click Encrypt & Upload to protect them with TDV1 AES-256-GCM.
            </p>
          </div>
        ) : (
          <div className="divide-y divide-[var(--td-border)]/50">
            {files.map((file) => (
              <div
                key={file.id}
                className="flex items-center gap-3.5 rounded-xl px-3 py-3 transition hover:bg-[var(--td-surface)]/60"
              >
                <div className="flex h-10 w-10 items-center justify-center rounded-xl bg-emerald-500/14 text-emerald-400">
                  <Lock className="h-4.5 w-4.5" />
                </div>
                <div className="min-w-0 flex-1">
                  <p className="truncate text-sm font-semibold text-[var(--td-text)]">
                    {cleanDisplayName(file.name)}
                  </p>
                  <p className="tnum text-xs text-emerald-400">
                    {formatBytes(file.sizeBytes)} · TDV1
                  </p>
                </div>
                <button
                  type="button"
                  title="Decrypt & Download"
                  onClick={() => onDownloadFile(file)}
                  className="rounded-lg bg-[var(--td-surface)] p-2 text-[var(--td-accent)] hover:brightness-110"
                >
                  <Download className="h-3.5 w-3.5" />
                </button>
                <button
                  type="button"
                  title="Delete"
                  onClick={() => setDeleting(file)}
                  className="rounded-lg p-2 text-rose-400 hover:bg-rose-500/12"
                >
                  <Trash2 className="h-3.5 w-3.5" />
                </button>
              </div>
            ))}
          </div>
        )}
      </div>

      {deleting && (
        <DeleteConfirmModal
          targetName={deleting.name}
          isFolder={false}
          onClose={() => setDeleting(null)}
          onConfirm={async (deleteRemote) => {
            try {
              await api.deleteFile(deleting.id, deleteRemote);
              onToast(`Deleted "${cleanDisplayName(deleting.name)}"`, "success");
              await loadFiles();
            } catch (err) {
              onToast(extractErrorMessage(err), "error");
            }
          }}
        />
      )}
    </div>
  );
}
