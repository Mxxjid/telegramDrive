import { useEffect, useRef, useState } from "react";
import { open } from "@tauri-apps/plugin-dialog";
import {
  ChevronRight,
  Download,
  Folder,
  FolderInput,
  FolderPlus,
  Grid2x2,
  Info,
  List,
  MoreVertical,
  Pencil,
  Plus,
  RefreshCw,
  Search,
  Trash2,
  Upload,
} from "lucide-react";
import type {
  FileItem,
  FolderContents,
  FolderDeleteSummary,
  FolderItem,
  SortDir,
  SortField,
} from "../types";
import { api } from "../lib/api";
import { cleanDisplayName, extractErrorMessage, formatBytes, formatShortDate } from "../lib/format";
import { Thumbnail } from "../components/Thumbnail";
import { DropdownMenu, type DropdownOption } from "../components/DropdownMenu";
import {
  DeleteConfirmModal,
  FileDetailsModal,
  FolderNameModal,
  MoveModal,
} from "../components/Modals";

const SORT_OPTIONS: DropdownOption<"date:desc" | "name:asc" | "size:desc">[] = [
  { value: "date:desc", label: "Newest", subtitle: "Date modified" },
  { value: "name:asc", label: "Name A–Z", subtitle: "Alphabetical" },
  { value: "size:desc", label: "Largest", subtitle: "File size" },
];

interface DriveViewProps {
  contents: FolderContents;
  allFolders: FolderItem[];
  sortBy: SortField;
  sortDir: SortDir;
  syncing: boolean;
  onNavigate: (folderId: string | null) => void;
  onSortChange: (field: SortField, dir: SortDir) => void;
  onSync: () => Promise<void>;
  onRefresh: () => Promise<void>;
  onUploadPaths: (paths: string[]) => Promise<void>;
  onDownloadFile: (file: FileItem) => Promise<void>;
  onOpenLightbox: (file: FileItem) => void;
  onToast: (text: string, kind: "info" | "success" | "error") => void;
}

type ContextMenuState =
  | { x: number; y: number; kind: "folder"; folder: FolderItem }
  | { x: number; y: number; kind: "file"; file: FileItem };

