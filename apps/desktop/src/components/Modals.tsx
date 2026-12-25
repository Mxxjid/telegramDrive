import { useEffect, useState } from "react";
import { Check, Folder, Home, X, Download, Trash2, FolderInput } from "lucide-react";
import type { FileItem, FolderDeleteSummary, FolderItem } from "../types";
import { loadFilePreviewUrl } from "../lib/api";
import {
  cleanDisplayName,
  excludedIdsForFolderMove,
  formatBytes,
  formatShortDate,
  validateFolderName,
} from "../lib/format";

export function FolderNameModal({
  title,
  initialValue = "",
  confirmLabel,
  onClose,
  onSubmit,
}: {
  title: string;
  initialValue?: string;
  confirmLabel: string;
  onClose: () => void;
  onSubmit: (name: string) => Promise<void>;
}) {
  const [name, setName] = useState(initialValue);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const validation = validateFolderName(name);

  const handleSubmit = async (e: React.FormEvent) => {
    e.preventDefault();
    if (validation) {
      setError(validation);
      return;
    }
    setBusy(true);
    setError(null);
    try {
      await onSubmit(name.trim());
      onClose();
    } catch (err) {
      setError(typeof err === "string" ? err : "Operation failed.");
    } finally {
      setBusy(false);
    }
  };

  return (
    <div className="fixed inset-0 z-50 flex items-center justify-center bg-black/60 p-4 backdrop-blur-sm" onClick={onClose}>
      <form
        onSubmit={handleSubmit}
        onClick={(e) => e.stopPropagation()}
        className="w-full max-w-sm rounded-2xl border border-[var(--td-border)] bg-[var(--td-elevated)] p-6 shadow-2xl"
      >
        <h3 className="mb-3 text-base font-bold text-[var(--td-text)]">{title}</h3>
        <input
          autoFocus
          type="text"
          value={name}
          onChange={(e) => {
            setName(e.target.value);
            setError(null);
          }}
          placeholder="Folder name"
          className="w-full rounded-xl border border-[var(--td-border)] bg-[var(--td-bg)] px-3.5 py-2.5 text-sm text-[var(--td-text)] outline-none focus:border-[var(--td-accent)]"
        />
        {(error || (name.length > 0 && validation)) && (
          <p className="mt-2 text-xs font-semibold text-[var(--td-error)]">{error || validation}</p>
        )}
        <div className="mt-5 flex justify-end gap-2">
          <button
            type="button"
            onClick={onClose}
            className="rounded-xl px-4 py-2 text-sm font-semibold text-[var(--td-text-secondary)] hover:bg-[var(--td-surface)]"
          >
            Cancel
          </button>
          <button
            type="submit"
            disabled={busy || Boolean(validation)}
            className="rounded-xl bg-[var(--td-accent)] px-4 py-2 text-sm font-bold text-slate-950 transition hover:brightness-110 disabled:opacity-50"
          >
            {busy ? "Saving…" : confirmLabel}
          </button>
        </div>
      </form>
    </div>
  );
}

