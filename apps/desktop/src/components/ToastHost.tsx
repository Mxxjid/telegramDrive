import { useEffect } from "react";
import { CheckCircle2, AlertCircle, Info } from "lucide-react";
import type { ToastMessage } from "../types";

interface ToastHostProps {
  toast: ToastMessage | null;
  onDismiss: () => void;
}

export function ToastHost({ toast, onDismiss }: ToastHostProps) {
  useEffect(() => {
    if (!toast) return;
    const ms = toast.kind === "error" ? 4000 : 2600;
    const timer = window.setTimeout(onDismiss, ms);
    return () => window.clearTimeout(timer);
  }, [toast, onDismiss]);

  if (!toast) return null;

  const accentClass =
    toast.kind === "success"
      ? "border-emerald-500/40 text-emerald-400"
      : toast.kind === "error"
        ? "border-rose-500/40 text-rose-400"
        : "border-sky-500/40 text-sky-400";

  const Icon =
    toast.kind === "success"
      ? CheckCircle2
      : toast.kind === "error"
        ? AlertCircle
        : Info;

  return (
    <div className="pointer-events-none fixed inset-x-0 top-4 z-[90] flex justify-center px-4">
      <button
        type="button"
        onClick={onDismiss}
        className={`pointer-events-auto flex max-w-md items-center gap-2.5 rounded-full border bg-[var(--td-elevated)]/95 px-4 py-2.5 text-sm font-semibold text-[var(--td-text)] shadow-xl backdrop-blur-md transition-all ${accentClass}`}
      >
        <Icon className="h-4 w-4 shrink-0" />
        <span className="truncate">{toast.text}</span>
      </button>
    </div>
  );
}
