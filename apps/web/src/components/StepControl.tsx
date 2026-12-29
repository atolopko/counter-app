import { Minus, Plus } from 'lucide-react';
import { filterDigitsOnly, parsePositiveStep } from '../lib/stepInput';

export function StepControl({
  editStepText,
  onEditStepTextChange,
  onStepFocus,
  onStepBlur,
  onStepEnter,
  onStepDelta,
  onStepDeltaMouseDown,
  lastIncrementAmount,
  incrementStep,
  disabled = false
}: {
  editStepText: string;
  onEditStepTextChange: (nextText: string) => void;
  onStepFocus: () => void;
  onStepBlur: () => void;
  onStepEnter: (inputEl: HTMLInputElement) => void;
  onStepDelta: (deltaSign: -1 | 1) => void;
  onStepDeltaMouseDown?: () => void;
  lastIncrementAmount: number;
  incrementStep: number;
  disabled?: boolean;
}) {
  const parsedStep = parsePositiveStep(editStepText);

  const decrementDisabled =
    disabled ||
    parsedStep === null ||
    (lastIncrementAmount <= 1 && parsedStep === incrementStep);

  const incrementDisabled = disabled || parsedStep === null;

  return (
    <div className="flex items-center justify-center">
      <button
        type="button"
        onMouseDown={onStepDeltaMouseDown}
        onClick={() => onStepDelta(-1)}
        disabled={decrementDisabled}
        aria-label="Decrease increment by step"
        className="w-9 h-9 rounded-full flex items-center justify-center text-[var(--m3-on-surface)] hover:bg-[var(--m3-surface-elevated)] disabled:opacity-40 disabled:pointer-events-none focus:outline-none focus:ring-2 focus:ring-[var(--m3-primary)] cursor-pointer transition"
      >
        <Minus className="w-5 h-5" />
      </button>

      <input
        type="text"
        inputMode="numeric"
        value={editStepText}
        onChange={(e) => onEditStepTextChange(filterDigitsOnly(e.target.value))}
        onFocus={onStepFocus}
        onBlur={onStepBlur}
        onKeyDown={(e) => {
          if (e.key === 'Enter') {
            onStepEnter(e.currentTarget);
          }
        }}
        disabled={disabled}
        aria-label="Step size"
        className="w-14 text-center text-2xl font-bold tabular-nums bg-transparent text-[var(--m3-on-surface)] rounded-lg py-0.5 focus:outline-none focus:ring-2 focus:ring-[var(--m3-primary)]"
      />

      <button
        type="button"
        onMouseDown={onStepDeltaMouseDown}
        onClick={() => onStepDelta(1)}
        disabled={incrementDisabled}
        aria-label="Increase increment by step"
        className="w-9 h-9 rounded-full flex items-center justify-center text-[var(--m3-on-surface)] hover:bg-[var(--m3-surface-elevated)] disabled:opacity-40 disabled:pointer-events-none focus:outline-none focus:ring-2 focus:ring-[var(--m3-primary)] cursor-pointer transition"
      >
        <Plus className="w-5 h-5" />
      </button>
    </div>
  );
}