export function MoveModal({
  title,
  subtitle,
  currentParentId,
  movingFolderId,
  allFolders,
  onClose,
  onSelect,
}: {
  title: string;
  subtitle: string;
  currentParentId: string | null;
  movingFolderId?: string;
  allFolders: FolderItem[];
  onClose: () => void;
  onSelect: (targetFolderId: string | null) => Promise<void>;
}) {
  const excluded = movingFolderId
    ? excludedIdsForFolderMove(movingFolderId, allFolders)
    : new Set<string>();
  const map = new Map(allFolders.map((f) => [f.id, f]));

  const pathOf = (folder: FolderItem) => {
    const parts: string[] = [];
    let cur = folder.parentId ? map.get(folder.parentId) : undefined;
    let guard = 0;
    while (cur && guard < 12) {
      parts.push(cur.name);
      cur = cur.parentId ? map.get(cur.parentId) : undefined;
      guard++;
    }
    return parts.length === 0 ? "Drive" : parts.reverse().join(" / ");
  };

  return (
    <div className="fixed inset-0 z-50 flex items-center justify-center bg-black/60 p-4 backdrop-blur-sm" onClick={onClose}>
      <div
        onClick={(e) => e.stopPropagation()}
        className="w-full max-w-md rounded-2xl border border-[var(--td-border)] bg-[var(--td-elevated)] p-5 shadow-2xl"
      >
        <div className="mb-3 flex items-center justify-between">
          <div className="min-w-0">
            <h3 className="text-base font-bold text-[var(--td-text)]">{title}</h3>
            <p className="truncate text-xs text-[var(--td-text-muted)]">{cleanDisplayName(subtitle)}</p>
          </div>
          <button
            type="button"
            onClick={onClose}
            className="rounded-lg p-1.5 text-[var(--td-text-muted)] hover:bg-[var(--td-surface)]"
          >
            <X className="h-4 w-4" />
          </button>
        </div>

        <div className="max-h-72 divide-y divide-[var(--td-border)]/50 overflow-y-auto">
          <button
            type="button"
            onClick={async () => {
              if (currentParentId !== null) await onSelect(null);
              onClose();
            }}
            className="flex w-full items-center gap-3 px-2 py-3 text-left transition hover:bg-[var(--td-surface)]/60"
          >
            <Home className={`h-4.5 w-4.5 ${currentParentId === null ? "text-[var(--td-accent)]" : "text-[var(--td-text-secondary)]"}`} />
            <span className="flex-1 text-sm font-semibold text-[var(--td-text)]">Drive (Root)</span>
            {currentParentId === null && <Check className="h-4 w-4 text-[var(--td-accent)]" />}
          </button>

          {allFolders.map((folder) => {
            const isCurrent = folder.id === currentParentId;
            const isDisabled = excluded.has(folder.id);
            return (
              <button
                key={folder.id}
                type="button"
                disabled={isDisabled}
                onClick={async () => {
                  if (!isCurrent) await onSelect(folder.id);
                  onClose();
                }}
                className={`flex w-full items-center gap-3 px-2 py-3 text-left transition ${
                  isDisabled ? "cursor-not-allowed opacity-40" : "hover:bg-[var(--td-surface)]/60"
                }`}
              >
                <Folder className={`h-4.5 w-4.5 ${isCurrent ? "text-[var(--td-accent)]" : "text-[var(--td-text-secondary)]"}`} />
                <div className="min-w-0 flex-1">
                  <p className="truncate text-sm font-semibold text-[var(--td-text)]">{folder.name}</p>
                  <p className="truncate text-xs text-[var(--td-text-muted)]">{pathOf(folder)}</p>
                </div>
                {isDisabled ? (
                  <span className="text-[11px] font-semibold text-[var(--td-text-muted)]">
                    {folder.id === movingFolderId ? "Self" : "Inside"}
                  </span>
                ) : isCurrent ? (
                  <Check className="h-4 w-4 text-[var(--td-accent)]" />
                ) : null}
              </button>
            );
          })}
        </div>
      </div>
    </div>
  );
}

