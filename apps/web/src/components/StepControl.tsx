import { Minus, Plus } from 'lucide-react';
import { useEffect, useState } from 'react';
import {
  adjustIncrementByStep,
  filterDigitsOnly,
  parsePositiveStep
} from '../lib/stepInput';

export function StepControl({
  counterId,
  lastIncrementAmount,
  incrementStep,
  onAdjustIncrement,
  onUpdateIncrementStep,
  disabled = false
}: {
  counterId: string;
  lastIncrementAmount: number;
  incrementStep: number;
  onAdjustIncrement: (nextAmount: number, step: number) => void;
  onUpdateIncrementStep: (step: number) => void;
  disabled?: boolean;
}) {
  const [editStepText, setEditStepText] = useState(() => String(incrementStep));
  const [isFocused, setIsFocused] = useState(false);

  useEffect(() => {
    setEditStepText(String(incrementStep));
    setIsFocused(false);
  }, [counterId]);

  useEffect(() => {
    if (!isFocused) {
      setEditStepText(String(incrementStep));
    }
  }, [incrementStep, isFocused]);

  const parsedStep = parsePositiveStep(editStepText);

  const commitStepEdit = () => {
    const parsed = parsePositiveStep(editStepText);
    if (parsed !== null) {
      setEditStepText(String(parsed));
      if (parsed !== incrementStep) {
        onUpdateIncrementStep(parsed);
      }
    } else {
      setEditStepText(String(incrementStep));
    }
  };

  const handleStepDelta = (deltaSign: -1 | 1) => {
    if (parsedStep === null) return;
    const nextAmount = adjustIncrementByStep(lastIncrementAmount, parsedStep, deltaSign);
    setEditStepText(String(parsedStep));
    if (nextAmount !== lastIncrementAmount || parsedStep !== incrementStep) {
      onAdjustIncrement(nextAmount, parsedStep);
    }
  };

  const decrementDisabled =
    disabled ||
    parsedStep === null ||
    (lastIncrementAmount <= 1 && parsedStep === incrementStep);

  const incrementDisabled = disabled || parsedStep === null;

  return (
    <div className="flex flex-col items-center">
      <span className="text-xs font-medium text-[var(--m3-secondary)] mb-0.5">Step</span>
      <div className="flex items-center justify-center">
        <button
          type="button"
          onClick={() => handleStepDelta(-1)}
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
          onChange={(e) => setEditStepText(filterDigitsOnly(e.target.value))}
          onFocus={() => setIsFocused(true)}
          onBlur={() => {
            setIsFocused(false);
            commitStepEdit();
          }}
          onKeyDown={(e) => {
            if (e.key === 'Enter') {
              commitStepEdit();
              e.currentTarget.blur();
            }
          }}
          disabled={disabled}
          aria-label="Step size"
          className="w-14 text-center text-2xl font-bold tabular-nums bg-transparent text-[var(--m3-on-surface)] rounded-lg py-0.5 focus:outline-none focus:ring-2 focus:ring-[var(--m3-primary)]"
        />

        <button
          type="button"
          onClick={() => handleStepDelta(1)}
          disabled={incrementDisabled}
          aria-label="Increase increment by step"
          className="w-9 h-9 rounded-full flex items-center justify-center text-[var(--m3-on-surface)] hover:bg-[var(--m3-surface-elevated)] disabled:opacity-40 disabled:pointer-events-none focus:outline-none focus:ring-2 focus:ring-[var(--m3-primary)] cursor-pointer transition"
        >
          <Plus className="w-5 h-5" />
        </button>
      </div>
    </div>
  );
}
