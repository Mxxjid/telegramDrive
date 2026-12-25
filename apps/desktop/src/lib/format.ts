import type { FileItem, FolderItem } from "../types";

const UNITS = ["B", "KB", "MB", "GB", "TB"];
const UUID_PREFIX = /^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}[_-]+/;

export function formatBytes(bytes: number): string {
  const safe = Math.max(0, bytes);
  if (safe < 1024) return `${safe} B`;
  let val = safe;
  let idx = 0;
  while (val >= 1024 && idx < UNITS.length - 1) {
    val /= 1024;
    idx++;
  }
  const fixed = val >= 100 ? 0 : val >= 10 ? 1 : 2;
  return `${val.toFixed(fixed)} ${UNITS[idx]}`;
}

export function formatSpeed(bps: number): string {
  return `${formatBytes(bps)}/s`;
}

export function cleanDisplayName(raw: string): string {
  const stripped = raw.trim().replace(UUID_PREFIX, "");
  return stripped || raw;
}

export function formatShortDate(epochSec: number): string {
  if (!epochSec || epochSec <= 0) return "";
  const d = new Date(epochSec * 1000);
  const sameYear = d.getFullYear() === new Date().getFullYear();
  return d.toLocaleDateString("en-US", {
    month: "short",
    day: "numeric",
    ...(sameYear ? {} : { year: "numeric" }),
  });
}

export function fileExtension(name: string): string {
  const clean = cleanDisplayName(name);
  const dot = clean.lastIndexOf(".");
  if (dot <= 0 || dot === clean.length - 1) return "";
  return clean.slice(dot + 1).toUpperCase().slice(0, 6);
}

export function isImageFile(file: FileItem): boolean {
  const m = file.mimeType.toLowerCase();
  const ext = fileExtension(file.name).toLowerCase();
  return (
    m.startsWith("image/") ||
    ["jpg", "jpeg", "png", "webp", "gif", "heic", "heif", "avif", "bmp"].includes(ext)
  );
}

export function isVideoFile(file: FileItem): boolean {
  const m = file.mimeType.toLowerCase();
  const ext = fileExtension(file.name).toLowerCase();
  return (
    m.startsWith("video/") ||
    ["mp4", "mkv", "mov", "webm", "avi", "m4v", "3gp"].includes(ext)
  );
}

export function isAudioFile(file: FileItem): boolean {
  const m = file.mimeType.toLowerCase();
  const ext = fileExtension(file.name).toLowerCase();
  return (
    m.startsWith("audio/") ||
    ["mp3", "flac", "m4a", "ogg", "opus", "wav", "aac"].includes(ext)
  );
}

export function excludedIdsForFolderMove(folderId: string, allFolders: FolderItem[]): Set<string> {
  const byParent = new Map<string | null, FolderItem[]>();
  for (const f of allFolders) {
    const arr = byParent.get(f.parentId) ?? [];
    arr.push(f);
    byParent.set(f.parentId, arr);
  }
  const excluded = new Set<string>([folderId]);
  const queue = [folderId];
  while (queue.length > 0) {
    const cur = queue.shift()!;
    for (const child of byParent.get(cur) ?? []) {
      if (!excluded.has(child.id)) {
        excluded.add(child.id);
        queue.push(child.id);
      }
    }
  }
  return excluded;
}

export function validateFolderName(raw: string): string | null {
  const t = raw.trim();
  if (!t) return "Folder name cannot be empty.";
  if (t === "." || t.includes("..")) return "Folder name cannot contain '..'.";
  if (t.includes("/") || t.includes("\\")) return "Folder name cannot contain path separators.";
  return null;
}

export function extractErrorMessage(err: unknown): string {
  if (typeof err === "string") return err;
  if (err && typeof err === "object" && "message" in err && typeof err.message === "string") {
    return err.message;
  }
  return "Something went wrong.";
}