export function DeleteConfirmModal({
  targetName,
  isFolder,
  folderStats,
  onClose,
  onConfirm,
}: {
  targetName: string;
  isFolder: boolean;
  folderStats?: FolderDeleteSummary | null;
  onClose: () => void;
  onConfirm: (deleteRemote: boolean) => Promise<void>;
}) {
  const [deleteRemote, setDeleteRemote] = useState(false);
  const [busy, setBusy] = useState(false);

  const summaryText = (() => {
    if (!isFolder) {
      return `Delete "${cleanDisplayName(targetName)}" from your local index?`;
    }
    const parts: string[] = [];
    if (folderStats && folderStats.subfolders > 0) {
      parts.push(`${folderStats.subfolders} subfolder${folderStats.subfolders === 1 ? "" : "s"}`);
    }
    if (folderStats && folderStats.deletedFiles > 0) {
      parts.push(`${folderStats.deletedFiles} file${folderStats.deletedFiles === 1 ? "" : "s"}`);
    }
    return parts.length > 0
      ? `Delete "${targetName}" along with ${parts.join(" and ")}?`
      : `Delete empty folder "${targetName}"?`;
  })();

  const hasRemoteTarget = !isFolder || (folderStats?.deletedFiles ?? 0) > 0;

  return (
    <div className="fixed inset-0 z-50 flex items-center justify-center bg-black/60 p-4 backdrop-blur-sm" onClick={onClose}>
      <div
        onClick={(e) => e.stopPropagation()}
        className="w-full max-w-sm rounded-2xl border border-[var(--td-border)] bg-[var(--td-elevated)] p-6 shadow-2xl"
      >
        <h3 className="text-base font-bold text-[var(--td-text)]">
          Delete {isFolder ? "Folder" : "File"}?
        </h3>
        <p className="mt-2 text-sm text-[var(--td-text-secondary)]">{summaryText}</p>
        {hasRemoteTarget && (
          <label className="mt-4 flex cursor-pointer items-center gap-2.5 rounded-xl bg-[var(--td-surface)] px-3 py-2.5 text-sm text-[var(--td-text)]">
            <input
              type="checkbox"
              checked={deleteRemote}
              onChange={(e) => setDeleteRemote(e.target.checked)}
              className="h-4 w-4 accent-rose-500"
            />
            Also delete {isFolder ? "files " : ""}from Telegram
          </label>
        )}
        <div className="mt-5 flex justify-end gap-2">
          <button
            type="button"
            onClick={onClose}
            className="rounded-xl px-4 py-2 text-sm font-semibold text-[var(--td-text-secondary)] hover:bg-[var(--td-surface)]"
          >
            Cancel
          </button>
          <button
            type="button"
            disabled={busy}
            onClick={async () => {
              setBusy(true);
              try {
                await onConfirm(deleteRemote);
                onClose();
              } finally {
                setBusy(false);
              }
            }}
            className="rounded-xl bg-rose-500 px-4 py-2 text-sm font-bold text-white transition hover:bg-rose-600 disabled:opacity-60"
          >
            {busy ? "Deleting…" : "Delete"}
          </button>
        </div>
      </div>
    </div>
  );
}

