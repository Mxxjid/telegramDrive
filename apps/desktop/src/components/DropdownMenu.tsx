import { useEffect, useRef, useState } from "react";
import { Check, ChevronDown } from "lucide-react";

export interface DropdownOption<T extends string> {
  value: T;
  label: string;
  subtitle?: string;
}

interface DropdownMenuProps<T extends string> {
  value: T;
  options: DropdownOption<T>[];
  onChange: (value: T) => void;
  className?: string;
  align?: "left" | "right";
}

/**
 * Custom theme-aware dropdown menu replacing native WebKitGTK `<select>` elements
 * so Obsidian Dark and Crisp Light palettes render consistently across Linux desktops.
 */
export function DropdownMenu<T extends string>({
  value,
  options,
  onChange,
  className = "",
  align = "right",
}: DropdownMenuProps<T>) {
  const [open, setOpen] = useState(false);
  const rootRef = useRef<HTMLDivElement>(null);
  const active = options.find((o) => o.value === value) ?? options[0];

  useEffect(() => {
    if (!open) return;
    const onPointerDown = (e: MouseEvent) => {
      if (rootRef.current && !rootRef.current.contains(e.target as Node)) {
        setOpen(false);
      }
    };
    const onKeyDown = (e: KeyboardEvent) => {
      if (e.key === "Escape") setOpen(false);
    };
    window.addEventListener("mousedown", onPointerDown);
    window.addEventListener("keydown", onKeyDown);
    return () => {
      window.removeEventListener("mousedown", onPointerDown);
      window.removeEventListener("keydown", onKeyDown);
    };
  }, [open]);

  return (
    <div ref={rootRef} className={`relative ${className}`}>
      <button
        type="button"
        onClick={() => setOpen((v) => !v)}
        aria-haspopup="listbox"
        aria-expanded={open}
        className="flex h-8 items-center gap-2 rounded-xl border border-[var(--td-border)] bg-[var(--td-card)] px-3 text-xs font-semibold text-[var(--td-text)] transition hover:border-[var(--td-accent)]/60"
      >
        <span>{active?.label}</span>
        <ChevronDown
          className={`h-3.5 w-3.5 text-[var(--td-text-muted)] transition-transform duration-150 ${
            open ? "rotate-180 text-[var(--td-accent)]" : ""
          }`}
        />
      </button>

      {open && (
        <div
          role="listbox"
          className={`absolute top-[calc(100%+6px)] z-40 min-w-[188px] rounded-2xl border border-[var(--td-border)] bg-[var(--td-elevated)] p-1.5 shadow-2xl ${
            align === "right" ? "right-0" : "left-0"
          }`}
        >
          {options.map((opt) => {
            const selected = opt.value === value;
            return (
              <button
                key={opt.value}
                type="button"
                role="option"
                aria-selected={selected}
                onClick={() => {
                  onChange(opt.value);
                  setOpen(false);
                }}
                className={`flex w-full items-center justify-between gap-3 rounded-xl px-3 py-2 text-left transition ${
                  selected
                    ? "bg-[var(--td-accent-soft)]"
                    : "hover:bg-[var(--td-surface)]"
                }`}
              >
                <div className="min-w-0">
                  <p
                    className={`text-xs font-bold ${
                      selected ? "text-[var(--td-accent)]" : "text-[var(--td-text)]"
                    }`}
                  >
                    {opt.label}
                  </p>
                  {opt.subtitle && (
                    <p className="text-[11px] font-medium text-[var(--td-text-muted)]">
                      {opt.subtitle}
                    </p>
                  )}
                </div>
                {selected && <Check className="h-3.5 w-3.5 shrink-0 text-[var(--td-accent)]" />}
              </button>
            );
          })}
        </div>
      )}
    </div>
  );
}
