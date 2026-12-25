import { useState } from "react";
import { Shield, X } from "lucide-react";
import type { ProxyConfig } from "../types";

interface ProxyModalProps {
  current: ProxyConfig | null;
  onClose: () => void;
  onSave: (proxy: ProxyConfig | null) => Promise<void>;
}

export function ProxyModal({ current, onClose, onSave }: ProxyModalProps) {
  const [enabled, setEnabled] = useState(current?.enabled ?? false);
  const [host, setHost] = useState(current?.host ?? "");
  const [port, setPort] = useState(String(current?.port ?? 1080));
  const [username, setUsername] = useState(current?.username ?? "");
  const [password, setPassword] = useState(current?.password ?? "");
  const [saving, setSaving] = useState(false);
  const [error, setError] = useState<string | null>(null);

  const handleSubmit = async (e: React.FormEvent) => {
    e.preventDefault();
    setError(null);
    const parsedPort = Number(port);
    if (enabled) {
      if (!host.trim()) {
        setError("Proxy host is required.");
        return;
      }
      if (!Number.isInteger(parsedPort) || parsedPort < 1 || parsedPort > 65535) {
        setError("Port must be between 1 and 65535.");
        return;
      }
    }
    setSaving(true);
    try {
      await onSave(
        enabled
          ? {
              enabled: true,
              host: host.trim(),
              port: parsedPort,
              username: username.trim() || null,
              password: password || null,
            }
          : null,
      );
      onClose();
    } catch (err) {
      setError(typeof err === "string" ? err : "Failed to save proxy.");
    } finally {
      setSaving(false);
    }
  };

  return (
    <div
      className="fixed inset-0 z-50 flex items-center justify-center bg-black/60 p-4 backdrop-blur-sm"
      onClick={onClose}
    >
      <form
        onSubmit={handleSubmit}
        onClick={(e) => e.stopPropagation()}
        className="w-full max-w-md rounded-2xl border border-[var(--td-border)] bg-[var(--td-elevated)] p-6 shadow-2xl"
      >
        <div className="mb-5 flex items-center justify-between">
          <div className="flex items-center gap-2.5">
            <div className="flex h-9 w-9 items-center justify-center rounded-xl bg-[var(--td-accent-soft)] text-[var(--td-accent)]">
              <Shield className="h-4.5 w-4.5" />
            </div>
            <div>
              <h3 className="text-base font-bold text-[var(--td-text)]">SOCKS5 Proxy</h3>
              <p className="text-xs text-[var(--td-text-muted)]">Applied directly to MTProto transport</p>
            </div>
          </div>
          <button
            type="button"
            onClick={onClose}
            className="rounded-lg p-1.5 text-[var(--td-text-muted)] transition hover:bg-[var(--td-surface)] hover:text-[var(--td-text)]"
          >
            <X className="h-4 w-4" />
          </button>
        </div>

        <label className="mb-4 flex cursor-pointer items-center justify-between rounded-xl bg-[var(--td-surface)] px-3.5 py-2.5">
          <span className="text-sm font-semibold text-[var(--td-text)]">Enable SOCKS5 Proxy</span>
          <input
            type="checkbox"
            checked={enabled}
            onChange={(e) => setEnabled(e.target.checked)}
            className="h-4 w-4 accent-[var(--td-accent)]"
          />
        </label>

        <div className={`space-y-3 transition-opacity ${enabled ? "opacity-100" : "opacity-50"}`}>
          <div className="grid grid-cols-3 gap-2.5">
            <div className="col-span-2">
              <label className="mb-1 block text-xs font-semibold text-[var(--td-text-secondary)]">Host</label>
              <input
                type="text"
                value={host}
                onChange={(e) => setHost(e.target.value)}
                disabled={!enabled}
                placeholder="127.0.0.1"
                className="w-full rounded-xl border border-[var(--td-border)] bg-[var(--td-bg)] px-3 py-2 text-sm text-[var(--td-text)] outline-none focus:border-[var(--td-accent)]"
              />
            </div>
            <div>
              <label className="mb-1 block text-xs font-semibold text-[var(--td-text-secondary)]">Port</label>
              <input
                type="text"
                value={port}
                onChange={(e) => setPort(e.target.value.replace(/\D/g, ""))}
                disabled={!enabled}
                placeholder="1080"
                className="tnum w-full rounded-xl border border-[var(--td-border)] bg-[var(--td-bg)] px-3 py-2 text-sm text-[var(--td-text)] outline-none focus:border-[var(--td-accent)]"
              />
            </div>
          </div>
          <div className="grid grid-cols-2 gap-2.5">
            <div>
              <label className="mb-1 block text-xs font-semibold text-[var(--td-text-secondary)]">
                Username <span className="text-[var(--td-text-muted)]">(opt)</span>
              </label>
              <input
                type="text"
                value={username}
                onChange={(e) => setUsername(e.target.value)}
                disabled={!enabled}
                className="w-full rounded-xl border border-[var(--td-border)] bg-[var(--td-bg)] px-3 py-2 text-sm text-[var(--td-text)] outline-none focus:border-[var(--td-accent)]"
              />
            </div>
            <div>
              <label className="mb-1 block text-xs font-semibold text-[var(--td-text-secondary)]">
                Password <span className="text-[var(--td-text-muted)]">(opt)</span>
              </label>
              <input
                type="password"
                value={password}
                onChange={(e) => setPassword(e.target.value)}
                disabled={!enabled}
                className="w-full rounded-xl border border-[var(--td-border)] bg-[var(--td-bg)] px-3 py-2 text-sm text-[var(--td-text)] outline-none focus:border-[var(--td-accent)]"
              />
            </div>
          </div>
        </div>

        {error && <p className="mt-3 text-xs font-semibold text-[var(--td-error)]">{error}</p>}

        <div className="mt-5 flex justify-end gap-2">
          <button
            type="button"
            onClick={onClose}
            className="rounded-xl px-4 py-2 text-sm font-semibold text-[var(--td-text-secondary)] transition hover:bg-[var(--td-surface)]"
          >
            Cancel
          </button>
          <button
            type="submit"
            disabled={saving}
            className="rounded-xl bg-[var(--td-accent)] px-4 py-2 text-sm font-bold text-slate-950 transition hover:brightness-110 disabled:opacity-60"
          >
            {saving ? "Saving…" : "Save Proxy"}
          </button>
        </div>
      </form>
    </div>
  );
}