export function DriveView({
  contents,
  allFolders,
  sortBy,
  sortDir,
  syncing,
  onNavigate,
  onSortChange,
  onSync,
  onRefresh,
  onUploadPaths,
  onDownloadFile,
  onOpenLightbox,
  onToast,
}: DriveViewProps) {
  const [viewMode, setViewMode] = useState<"grid" | "list">("grid");
  const [searchQuery, setSearchQuery] = useState("");
  const [searchResults, setSearchResults] = useState<FileItem[] | null>(null);
  const searchInputRef = useRef<HTMLInputElement>(null);

  const [addMenuOpen, setAddMenuOpen] = useState(false);
  const [newFolderOpen, setNewFolderOpen] = useState(false);
  const [renamingFolder, setRenamingFolder] = useState<FolderItem | null>(null);
  const [movingFolder, setMovingFolder] = useState<FolderItem | null>(null);
  const [deletingFolder, setDeletingFolder] = useState<{
    folder: FolderItem;
    stats: FolderDeleteSummary | null;
  } | null>(null);

  const [movingFile, setMovingFile] = useState<FileItem | null>(null);
  const [deletingFile, setDeletingFile] = useState<FileItem | null>(null);
  const [detailsFile, setDetailsFile] = useState<FileItem | null>(null);
  const [contextMenu, setContextMenu] = useState<ContextMenuState | null>(null);

  useEffect(() => {
    const onKey = (e: KeyboardEvent) => {
      if ((e.ctrlKey || e.metaKey) && e.key.toLowerCase() === "k") {
        e.preventDefault();
        searchInputRef.current?.focus();
      }
      if (e.key === "Escape") {
        setContextMenu(null);
        setAddMenuOpen(false);
      }
    };
    const onClick = () => setContextMenu(null);
    window.addEventListener("keydown", onKey);
    window.addEventListener("click", onClick);
    return () => {
      window.removeEventListener("keydown", onKey);
      window.removeEventListener("click", onClick);
    };
  }, []);

  useEffect(() => {
    const q = searchQuery.trim();
    if (!q) {
      setSearchResults(null);
      return;
    }
    const timer = window.setTimeout(() => {
      api
        .searchFiles(q)
        .then(setSearchResults)
        .catch(() => setSearchResults([]));
    }, 120);
    return () => window.clearTimeout(timer);
  }, [searchQuery]);

  const handlePickUpload = async () => {
    setAddMenuOpen(false);
    const picked = await open({ multiple: true, directory: false });
    if (!picked) return;
    const paths = Array.isArray(picked) ? picked : [picked];
    if (paths.length > 0) await onUploadPaths(paths);
  };

  const openDeleteFolder = async (folder: FolderItem) => {
    try {
      const stats = await api.getFolderStats(folder.id);
      setDeletingFolder({ folder, stats });
    } catch {
      setDeletingFolder({ folder, stats: null });
    }
  };

  const displayFiles = searchResults ?? contents.files;
  const displayFolders = searchResults ? [] : contents.folders;

  return (
    <div className="flex h-full flex-col">
      {/* Toolbar */}
      <header className="flex flex-wrap items-center gap-3 border-b border-[var(--td-border)]/70 px-6 py-3.5">
        <div className="flex min-w-0 flex-1 items-center gap-1 overflow-x-auto text-sm">
          <button
            type="button"
            onClick={() => {
              setSearchQuery("");
              onNavigate(null);
            }}
            className={`shrink-0 rounded-lg px-2 py-1 font-bold transition hover:bg-[var(--td-surface)] ${
              contents.breadcrumbs.length === 0 ? "text-[var(--td-text)]" : "text-[var(--td-accent)]"
            }`}
          >
            Drive
          </button>
          {contents.breadcrumbs.map((crumb, idx) => {
            const isLeaf = idx === contents.breadcrumbs.length - 1;
            return (
              <div key={crumb.id} className="flex shrink-0 items-center gap-1">
                <ChevronRight className="h-3.5 w-3.5 text-[var(--td-text-muted)]" />
                <button
                  type="button"
                  onClick={() => onNavigate(crumb.id)}
                  className={`rounded-lg px-2 py-1 font-semibold transition hover:bg-[var(--td-surface)] ${
                    isLeaf ? "text-[var(--td-text)]" : "text-[var(--td-accent)]"
                  }`}
                >
                  {crumb.name}
                </button>
              </div>
            );
          })}
        </div>

        {/* Search */}
        <div className="relative flex w-60 items-center rounded-full border border-[var(--td-border)] bg-[var(--td-card)] px-3 py-1.5 focus-within:border-[var(--td-accent)]">
          <Search className="h-3.5 w-3.5 shrink-0 text-[var(--td-text-muted)]" />
          <input
            ref={searchInputRef}
            type="text"
            value={searchQuery}
            onChange={(e) => setSearchQuery(e.target.value)}
            placeholder="Search files… (Ctrl+K)"
            className="w-full bg-transparent px-2 text-xs text-[var(--td-text)] outline-none placeholder:text-[var(--td-text-muted)]"
          />
        </div>

        {/* Sort */}
        <DropdownMenu
          value={`${sortBy}:${sortDir}` as "date:desc" | "name:asc" | "size:desc"}
          options={SORT_OPTIONS}
          onChange={(val) => {
            const [f, d] = val.split(":") as [SortField, SortDir];
            onSortChange(f, d);
          }}
        />

        {/* Grid/List */}
        <div className="flex rounded-xl bg-[var(--td-surface)] p-0.5">
          <button
            type="button"
            title="Grid view"
            onClick={() => setViewMode("grid")}
            className={`rounded-lg p-1.5 transition ${
              viewMode === "grid" ? "bg-[var(--td-card)] text-[var(--td-text)]" : "text-[var(--td-text-muted)]"
            }`}
          >
            <Grid2x2 className="h-3.5 w-3.5" />
          </button>
          <button
            type="button"
            title="List view"
            onClick={() => setViewMode("list")}
            className={`rounded-lg p-1.5 transition ${
              viewMode === "list" ? "bg-[var(--td-card)] text-[var(--td-text)]" : "text-[var(--td-text-muted)]"
            }`}
          >
            <List className="h-3.5 w-3.5" />
          </button>
        </div>

        {/* Sync */}
        <button
          type="button"
          title="Sync with Telegram"
          onClick={onSync}
          disabled={syncing}
          className="rounded-xl border border-[var(--td-border)] bg-[var(--td-card)] p-2 text-[var(--td-text-secondary)] transition hover:text-[var(--td-text)] disabled:opacity-50"
        >
          <RefreshCw className={`h-3.5 w-3.5 ${syncing ? "animate-spin text-[var(--td-accent)]" : ""}`} />
        </button>

        {/* + Add */}
        <div className="relative">
          <button
            type="button"
            onClick={(e) => {
              e.stopPropagation();
              setAddMenuOpen((v) => !v);
            }}
            className="flex items-center gap-1.5 rounded-xl bg-[var(--td-accent)] px-3.5 py-1.5 text-xs font-bold text-slate-950 transition hover:brightness-110"
          >
            <Plus className="h-4 w-4" />
            Add
          </button>
          {addMenuOpen && (
            <div
              onClick={(e) => e.stopPropagation()}
              className="absolute right-0 top-[calc(100%+6px)] z-30 w-44 rounded-2xl border border-[var(--td-border)] bg-[var(--td-elevated)] p-1.5 shadow-2xl"
            >
              <button
                type="button"
                onClick={handlePickUpload}
                className="flex w-full items-center gap-2.5 rounded-xl px-3 py-2 text-xs font-semibold text-[var(--td-text)] transition hover:bg-[var(--td-surface)]"
              >
                <Upload className="h-3.5 w-3.5 text-[var(--td-accent)]" />
                Upload Files
              </button>
              <button
                type="button"
                onClick={() => {
                  setAddMenuOpen(false);
                  setNewFolderOpen(true);
                }}
                className="flex w-full items-center gap-2.5 rounded-xl px-3 py-2 text-xs font-semibold text-[var(--td-text)] transition hover:bg-[var(--td-surface)]"
              >
                <FolderPlus className="h-3.5 w-3.5 text-emerald-400" />
                New Folder
              </button>
            </div>
          )}
        </div>
      </header>

      {/* Main Content */}
      <div className="flex-1 overflow-y-auto px-6 py-5">
        {displayFolders.length === 0 && displayFiles.length === 0 ? (
          <div className="flex h-full flex-col items-center justify-center py-20 text-center">
            <div className="mb-3 flex h-14 w-14 items-center justify-center rounded-2xl bg-[var(--td-surface)] text-[var(--td-text-muted)]">
              <Folder className="h-7 w-7" />
            </div>
            <h3 className="text-base font-bold text-[var(--td-text)]">
              {searchResults ? "No matches found" : "This folder is empty"}
            </h3>
            <p className="mt-1 max-w-sm text-xs text-[var(--td-text-muted)]">
              {searchResults
                ? `No files match "${searchQuery}".`
                : "Drag and drop files here or click + Add to upload directly to Telegram."}
            </p>
          </div>
        ) : viewMode === "grid" ? (
          <div className="space-y-6">
            {displayFolders.length > 0 && (
              <section>
                <h4 className="mb-2.5 text-[11px] font-bold uppercase tracking-widest text-[var(--td-text-muted)]">
                  Folders
                </h4>
                <div className="grid grid-cols-[repeat(auto-fill,minmax(168px,1fr))] gap-3">
                  {displayFolders.map((folder) => (
                    <div
                      key={folder.id}
                      onDoubleClick={() => onNavigate(folder.id)}
                      onClick={() => onNavigate(folder.id)}
                      onContextMenu={(e) => {
                        e.preventDefault();
                        e.stopPropagation();
                        setContextMenu({ x: e.clientX, y: e.clientY, kind: "folder", folder });
                      }}
                      className="group cursor-pointer overflow-hidden rounded-2xl border border-[var(--td-border)]/70 bg-[var(--td-card)] transition hover:border-[var(--td-accent)]/60"
                    >
                      <div className="flex aspect-[5/3] items-center justify-center bg-[var(--td-accent-soft)]">
                        <Folder className="h-11 w-11 text-[var(--td-accent)] transition-transform group-hover:scale-105" />
                      </div>
                      <div className="flex items-center justify-between gap-1 px-3 py-2.5">
                        <span className="truncate text-xs font-bold text-[var(--td-text)]">
                          {folder.name}
                        </span>
                        <button
                          type="button"
                          onClick={(e) => {
                            e.stopPropagation();
                            setContextMenu({ x: e.clientX, y: e.clientY, kind: "folder", folder });
                          }}
                          className="rounded-lg p-1 text-[var(--td-text-muted)] hover:bg-[var(--td-surface)] hover:text-[var(--td-text)]"
                        >
                          <MoreVertical className="h-3.5 w-3.5" />
                        </button>
                      </div>
                    </div>
                  ))}
                </div>
              </section>
            )}

            {displayFiles.length > 0 && (
              <section>
                <h4 className="mb-2.5 text-[11px] font-bold uppercase tracking-widest text-[var(--td-text-muted)]">
                  {searchResults ? `${displayFiles.length} Search Results` : "Files"}
                </h4>
                <div className="grid grid-cols-[repeat(auto-fill,minmax(168px,1fr))] gap-3">
                  {displayFiles.map((file) => (
                    <div
                      key={file.id}
                      onClick={() => {
                        if (file.mimeType.startsWith("image/")) onOpenLightbox(file);
                        else setDetailsFile(file);
                      }}
                      onContextMenu={(e) => {
                        e.preventDefault();
                        e.stopPropagation();
                        setContextMenu({ x: e.clientX, y: e.clientY, kind: "file", file });
                      }}
                      className="group cursor-pointer overflow-hidden rounded-2xl border border-[var(--td-border)]/70 bg-[var(--td-card)] transition hover:border-[var(--td-accent)]/60"
                    >
                      <Thumbnail file={file} className="aspect-[5/3] w-full" />
                      <div className="flex items-center justify-between gap-1 px-3 py-2.5">
                        <div className="min-w-0">
                          <p className="truncate text-xs font-semibold text-[var(--td-text)]">
                            {cleanDisplayName(file.name)}
                          </p>
                          <p className="tnum truncate text-[11px] text-[var(--td-text-muted)]">
                            {formatBytes(file.sizeBytes)}
                          </p>
                        </div>
                        <button
                          type="button"
                          onClick={(e) => {
                            e.stopPropagation();
                            setContextMenu({ x: e.clientX, y: e.clientY, kind: "file", file });
                          }}
                          className="shrink-0 rounded-lg p-1 text-[var(--td-text-muted)] hover:bg-[var(--td-surface)] hover:text-[var(--td-text)]"
                        >
                          <MoreVertical className="h-3.5 w-3.5" />
                        </button>
                      </div>
                    </div>
                  ))}
                </div>
              </section>
            )}
          </div>
        ) : (
          <div className="divide-y divide-[var(--td-border)]/50">
            {displayFolders.map((folder) => (
              <div
                key={folder.id}
                onClick={() => onNavigate(folder.id)}
                onContextMenu={(e) => {
                  e.preventDefault();
                  e.stopPropagation();
                  setContextMenu({ x: e.clientX, y: e.clientY, kind: "folder", folder });
                }}
                className="flex cursor-pointer items-center gap-3 rounded-xl px-3 py-2.5 transition hover:bg-[var(--td-surface)]/60"
              >
                <div className="flex h-9 w-9 items-center justify-center rounded-xl bg-[var(--td-accent-soft)] text-[var(--td-accent)]">
                  <Folder className="h-4.5 w-4.5" />
                </div>
                <span className="flex-1 truncate text-sm font-semibold text-[var(--td-text)]">
                  {folder.name}
                </span>
                <span className="text-xs text-[var(--td-text-muted)]">Folder</span>
                <button
                  type="button"
                  onClick={(e) => {
                    e.stopPropagation();
                    setContextMenu({ x: e.clientX, y: e.clientY, kind: "folder", folder });
                  }}
                  className="rounded-lg p-1.5 text-[var(--td-text-muted)] hover:bg-[var(--td-card)] hover:text-[var(--td-text)]"
                >
                  <MoreVertical className="h-4 w-4" />
                </button>
              </div>
            ))}
            {displayFiles.map((file) => (
              <div
                key={file.id}
                onClick={() => {
                  if (file.mimeType.startsWith("image/")) onOpenLightbox(file);
                  else setDetailsFile(file);
                }}
                onContextMenu={(e) => {
                  e.preventDefault();
                  e.stopPropagation();
                  setContextMenu({ x: e.clientX, y: e.clientY, kind: "file", file });
                }}
                className="flex cursor-pointer items-center gap-3 rounded-xl px-3 py-2.5 transition hover:bg-[var(--td-surface)]/60"
              >
                <Thumbnail file={file} compact className="h-9 w-9 shrink-0 rounded-xl" />
                <span className="flex-1 truncate text-sm font-medium text-[var(--td-text)]">
                  {cleanDisplayName(file.name)}
                </span>
                <span className="tnum w-24 text-right text-xs text-[var(--td-text-muted)]">
                  {formatBytes(file.sizeBytes)}
                </span>
                <span className="tnum w-20 text-right text-xs text-[var(--td-text-muted)]">
                  {formatShortDate(file.updatedAt)}
                </span>
                <button
                  type="button"
                  onClick={(e) => {
                    e.stopPropagation();
                    setContextMenu({ x: e.clientX, y: e.clientY, kind: "file", file });
                  }}
                  className="rounded-lg p-1.5 text-[var(--td-text-muted)] hover:bg-[var(--td-card)] hover:text-[var(--td-text)]"
                >
                  <MoreVertical className="h-4 w-4" />
                </button>
              </div>
            ))}
          </div>
        )}
      </div>

      {/* Floating Context Menu */}
      {contextMenu && (
        <div
          style={{
            left: Math.min(contextMenu.x, window.innerWidth - 190),
            top: Math.min(contextMenu.y, window.innerHeight - 200),
          }}
          onClick={(e) => e.stopPropagation()}
          className="fixed z-50 w-44 rounded-2xl border border-[var(--td-border)] bg-[var(--td-elevated)] p-1.5 shadow-2xl"
        >
          {contextMenu.kind === "folder" ? (
            <>
              <button
                type="button"
                onClick={() => {
                  setRenamingFolder(contextMenu.folder);
                  setContextMenu(null);
                }}
                className="flex w-full items-center gap-2.5 rounded-xl px-3 py-2 text-xs font-semibold text-[var(--td-text)] hover:bg-[var(--td-surface)]"
              >
                <Pencil className="h-3.5 w-3.5 text-[var(--td-accent)]" />
                Rename Folder
              </button>
              <button
                type="button"
                onClick={() => {
                  setMovingFolder(contextMenu.folder);
                  setContextMenu(null);
                }}
                className="flex w-full items-center gap-2.5 rounded-xl px-3 py-2 text-xs font-semibold text-[var(--td-text)] hover:bg-[var(--td-surface)]"
              >
                <FolderInput className="h-3.5 w-3.5 text-[var(--td-text-secondary)]" />
                Move Folder
              </button>
              <button
                type="button"
                onClick={() => {
                  openDeleteFolder(contextMenu.folder);
                  setContextMenu(null);
                }}
                className="flex w-full items-center gap-2.5 rounded-xl px-3 py-2 text-xs font-semibold text-rose-400 hover:bg-rose-500/12"
              >
                <Trash2 className="h-3.5 w-3.5" />
                Delete Folder
              </button>
            </>
          ) : (
            <>
              <button
                type="button"
                onClick={() => {
                  onDownloadFile(contextMenu.file);
                  setContextMenu(null);
                }}
                className="flex w-full items-center gap-2.5 rounded-xl px-3 py-2 text-xs font-semibold text-[var(--td-text)] hover:bg-[var(--td-surface)]"
              >
                <Download className="h-3.5 w-3.5 text-[var(--td-accent)]" />
                Download
              </button>
              <button
                type="button"
                onClick={() => {
                  setMovingFile(contextMenu.file);
                  setContextMenu(null);
                }}
                className="flex w-full items-center gap-2.5 rounded-xl px-3 py-2 text-xs font-semibold text-[var(--td-text)] hover:bg-[var(--td-surface)]"
              >
                <FolderInput className="h-3.5 w-3.5 text-[var(--td-text-secondary)]" />
                Move to folder
              </button>
              <button
                type="button"
                onClick={() => {
                  setDetailsFile(contextMenu.file);
                  setContextMenu(null);
                }}
                className="flex w-full items-center gap-2.5 rounded-xl px-3 py-2 text-xs font-semibold text-[var(--td-text)] hover:bg-[var(--td-surface)]"
              >
                <Info className="h-3.5 w-3.5 text-[var(--td-text-secondary)]" />
                Details
              </button>
              <button
                type="button"
                onClick={() => {
                  setDeletingFile(contextMenu.file);
                  setContextMenu(null);
                }}
                className="flex w-full items-center gap-2.5 rounded-xl px-3 py-2 text-xs font-semibold text-rose-400 hover:bg-rose-500/12"
              >
                <Trash2 className="h-3.5 w-3.5" />
                Delete
              </button>
            </>
          )}
        </div>
      )}

      {newFolderOpen && (
        <FolderNameModal
          title="New Folder"
          confirmLabel="Create"
          onClose={() => setNewFolderOpen(false)}
          onSubmit={async (name) => {
            await api.createFolder(contents.currentFolderId, name);
            onToast(`Created folder "${name}"`, "success");
            await onRefresh();
          }}
        />
      )}

      {renamingFolder && (
        <FolderNameModal
          title="Rename Folder"
          initialValue={renamingFolder.name}
          confirmLabel="Rename"
          onClose={() => setRenamingFolder(null)}
          onSubmit={async (name) => {
            await api.renameFolder(renamingFolder.id, name);
            onToast(`Renamed to ${name}`, "success");
            await onRefresh();
          }}
        />
      )}

      {movingFolder && (
        <MoveModal
          title="Move Folder"
          subtitle={movingFolder.name}
          currentParentId={movingFolder.parentId}
          movingFolderId={movingFolder.id}
          allFolders={allFolders}
          onClose={() => setMovingFolder(null)}
          onSelect={async (targetParentId) => {
            try {
              await api.moveFolder(movingFolder.id, targetParentId);
              onToast("Folder moved", "success");
              await onRefresh();
            } catch (err) {
              onToast(extractErrorMessage(err), "error");
            }
          }}
        />
      )}

      {deletingFolder && (
        <DeleteConfirmModal
          targetName={deletingFolder.folder.name}
          isFolder
          folderStats={deletingFolder.stats}
          onClose={() => setDeletingFolder(null)}
          onConfirm={async (deleteRemote) => {
            try {
              const summary = await api.deleteFolder(deletingFolder.folder.id, deleteRemote);
              onToast(
                summary.deletedFiles > 0
                  ? `Deleted folder & ${summary.deletedFiles} files`
                  : `Deleted "${deletingFolder.folder.name}"`,
                "success",
              );
              await onRefresh();
            } catch (err) {
              onToast(extractErrorMessage(err), "error");
            }
          }}
        />
      )}

      {movingFile && (
        <MoveModal
          title="Move to folder"
          subtitle={movingFile.name}
          currentParentId={movingFile.folderId}
          allFolders={allFolders}
          onClose={() => setMovingFile(null)}
          onSelect={async (targetFolderId) => {
            try {
              await api.moveFile(movingFile.id, targetFolderId);
              onToast("File moved", "success");
              await onRefresh();
            } catch (err) {
              onToast(extractErrorMessage(err), "error");
            }
          }}
        />
      )}

      {deletingFile && (
        <DeleteConfirmModal
          targetName={deletingFile.name}
          isFolder={false}
          onClose={() => setDeletingFile(null)}
          onConfirm={async (deleteRemote) => {
            try {
              await api.deleteFile(deletingFile.id, deleteRemote);
              onToast(`Deleted "${cleanDisplayName(deletingFile.name)}"`, "success");
              await onRefresh();
            } catch (err) {
              onToast(extractErrorMessage(err), "error");
            }
          }}
        />
      )}

      {detailsFile && (
        <FileDetailsModal
          file={detailsFile}
          onClose={() => setDetailsFile(null)}
          onDownload={() => onDownloadFile(detailsFile)}
          onMove={() => setMovingFile(detailsFile)}
          onDelete={() => setDeletingFile(detailsFile)}
        />
      )}
    </div>
  );
}
