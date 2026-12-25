import { useEffect, useState } from "react";
import { Image as ImageIcon, RefreshCw } from "lucide-react";
import type { FileItem, MediaFilter } from "../types";
import { api } from "../lib/api";
import { cleanDisplayName, formatBytes } from "../lib/format";
import { Thumbnail } from "../components/Thumbnail";

const FILTERS: { id: MediaFilter; label: string }[] = [
  { id: "all", label: "All" },
  { id: "photos", label: "Photos" },
  { id: "videos", label: "Videos" },
  { id: "audio", label: "Audio" },
];

export function MediaView({
  refreshToken,
  onOpenLightbox,
  onSelectFile,
}: {
  refreshToken: number;
  onOpenLightbox: (file: FileItem) => void;
  onSelectFile: (file: FileItem) => void;
}) {
  const [filter, setFilter] = useState<MediaFilter>("all");
  const [items, setItems] = useState<FileItem[]>([]);
  const [loading, setLoading] = useState(true);

  const load = async (f: MediaFilter) => {
    setLoading(true);
    try {
      setItems(await api.listMediaFiles(f));
    } finally {
      setLoading(false);
    }
  };

  useEffect(() => {
    load(filter);
  }, [filter, refreshToken]);

  return (
    <div className="flex h-full flex-col">
      <header className="flex items-center justify-between border-b border-[var(--td-border)]/70 px-6 py-4">
        <div>
          <h2 className="text-lg font-extrabold text-[var(--td-text)]">Media</h2>
          <p className="tnum text-xs text-[var(--td-text-muted)]">{items.length} items</p>
        </div>

        <div className="flex items-center gap-3">
          <div className="flex rounded-2xl bg-[var(--td-surface)] p-1">
            {FILTERS.map((opt) => (
              <button
                key={opt.id}
                type="button"
                onClick={() => setFilter(opt.id)}
                className={`rounded-xl px-4 py-1.5 text-xs font-bold transition ${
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

      <div className="flex-1 overflow-y-auto px-6 py-5">
        {items.length === 0 ? (
          <div className="flex h-full flex-col items-center justify-center py-20 text-center">
            <ImageIcon className="mb-3 h-10 w-10 text-[var(--td-text-muted)]" />
            <p className="text-sm font-bold text-[var(--td-text)]">No media items yet</p>
            <p className="mt-1 text-xs text-[var(--td-text-muted)]">
              Photos, videos, and audio from Telegram appear here automatically.
            </p>
          </div>
        ) : (
          <div className="grid grid-cols-[repeat(auto-fill,minmax(160px,1fr))] gap-2.5">
            {items.map((item) => (
              <button
                key={item.id}
                type="button"
                onClick={() => {
                  if (item.mimeType.startsWith("image/")) onOpenLightbox(item);
                  else onSelectFile(item);
                }}
                className="group relative aspect-square overflow-hidden rounded-xl border border-[var(--td-border)]/60 bg-[var(--td-card)] text-left"
              >
                <Thumbnail file={item} className="h-full w-full" />
                <div className="absolute inset-x-0 bottom-0 bg-gradient-to-t from-black/75 via-black/30 to-transparent p-2 opacity-0 transition group-hover:opacity-100">
                  <p className="truncate text-[11px] font-semibold text-white">
                    {cleanDisplayName(item.name)}
                  </p>
                  <p className="tnum text-[10px] text-zinc-300">{formatBytes(item.sizeBytes)}</p>
                </div>
              </button>
            ))}
          </div>
        )}
      </div>
    </div>
  );
}
