import React, { useEffect } from 'react';
import { createPortal } from 'react-dom';

export function ModalBackdrop({
  children,
  onClose,
  busy = false,
  disableEscape = false,
  ariaLabelledBy,
  maxWidthClass = 'max-w-md'
}: {
  children: React.ReactNode;
  onClose: () => void;
  busy?: boolean;
  disableEscape?: boolean;
  ariaLabelledBy?: string;
  maxWidthClass?: string;
}) {
  useEffect(() => {
    const handleKeyDown = (e: KeyboardEvent) => {
      if (e.key === 'Escape' && !busy && !disableEscape) {
        onClose();
      }
    };
    window.addEventListener('keydown', handleKeyDown);
    return () => window.removeEventListener('keydown', handleKeyDown);
  }, [busy, disableEscape, onClose]);

  const modal = (
    <div
      className="fixed inset-0 z-50 flex items-center justify-center p-4 bg-black/50 backdrop-blur-[1px]"
      onClick={() => {
        if (!busy) onClose();
      }}
      role="dialog"
      aria-modal="true"
      aria-labelledby={ariaLabelledBy}
    >
      <div
        className={`w-full ${maxWidthClass} rounded-2xl bg-[var(--m3-surface-modal)] text-[var(--m3-on-surface)] border border-[var(--m3-outline-variant)]/50 shadow-xl p-6`}
        onClick={(e) => e.stopPropagation()}
      >
        {children}
      </div>
    </div>
  );

  // Portal to document.body so fixed positioning is never trapped inside an
  // ancestor containing block (e.g. TopBar's backdrop-blur header).
  return createPortal(modal, document.body);
}
