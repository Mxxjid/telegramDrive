import { useEffect, useMemo, useState } from "react";
import { Download, FileText, MoreVertical, RefreshCw, Search } from "lucide-react";
import type { DocsFilter, FileItem } from "../types";
import { api } from "../lib/api";
import { cleanDisplayName, fileExtension, formatBytes, formatShortDate } from "../lib/format";
import { Thumbnail } from "../components/Thumbnail";

const FILTERS: { id: DocsFilter; label: string }[] = [
  { id: "all", label: "All" },
  { id: "pdf", label: "PDF" },
  { id: "archives", label: "Archives" },
  { id: "apps", label: "Apps" },
  { id: "other", label: "Other" },
];

export function DocsView({
  refreshToken,
  onDownloadFile,
  onSelectFile,
}: {
  refreshToken: number;
  onDownloadFile: (file: FileItem) => void;
  onSelectFile: (file: FileItem) => void;
}) {
  const [filter, setFilter] = useState<DocsFilter>("all");
  const [query, setQuery] = useState("");
  const [docs, setDocs] = useState<FileItem[]>([]);
  const [loading, setLoading] = useState(true);

  const load = async (f: DocsFilter) => {
    setLoading(true);
    try {
      setDocs(await api.listDocFiles(f));
    } finally {
      setLoading(false);
    }
  };

  useEffect(() => {
    load(filter);
  }, [filter, refreshToken]);

  const visible = useMemo(() => {
    const q = query.trim().toLowerCase();
    if (!q) return docs;
    return docs.filter((d) => d.name.toLowerCase().includes(q));
  }, [docs, query]);

  return (
    <div className="flex h-full flex-col">
      <header className="flex flex-wrap items-center justify-between gap-3 border-b border-[var(--td-border)]/70 px-6 py-4">
        <div>
          <h2 className="text-lg font-extrabold text-[var(--td-text)]">Docs</h2>
          <p className="tnum text-xs text-[var(--td-text-muted)]">{visible.length} documents</p>
        </div>

        <div className="flex flex-wrap items-center gap-2.5">
          <div className="flex w-52 items-center rounded-full border border-[var(--td-border)] bg-[var(--td-card)] px-3 py-1.5 focus-within:border-[var(--td-accent)]">
            <Search className="h-3.5 w-3.5 text-[var(--td-text-muted)]" />
            <input
              type="text"
              value={query}
              onChange={(e) => setQuery(e.target.value)}
              placeholder="Filter docs…"
              className="w-full bg-transparent px-2 text-xs text-[var(--td-text)] outline-none"
            />
          </div>

          <div className="flex rounded-2xl bg-[var(--td-surface)] p-1">
            {FILTERS.map((opt) => (
              <button
                key={opt.id}
                type="button"
                onClick={() => setFilter(opt.id)}
                className={`rounded-xl px-3.5 py-1.5 text-xs font-bold transition ${
                  filter === opt.id
                    ? "bg-[var(--td-card)] text-[var(--td-text)] shadow-sm"
                    : "text-[var(--td-text-secondary)] hover:text-[var(--td-text)]"
                }`}
              >
                {opt.label}
              </button>
            ))}
          </div>

          <button
            type="button"
            onClick={() => load(filter)}
            className="rounded-xl border border-[var(--td-border)] bg-[var(--td-card)] p-2 text-[var(--td-text-secondary)] hover:text-[var(--td-text)]"
          >
            <RefreshCw className={`h-3.5 w-3.5 ${loading ? "animate-spin" : ""}`} />
          </button>
        </div>
      </header>

      <div className="flex-1 overflow-y-auto px-6 py-4">
        {visible.length === 0 ? (
          <div className="flex h-full flex-col items-center justify-center py-20 text-center">
            <FileText className="mb-3 h-10 w-10 text-[var(--td-text-muted)]" />
            <p className="text-sm font-bold text-[var(--td-text)]">No documents found</p>
            <p className="mt-1 text-xs text-[var(--td-text-muted)]">
              PDFs, archives, APKs, code, and office files appear here automatically.
            </p>
          </div>
        ) : (
          <div className="divide-y divide-[var(--td-border)]/50">
            {visible.map((file) => {
              const ext = fileExtension(file.name);
              return (
                <div
                  key={file.id}
                  onClick={() => onSelectFile(file)}
                  className="flex cursor-pointer items-center gap-3.5 rounded-xl px-3 py-3 transition hover:bg-[var(--td-surface)]/60"
                >
                  <Thumbnail file={file} compact className="h-10 w-10 shrink-0 rounded-xl" />
                  <div className="min-w-0 flex-1">
                    <p className="truncate text-sm font-semibold text-[var(--td-text)]">
                      {cleanDisplayName(file.name)}
                    </p>
                    <p className="tnum text-xs text-[var(--td-text-muted)]">
                      {[ext, formatBytes(file.sizeBytes), formatShortDate(file.updatedAt)]
                        .filter(Boolean)
                        .join(" · ")}
                    </p>
                  </div>
                  <button
                    type="button"
                    title="Download"
                    onClick={(e) => {
                      e.stopPropagation();
                      onDownloadFile(file);
                    }}
                    className="rounded-lg bg-[var(--td-surface)] p-2 text-[var(--td-accent)] hover:brightness-110"
                  >
                    <Download className="h-3.5 w-3.5" />
                  </button>
                  <button
                    type="button"
                    title="Details"
                    onClick={(e) => {
                      e.stopPropagation();
                      onSelectFile(file);
                    }}
                    className="rounded-lg p-2 text-[var(--td-text-muted)] hover:bg-[var(--td-surface)] hover:text-[var(--td-text)]"
                  >
                    <MoreVertical className="h-4 w-4" />
                  </button>
                </div>
              );
            })}
          </div>
        )}
      </div>
    </div>
  );
}