export function FileDetailsModal({
  file,
  onClose,
  onDownload,
  onMove,
  onDelete,
}: {
  file: FileItem;
  onClose: () => void;
  onDownload: () => void;
  onMove?: () => void;
  onDelete: () => void;
}) {
  return (
    <div className="fixed inset-0 z-50 flex items-center justify-center bg-black/60 p-4 backdrop-blur-sm" onClick={onClose}>
      <div
        onClick={(e) => e.stopPropagation()}
        className="w-full max-w-sm rounded-2xl border border-[var(--td-border)] bg-[var(--td-elevated)] p-6 shadow-2xl"
      >
        <div className="mb-4 flex items-start justify-between gap-3">
          <div className="min-w-0">
            <h3 className="break-words text-base font-bold text-[var(--td-text)]">
              {cleanDisplayName(file.name)}
            </h3>
            <p className="mt-0.5 text-xs text-[var(--td-text-muted)]">{file.mimeType}</p>
          </div>
          <button
            type="button"
            onClick={onClose}
            className="rounded-lg p-1.5 text-[var(--td-text-muted)] hover:bg-[var(--td-surface)]"
          >
            <X className="h-4 w-4" />
          </button>
        </div>

        <div className="space-y-2 border-y border-[var(--td-border)]/70 py-3 text-sm">
          <div className="flex justify-between">
            <span className="text-[var(--td-text-muted)]">Size</span>
            <span className="tnum font-semibold text-[var(--td-text)]">{formatBytes(file.sizeBytes)}</span>
          </div>
          <div className="flex justify-between">
            <span className="text-[var(--td-text-muted)]">Updated</span>
            <span className="tnum font-semibold text-[var(--td-text)]">{formatShortDate(file.updatedAt) || "—"}</span>
          </div>
          <div className="flex justify-between">
            <span className="text-[var(--td-text-muted)]">Storage</span>
            <span className="font-semibold text-emerald-400">
              {file.isEncrypted ? "Encrypted TDV1" : file.hasManifest ? "Split (>2 GB)" : "Telegram Cloud"}
            </span>
          </div>
        </div>

        <div className="mt-4 flex flex-col gap-2">
          <button
            type="button"
            onClick={() => {
              onDownload();
              onClose();
            }}
            className="flex w-full items-center justify-center gap-2 rounded-xl bg-[var(--td-accent)] py-2.5 text-sm font-bold text-slate-950 transition hover:brightness-110"
          >
            <Download className="h-4 w-4" />
            Download
          </button>
          {onMove && (
            <button
              type="button"
              onClick={() => {
                onMove();
                onClose();
              }}
              className="flex w-full items-center justify-center gap-2 rounded-xl bg-[var(--td-surface)] py-2.5 text-sm font-semibold text-[var(--td-text)] transition hover:brightness-110"
            >
              <FolderInput className="h-4 w-4" />
              Move to folder
            </button>
          )}
          <button
            type="button"
            onClick={() => {
              onDelete();
              onClose();
            }}
            className="flex w-full items-center justify-center gap-2 rounded-xl bg-rose-500/12 py-2.5 text-sm font-bold text-rose-400 transition hover:bg-rose-500/20"
          >
            <Trash2 className="h-4 w-4" />
            Delete
          </button>
        </div>
      </div>
    </div>
  );
}

export function LightboxModal({
  file,
  onClose,
  onDownload,
}: {
  file: FileItem;
  onClose: () => void;
  onDownload: () => void;
}) {
  const [url, setUrl] = useState<string | null>(null);

  useEffect(() => {
    let active = true;
    loadFilePreviewUrl(file.id).then((res) => {
      if (active) setUrl(res);
    });
    const onKey = (e: KeyboardEvent) => {
      if (e.key === "Escape") onClose();
    };
    window.addEventListener("keydown", onKey);
    return () => {
      active = false;
      window.removeEventListener("keydown", onKey);
    };
  }, [file.id, onClose]);

  return (
    <div
      className="fixed inset-0 z-[70] flex flex-col bg-black/95"
      onClick={onClose}
    >
      <div
        className="flex items-center justify-between px-6 py-4"
        onClick={(e) => e.stopPropagation()}
      >
        <div className="min-w-0">
          <p className="truncate text-sm font-bold text-white">{cleanDisplayName(file.name)}</p>
          <p className="tnum text-xs text-zinc-400">{formatBytes(file.sizeBytes)}</p>
        </div>
        <div className="flex items-center gap-2">
          <button
            type="button"
            onClick={onDownload}
            className="flex items-center gap-1.5 rounded-full bg-white/10 px-4 py-1.5 text-xs font-bold text-white transition hover:bg-white/20"
          >
            <Download className="h-3.5 w-3.5" />
            Download
          </button>
          <button
            type="button"
            onClick={onClose}
            className="rounded-full bg-white/10 p-2 text-white transition hover:bg-white/20"
          >
            <X className="h-4 w-4" />
          </button>
        </div>
      </div>

      <div className="flex flex-1 items-center justify-center p-6">
        {url ? (
          <img
            src={url}
            alt={file.name}
            onClick={(e) => e.stopPropagation()}
            className="max-h-full max-w-full rounded-lg object-contain shadow-2xl"
          />
        ) : (
          <p className="text-sm text-zinc-400">Preview loading or unavailable offline…</p>
        )}
      </div>
    </div>
  );
}
