import { useMemo, useState } from "react";
import { openUrl } from "@tauri-apps/plugin-opener";
import {
  ArrowLeft,
  ChevronDown,
  ExternalLink,
  KeyRound,
  Search,
  Shield,
  Cloud,
} from "lucide-react";
import type { AuthState, ProxyConfig } from "../types";
import {
  COUNTRIES,
  normalizeE164,
  splitPastedInternational,
  type CountryOption,
} from "../lib/countries";
import { extractErrorMessage } from "../lib/format";

interface AuthViewProps {
  hasApiCredentials: boolean;
  savedApiId: number | null;
  authState: AuthState;
  proxy: ProxyConfig | null;
  onOpenProxy: () => void;
  onSaveApiKeys: (apiId: number, apiHash: string) => Promise<void>;
  onConnect: () => Promise<AuthState>;
  onRequestCode: (e164: string) => Promise<AuthState>;
  onSubmitCode: (code: string) => Promise<AuthState>;
  onSubmitPassword: (password: string) => Promise<AuthState>;
  onToast: (text: string, kind: "info" | "success" | "error") => void;
}

export function AuthView({
  hasApiCredentials,
  savedApiId,
  authState,
  proxy,
  onOpenProxy,
  onSaveApiKeys,
  onConnect,
  onRequestCode,
  onSubmitCode,
  onSubmitPassword,
  onToast,
}: AuthViewProps) {
  const [editingApi, setEditingApi] = useState(!hasApiCredentials);
  const [apiIdInput, setApiIdInput] = useState(savedApiId ? String(savedApiId) : "");
  const [apiHashInput, setApiHashInput] = useState("");

  const [country, setCountry] = useState<CountryOption>(COUNTRIES[0]);
  const [countryOpen, setCountryOpen] = useState(false);
  const [countrySearch, setCountrySearch] = useState("");
  const [localPhone, setLocalPhone] = useState("");

  const [code, setCode] = useState("");
  const [password, setPassword] = useState("");
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);

  const step: "api" | "phone" | "verify" =
    editingApi || !hasApiCredentials
      ? "api"
      : authState.kind === "awaitingCode" || authState.kind === "awaitingPassword"
        ? "verify"
        : "phone";

  const filteredCountries = useMemo(() => {
    const q = countrySearch.trim().toLowerCase();
    if (!q) return COUNTRIES;
    return COUNTRIES.filter(
      (c) => c.name.toLowerCase().includes(q) || c.dial.includes(q) || c.code.toLowerCase().includes(q),
    );
  }, [countrySearch]);

  const handleSaveApi = async (e: React.FormEvent) => {
    e.preventDefault();
    setError(null);
    const id = Number(apiIdInput.trim());
    const hash = apiHashInput.trim();
    if (!Number.isInteger(id) || id <= 0) {
      setError("Enter a valid numeric API ID.");
      return;
    }
    if (hash.length < 16) {
      setError("Enter the 32-character API Hash from my.telegram.org/apps.");
      return;
    }
    setBusy(true);
    try {
      await onSaveApiKeys(id, hash);
      await onConnect();
      setEditingApi(false);
      onToast("API keys saved", "success");
    } catch (err) {
      setError(extractErrorMessage(err));
    } finally {
      setBusy(false);
    }
  };

  const handlePhoneChange = (val: string) => {
    setError(null);
    const split = splitPastedInternational(val);
    if (split) {
      setCountry(split.country);
      setLocalPhone(split.local);
      return;
    }
    setLocalPhone(val);
  };

  const handleRequestCode = async (e: React.FormEvent) => {
    e.preventDefault();
    setError(null);
    const e164 = normalizeE164(country.dial, localPhone);
    const digits = e164.replace(/\D/g, "");
    if (digits.length < 7 || digits.length > 15) {
      setError("Enter a valid phone number.");
      return;
    }
    setBusy(true);
    try {
      await onConnect();
      await onRequestCode(e164);
      onToast(`Code sent to ${e164}`, "info");
    } catch (err) {
      setError(extractErrorMessage(err));
    } finally {
      setBusy(false);
    }
  };

  const handleVerifyCode = async (e: React.FormEvent) => {
    e.preventDefault();
    setError(null);
    if (code.trim().length < 4) {
      setError("Enter the login code sent by Telegram.");
      return;
    }
    setBusy(true);
    try {
      const next = await onSubmitCode(code.trim());
      if (next.kind === "awaitingPassword") {
        onToast("Two-step password required", "info");
      } else if (next.kind === "authorized") {
        onToast(`Welcome back, ${next.user.firstName}`, "success");
      }
    } catch (err) {
      setError(extractErrorMessage(err));
    } finally {
      setBusy(false);
    }
  };

  const handleVerifyPassword = async (e: React.FormEvent) => {
    e.preventDefault();
    setError(null);
    if (!password) {
      setError("Enter your 2FA cloud password.");
      return;
    }
    setBusy(true);
    try {
      const next = await onSubmitPassword(password);
      setPassword("");
      if (next.kind === "authorized") {
        onToast(`Signed in as ${next.user.firstName}`, "success");
      }
    } catch (err) {
      setError(extractErrorMessage(err));
    } finally {
      setBusy(false);
    }
  };

  return (
    <div className="relative flex h-full w-full items-center justify-center overflow-y-auto bg-[var(--td-bg)] p-6">
      <button
        type="button"
        onClick={onOpenProxy}
        className="absolute right-6 top-6 flex items-center gap-2 rounded-full border border-[var(--td-border)] bg-[var(--td-card)] px-3.5 py-1.5 text-xs font-semibold text-[var(--td-text-secondary)] transition hover:border-[var(--td-accent)] hover:text-[var(--td-text)]"
      >
        <Shield className={`h-3.5 w-3.5 ${proxy?.enabled ? "text-emerald-400" : ""}`} />
        {proxy?.enabled ? `${proxy.host}:${proxy.port}` : "Proxy"}
      </button>

      <div className="w-full max-w-md rounded-3xl border border-[var(--td-border)] bg-[var(--td-card)] p-8 shadow-2xl">
        <div className="mb-6 flex flex-col items-center text-center">
          <div className="mb-3 flex h-14 w-14 items-center justify-center rounded-2xl bg-[var(--td-accent-soft)] text-[var(--td-accent)]">
            <Cloud className="h-7 w-7" />
          </div>
          <h1 className="text-2xl font-extrabold tracking-tight text-[var(--td-text)]">
            TelegramDrive
          </h1>
          <p className="mt-1 text-xs font-semibold uppercase tracking-widest text-[var(--td-text-muted)]">
            {step === "api" ? "Step 1 of 3 · API Setup" : step === "phone" ? "Step 2 of 3 · Sign In" : "Step 3 of 3 · Verify"}
          </p>
        </div>

        {step === "api" && (
          <form onSubmit={handleSaveApi} className="space-y-4">
            <div className="space-y-2 rounded-2xl bg-[var(--td-surface)] p-4 text-xs text-[var(--td-text-secondary)]">
              <p className="font-bold text-[var(--td-text)]">Personal Telegram API keys</p>
              <ol className="list-inside list-decimal space-y-1">
                <li>Open my.telegram.org and sign in.</li>
                <li>Select <strong>API development tools</strong> and create an app.</li>
                <li>Paste your numeric <strong>api_id</strong> and <strong>api_hash</strong> below.</li>
              </ol>
              <button
                type="button"
                onClick={() => openUrl("https://my.telegram.org/apps")}
                className="mt-2 inline-flex items-center gap-1.5 rounded-full bg-[var(--td-accent-soft)] px-3 py-1.5 text-xs font-bold text-[var(--td-accent)] transition hover:brightness-110"
              >
                Open my.telegram.org
                <ExternalLink className="h-3 w-3" />
              </button>
            </div>

            <div>
              <label className="mb-1 block text-xs font-semibold text-[var(--td-text-secondary)]">API ID</label>
              <input
                type="text"
                inputMode="numeric"
                value={apiIdInput}
                onChange={(e) => setApiIdInput(e.target.value.replace(/\D/g, ""))}
                placeholder="12345678"
                className="tnum w-full rounded-xl border border-[var(--td-border)] bg-[var(--td-bg)] px-3.5 py-2.5 text-sm text-[var(--td-text)] outline-none focus:border-[var(--td-accent)]"
              />
            </div>

            <div>
              <label className="mb-1 block text-xs font-semibold text-[var(--td-text-secondary)]">API Hash</label>
              <input
                type="text"
                value={apiHashInput}
                onChange={(e) => setApiHashInput(e.target.value)}
                placeholder="0123456789abcdef0123456789abcdef"
                className="w-full rounded-xl border border-[var(--td-border)] bg-[var(--td-bg)] px-3.5 py-2.5 font-mono text-xs text-[var(--td-text)] outline-none focus:border-[var(--td-accent)]"
              />
            </div>

            {error && <p className="text-xs font-semibold text-[var(--td-error)]">{error}</p>}

            <button
              type="submit"
              disabled={busy}
              className="w-full rounded-xl bg-[var(--td-accent)] py-3 text-sm font-bold text-slate-950 transition hover:brightness-110 disabled:opacity-60"
            >
              {busy ? "Connecting…" : "Save & Continue"}
            </button>
          </form>
        )}

        {step === "phone" && (
          <form onSubmit={handleRequestCode} className="space-y-4">
            <div className="relative">
              <label className="mb-1.5 block text-xs font-semibold text-[var(--td-text-secondary)]">
                Phone Number
              </label>
              <div className="flex gap-2">
                <button
                  type="button"
                  onClick={() => setCountryOpen((o) => !o)}
                  className="flex shrink-0 items-center gap-1.5 rounded-xl border border-[var(--td-border)] bg-[var(--td-bg)] px-3 py-2.5 text-sm font-semibold text-[var(--td-text)] transition hover:border-[var(--td-accent)]"
                >
                  <span>{country.flag}</span>
                  <span className="tnum">{country.dial}</span>
                  <ChevronDown className="h-3.5 w-3.5 text-[var(--td-text-muted)]" />
                </button>
                <input
                  autoFocus
                  type="tel"
                  value={localPhone}
                  onChange={(e) => handlePhoneChange(e.target.value)}
                  placeholder="912 345 6789"
                  className="tnum flex-1 rounded-xl border border-[var(--td-border)] bg-[var(--td-bg)] px-3.5 py-2.5 text-sm text-[var(--td-text)] outline-none focus:border-[var(--td-accent)]"
                />
              </div>

              {countryOpen && (
                <div className="absolute left-0 right-0 top-[calc(100%+6px)] z-30 rounded-2xl border border-[var(--td-border)] bg-[var(--td-elevated)] p-2 shadow-2xl">
                  <div className="mb-2 flex items-center gap-2 rounded-xl bg-[var(--td-bg)] px-2.5 py-1.5">
                    <Search className="h-3.5 w-3.5 text-[var(--td-text-muted)]" />
                    <input
                      autoFocus
                      type="text"
                      value={countrySearch}
                      onChange={(e) => setCountrySearch(e.target.value)}
                      placeholder="Search country…"
                      className="w-full bg-transparent text-xs text-[var(--td-text)] outline-none"
                    />
                  </div>
                  <div className="max-h-52 overflow-y-auto">
                    {filteredCountries.map((c) => (
                      <button
                        key={c.code}
                        type="button"
                        onClick={() => {
                          setCountry(c);
                          setCountryOpen(false);
                          setCountrySearch("");
                        }}
                        className="flex w-full items-center gap-2.5 rounded-lg px-2.5 py-1.5 text-left text-xs transition hover:bg-[var(--td-surface)]"
                      >
                        <span>{c.flag}</span>
                        <span className="flex-1 truncate font-semibold text-[var(--td-text)]">{c.name}</span>
                        <span className="tnum text-[var(--td-text-muted)]">{c.dial}</span>
                      </button>
                    ))}
                  </div>
                </div>
              )}
            </div>

            {error && <p className="text-xs font-semibold text-[var(--td-error)]">{error}</p>}

            <button
              type="submit"
              disabled={busy}
              className="w-full rounded-xl bg-[var(--td-accent)] py-3 text-sm font-bold text-slate-950 transition hover:brightness-110 disabled:opacity-60"
            >
              {busy ? "Requesting Code…" : "Send Verification Code"}
            </button>

            <button
              type="button"
              onClick={() => setEditingApi(true)}
              className="flex w-full items-center justify-center gap-1.5 py-1 text-xs font-semibold text-[var(--td-text-muted)] transition hover:text-[var(--td-text)]"
            >
              <KeyRound className="h-3.5 w-3.5" />
              Edit API Keys
            </button>
          </form>
        )}

        {step === "verify" && authState.kind === "awaitingCode" && (
          <form onSubmit={handleVerifyCode} className="space-y-4">
            <p className="text-center text-xs text-[var(--td-text-secondary)]">
              Enter the code Telegram sent to <strong className="tnum text-[var(--td-text)]">{authState.phone}</strong>
            </p>
            <input
              autoFocus
              type="text"
              inputMode="numeric"
              value={code}
              onChange={(e) => {
                setError(null);
                setCode(e.target.value.replace(/\D/g, ""));
              }}
              placeholder="12345"
              className="tnum w-full rounded-xl border border-[var(--td-border)] bg-[var(--td-bg)] px-4 py-3 text-center text-lg font-bold tracking-[0.3em] text-[var(--td-text)] outline-none focus:border-[var(--td-accent)]"
            />
            {error && <p className="text-xs font-semibold text-[var(--td-error)]">{error}</p>}
            <button
              type="submit"
              disabled={busy}
              className="w-full rounded-xl bg-[var(--td-accent)] py-3 text-sm font-bold text-slate-950 transition hover:brightness-110 disabled:opacity-60"
            >
              {busy ? "Verifying…" : "Verify & Sign In"}
            </button>
            <button
              type="button"
              onClick={() => setEditingApi(false)}
              className="flex w-full items-center justify-center gap-1 text-xs font-semibold text-[var(--td-text-muted)] hover:text-[var(--td-text)]"
            >
              <ArrowLeft className="h-3.5 w-3.5" />
              Back
            </button>
          </form>
        )}

        {step === "verify" && authState.kind === "awaitingPassword" && (
          <form onSubmit={handleVerifyPassword} className="space-y-4">
            <p className="text-center text-xs text-[var(--td-text-secondary)]">
              Two-step verification enabled
              {authState.hint ? ` · Hint: ${authState.hint}` : ""}
            </p>
            <input
              autoFocus
              type="password"
              value={password}
              onChange={(e) => {
                setError(null);
                setPassword(e.target.value);
              }}
              placeholder="Cloud password"
              className="w-full rounded-xl border border-[var(--td-border)] bg-[var(--td-bg)] px-3.5 py-2.5 text-sm text-[var(--td-text)] outline-none focus:border-[var(--td-accent)]"
            />
            {error && <p className="text-xs font-semibold text-[var(--td-error)]">{error}</p>}
            <button
              type="submit"
              disabled={busy}
              className="w-full rounded-xl bg-[var(--td-accent)] py-3 text-sm font-bold text-slate-950 transition hover:brightness-110 disabled:opacity-60"
            >
              {busy ? "Signing In…" : "Unlock Account"}
            </button>
          </form>
        )}
      </div>
    </div>
  );
}
