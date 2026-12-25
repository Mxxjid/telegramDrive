import { useEffect, useState } from "react";
import {
  ArrowDown,
  ArrowUp,
  CheckCircle2,
  ChevronRight,
  Pause,
  Play,
  RotateCcw,
  Trash2,
  X,
} from "lucide-react";
import type { TransferItem } from "../types";
import { cleanDisplayName, formatBytes, formatSpeed } from "../lib/format";

interface TransferPillAndDrawerProps {
  transfers: TransferItem[];
  open: boolean;
  onOpenChange: (open: boolean) => void;
  onPause: (id: string) => void;
  onResume: (id: string) => void;
  onRetry: (id: string) => void;
  onCancel: (id: string) => void;
  onPauseAll: () => void;
  onClearCompleted: () => void;
}

export function TransferPillAndDrawer({
  transfers,
  open,
  onOpenChange,
  onPause,
  onResume,
  onRetry,
  onCancel,
  onPauseAll,
  onClearCompleted,
}: TransferPillAndDrawerProps) {
  const active = transfers.filter(
    (t) => t.status === "running" || t.status === "queued" || t.status === "rate_limited",
  );
  const paused = transfers.filter((t) => t.status === "paused");
  const failed = transfers.filter((t) => t.status === "failed");
  const completed = transfers.filter((t) => t.status === "completed");

  const [hadLive, setHadLive] = useState(false);
  const [showCompleteGrace, setShowCompleteGrace] = useState(false);

  useEffect(() => {
    if (active.length > 0 || paused.length > 0) {
      setHadLive(true);
      setShowCompleteGrace(false);
    } else if (hadLive && failed.length === 0 && completed.length > 0) {
      setHadLive(false);
      setShowCompleteGrace(true);
      const timer = window.setTimeout(() => setShowCompleteGrace(false), 3000);
      return () => window.clearTimeout(timer);
    } else if (completed.length === 0) {
      setHadLive(false);
      setShowCompleteGrace(false);
    }
  }, [active.length, paused.length, failed.length, completed.length, hadLive]);

  const showPill =
    active.length > 0 || paused.length > 0 || failed.length > 0 || showCompleteGrace;

  const progressPool = [...active, ...paused];
  const totalBytes = progressPool.reduce((acc, t) => acc + Math.max(0, t.totalBytes), 0);
  const doneBytes = progressPool.reduce((acc, t) => acc + Math.max(0, t.transferredBytes), 0);
  const pct = totalBytes > 0 ? Math.min(100, Math.round((doneBytes / totalBytes) * 100)) : 0;

  const pillLabel =
    active.length > 0
      ? `${active.every((t) => t.direction === "upload") ? "Uploading" : active.every((t) => t.direction === "download") ? "Downloading" : "Syncing"} ${active.length} file${active.length === 1 ? "" : "s"} · ${pct}%`
      : failed.length > 0
        ? `${failed.length} transfer${failed.length === 1 ? "" : "s"} failed`
        : paused.length > 0
          ? `${paused.length} paused`
          : "Transfers complete";

  const pillBorder =
    failed.length > 0 && active.length === 0
      ? "border-rose-500/40"
      : paused.length > 0 && active.length === 0
        ? "border-amber-500/40"
        : active.length === 0
          ? "border-emerald-500/40"
          : "border-sky-500/40";

  return (
    <>
      {showPill && !open && (
        <button
          type="button"
          onClick={() => onOpenChange(true)}
          className={`fixed bottom-5 right-6 z-40 w-72 overflow-hidden rounded-2xl border bg-[var(--td-elevated)]/95 text-left shadow-2xl backdrop-blur-md transition hover:scale-[1.01] ${pillBorder}`}
        >
          <div className="flex items-center gap-3 px-4 py-3">
            {active.length > 0 ? (
              <span className="h-2.5 w-2.5 shrink-0 animate-pulse rounded-full bg-[var(--td-accent)]" />
            ) : failed.length > 0 ? (
              <span className="h-2.5 w-2.5 shrink-0 rounded-full bg-[var(--td-error)]" />
            ) : paused.length > 0 ? (
              <span className="h-2.5 w-2.5 shrink-0 rounded-full bg-[var(--td-warning)]" />
            ) : (
              <CheckCircle2 className="h-4 w-4 shrink-0 text-[var(--td-success)]" />
            )}
            <span className="tnum flex-1 truncate text-xs font-bold text-[var(--td-text)]">
              {pillLabel}
            </span>
            <ChevronRight className="h-4 w-4 shrink-0 text-[var(--td-text-muted)]" />
          </div>
          {active.length > 0 && (
            <div className="h-0.5 w-full bg-[var(--td-surface)]">
              <div
                className="h-full bg-[var(--td-accent)] transition-all duration-200"
                style={{ width: `${Math.max(4, pct)}%` }}
              />
            </div>
          )}
        </button>
      )}

      {open && (
        <div className="fixed inset-0 z-50 flex justify-end bg-black/45 backdrop-blur-[2px]" onClick={() => onOpenChange(false)}>
          <aside
            onClick={(e) => e.stopPropagation()}
            className="flex h-full w-full max-w-md flex-col border-l border-[var(--td-border)] bg-[var(--td-elevated)] shadow-2xl"
          >
            <div className="flex items-center justify-between border-b border-[var(--td-border)] px-5 py-4">
              <div>
                <h3 className="text-base font-bold text-[var(--td-text)]">Transfers</h3>
                <p className="tnum text-xs text-[var(--td-text-muted)]">
                  {active.length} active · {completed.length} done
                </p>
              </div>
              <div className="flex items-center gap-1.5">
                {active.length > 0 && (
                  <button
                    type="button"
                    onClick={onPauseAll}
                    className="rounded-lg px-2.5 py-1.5 text-xs font-bold text-amber-400 transition hover:bg-amber-500/10"
                  >
                    Pause All
                  </button>
                )}
                {completed.length > 0 && (
                  <button
                    type="button"
                    onClick={onClearCompleted}
                    className="flex items-center gap-1 rounded-lg px-2.5 py-1.5 text-xs font-bold text-[var(--td-accent)] transition hover:bg-[var(--td-accent-soft)]"
                  >
                    <Trash2 className="h-3.5 w-3.5" />
                    Clear
                  </button>
                )}
                <button
                  type="button"
                  onClick={() => onOpenChange(false)}
                  className="rounded-lg p-1.5 text-[var(--td-text-muted)] transition hover:bg-[var(--td-surface)] hover:text-[var(--td-text)]"
                >
                  <X className="h-4 w-4" />
                </button>
              </div>
            </div>

            <div className="flex-1 divide-y divide-[var(--td-border)]/60 overflow-y-auto px-5">
              {transfers.length === 0 ? (
                <div className="flex h-full flex-col items-center justify-center py-12 text-center">
                  <CheckCircle2 className="mb-2 h-8 w-8 text-[var(--td-text-muted)]" />
                  <p className="text-sm font-semibold text-[var(--td-text-secondary)]">
                    No active or queued transfers
                  </p>
                </div>
              ) : (
                transfers.map((item) => {
                  const itemPct =
                    item.totalBytes > 0
                      ? Math.min(100, Math.round((item.transferredBytes / item.totalBytes) * 100))
                      : 0;
                  const meta =
                    item.status === "running"
                      ? `${formatBytes(item.transferredBytes)} / ${formatBytes(item.totalBytes)}${item.speedBytesPerSec > 0 ? ` · ${formatSpeed(item.speedBytesPerSec)}` : ""}`
                      : item.status === "paused"
                        ? `Paused · ${itemPct}%`
                        : item.status === "completed"
                          ? `${item.direction === "upload" ? "Uploaded" : "Saved"} · ${formatBytes(item.totalBytes)}`
                          : item.status === "failed"
                            ? item.lastError || "Failed"
                            : item.status === "rate_limited"
                              ? "FLOOD_WAIT · waiting…"
                              : item.status === "cancelled"
                                ? "Cancelled"
                                : `Queued · ${formatBytes(item.totalBytes)}`;

                  return (
                    <div key={item.id} className="py-3.5">
                      <div className="flex items-center gap-3">
                        <div
                          className={`flex h-9 w-9 shrink-0 items-center justify-center rounded-xl ${
                            item.status === "completed"
                              ? "bg-emerald-500/12 text-emerald-400"
                              : item.status === "failed"
                                ? "bg-rose-500/12 text-rose-400"
                                : item.status === "paused" || item.status === "rate_limited"
                                  ? "bg-amber-500/12 text-amber-400"
                                  : "bg-[var(--td-accent-soft)] text-[var(--td-accent)]"
                          }`}
                        >
                          {item.direction === "upload" ? (
                            <ArrowUp className="h-4 w-4" />
                          ) : (
                            <ArrowDown className="h-4 w-4" />
                          )}
                        </div>
                        <div className="min-w-0 flex-1">
                          <p className="truncate text-sm font-semibold text-[var(--td-text)]">
                            {cleanDisplayName(item.fileName)}
                          </p>
                          <p
                            className={`tnum truncate text-xs ${
                              item.status === "failed"
                                ? "text-rose-400"
                                : item.status === "rate_limited"
                                  ? "text-amber-400"
                                  : "text-[var(--td-text-muted)]"
                            }`}
                          >
                            {meta}
                          </p>
                        </div>
                        <div className="flex shrink-0 items-center gap-1">
                          {(item.status === "running" || item.status === "queued") && (
                            <>
                              <button
                                type="button"
                                title="Pause"
                                onClick={() => onPause(item.id)}
                                className="rounded-lg bg-[var(--td-surface)] p-1.5 text-[var(--td-text-secondary)] hover:text-[var(--td-text)]"
                              >
                                <Pause className="h-3.5 w-3.5" />
                              </button>
                              <button
                                type="button"
                                title="Cancel"
                                onClick={() => onCancel(item.id)}
                                className="rounded-lg bg-[var(--td-surface)] p-1.5 text-rose-400 hover:bg-rose-500/15"
                              >
                                <X className="h-3.5 w-3.5" />
                              </button>
                            </>
                          )}
                          {item.status === "paused" && (
                            <>
                              <button
                                type="button"
                                title="Resume"
                                onClick={() => onResume(item.id)}
                                className="rounded-lg bg-[var(--td-surface)] p-1.5 text-[var(--td-accent)]"
                              >
                                <Play className="h-3.5 w-3.5" />
                              </button>
                              <button
                                type="button"
                                title="Cancel"
                                onClick={() => onCancel(item.id)}
                                className="rounded-lg bg-[var(--td-surface)] p-1.5 text-rose-400 hover:bg-rose-500/15"
                              >
                                <X className="h-3.5 w-3.5" />
                              </button>
                            </>
                          )}
                          {(item.status === "failed" ||
                            item.status === "cancelled" ||
                            item.status === "rate_limited") && (
                            <button
                              type="button"
                              title="Retry"
                              onClick={() => onRetry(item.id)}
                              className="rounded-lg bg-[var(--td-surface)] p-1.5 text-[var(--td-accent)]"
                            >
                              <RotateCcw className="h-3.5 w-3.5" />
                            </button>
                          )}
                        </div>
                      </div>
                      {(item.status === "running" || item.status === "paused") && (
                        <div className="mt-2.5 h-1.5 w-full overflow-hidden rounded-full bg-[var(--td-surface)]">
                          <div
                            className={`h-full rounded-full transition-all duration-200 ${
                              item.status === "paused" ? "bg-amber-400" : "bg-[var(--td-accent)]"
                            }`}
                            style={{ width: `${Math.max(2, itemPct)}%` }}
                          />
                        </div>
                      )}
                    </div>
                  );
                })
              )}
            </div>
          </aside>
        </div>
      )}
    </>
  );
}
