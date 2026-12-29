import { Download, Plus, Upload, X } from 'lucide-react';
import { useEffect, useRef, useState } from 'react';

export function FabMenu({
  onNewCounter,
  onImportJson,
  onExportJson
}: {
  onNewCounter: () => void;
  onImportJson: () => void;
  onExportJson: () => void;
}) {
  const [open, setOpen] = useState(false);
  const containerRef = useRef<HTMLDivElement>(null);

  useEffect(() => {
    if (!open) return;

    const handlePointerDown = (e: MouseEvent) => {
      if (containerRef.current && !containerRef.current.contains(e.target as Node)) {
        setOpen(false);
      }
    };
    const handleKeyDown = (e: KeyboardEvent) => {
      if (e.key === 'Escape') {
        setOpen(false);
      }
    };

    document.addEventListener('mousedown', handlePointerDown);
    window.addEventListener('keydown', handleKeyDown);
    return () => {
      document.removeEventListener('mousedown', handlePointerDown);
      window.removeEventListener('keydown', handleKeyDown);
    };
  }, [open]);

  const actions = [
    {
      label: 'Export JSON Backup',
      icon: Download,
      onClick: onExportJson
    },
    {
      label: 'Import JSON Backup',
      icon: Upload,
      onClick: onImportJson
    },
    {
      label: 'New Counter',
      icon: Plus,
      onClick: onNewCounter
    }
  ];

  return (
    <div ref={containerRef} className="fixed bottom-6 right-6 z-30 flex flex-col items-end gap-2.5">
      {open && (
        <div role="menu" className="flex flex-col items-end gap-2 mb-1">
          {actions.map((item) => {
            const Icon = item.icon;
            return (
              <button
                key={item.label}
                type="button"
                role="menuitem"
                onClick={() => {
                  setOpen(false);
                  item.onClick();
                }}
                className="inline-flex items-center gap-2.5 px-4 py-2.5 rounded-xl bg-[var(--m3-surface-elevated)] hover:bg-[var(--m3-primary-container)] text-[var(--m3-on-surface)] hover:text-[var(--m3-on-primary-container)] shadow-lg border border-[var(--m3-outline-variant)]/50 text-sm font-medium cursor-pointer transition"
              >
                <Icon className="w-4 h-4" />
                <span>{item.label}</span>
              </button>
            );
          })}
        </div>
      )}

      <button
        type="button"
        onClick={() => setOpen((prev) => !prev)}
        aria-label={open ? 'Close actions menu' : 'Open actions menu'}
        aria-expanded={open}
        className="w-14 h-14 rounded-2xl bg-[var(--m3-primary-container)] hover:bg-[var(--m3-primary)] text-[var(--m3-on-primary-container)] hover:text-[var(--m3-on-primary)] shadow-lg flex items-center justify-center focus:outline-none focus:ring-2 focus:ring-[var(--m3-primary)] cursor-pointer transition"
      >
        {open ? <X className="w-6 h-6" /> : <Plus className="w-6 h-6" />}
      </button>
    </div>
  );
}
