import { useEffect, useState } from "react";
import {
  FileArchive,
  FileCode2,
  FileText,
  Film,
  Image as ImageIcon,
  Lock,
  Music,
  Package,
  Play,
} from "lucide-react";
import type { FileItem } from "../types";
import { loadFilePreviewUrl } from "../lib/api";
import { isAudioFile, isImageFile, isVideoFile } from "../lib/format";

interface ThumbnailProps {
  file: FileItem;
  className?: string;
  compact?: boolean;
}

export function Thumbnail({ file, className = "", compact = false }: ThumbnailProps) {
  const isImg = isImageFile(file);
  const isVid = isVideoFile(file);
  const isAud = isAudioFile(file);
  const canFetch = !file.isEncrypted && (isImg || isVid);
  const [url, setUrl] = useState<string | null>(null);

  useEffect(() => {
    let active = true;
    if (!canFetch) {
      setUrl(null);
      return;
    }
    loadFilePreviewUrl(file.id).then((res) => {
      if (active) setUrl(res);
    });
    return () => {
      active = false;
    };
  }, [file.id, canFetch]);

  const visual = getVisual(file, isImg, isVid, isAud);
  const Icon = visual.icon;

  return (
    <div
      className={`relative flex items-center justify-center overflow-hidden ${visual.bg} ${className}`}
    >
      {url ? (
        <>
          <img
            src={url}
            alt={file.name}
            loading="lazy"
            className="h-full w-full object-cover transition-transform duration-300 group-hover:scale-[1.03]"
          />
          {isVid && (
            <div className="absolute flex h-9 w-9 items-center justify-center rounded-full border border-white/30 bg-black/55 text-white backdrop-blur-sm">
              <Play className={`${compact ? "h-3.5 w-3.5" : "h-4 w-4"} fill-white`} />
            </div>
          )}
        </>
      ) : (
        <Icon className={`${compact ? "h-5 w-5" : "h-9 w-9"} ${visual.fg}`} />
      )}
    </div>
  );
}

function getVisual(file: FileItem, isImg: boolean, isVid: boolean, isAud: boolean) {
  if (file.isEncrypted) {
    return { icon: Lock, fg: "text-emerald-400", bg: "bg-emerald-500/12" };
  }
  if (isImg) {
    return { icon: ImageIcon, fg: "text-violet-400", bg: "bg-violet-500/12" };
  }
  if (isVid) {
    return { icon: Film, fg: "text-sky-400", bg: "bg-sky-500/12" };
  }
  if (isAud) {
    return { icon: Music, fg: "text-rose-400", bg: "bg-rose-500/12" };
  }
  switch (file.docKind) {
    case "pdf":
      return { icon: FileText, fg: "text-rose-400", bg: "bg-rose-500/12" };
    case "archives":
      return { icon: FileArchive, fg: "text-amber-400", bg: "bg-amber-500/12" };
    case "apps":
      return { icon: Package, fg: "text-emerald-400", bg: "bg-emerald-500/12" };
    case "code":
      return { icon: FileCode2, fg: "text-sky-400", bg: "bg-sky-500/12" };
    default:
      return { icon: FileText, fg: "text-blue-400", bg: "bg-blue-500/12" };
  }
}
