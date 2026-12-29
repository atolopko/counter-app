import { ChevronDown, ChevronUp, History, Pencil, Undo2 } from 'lucide-react';
import { useEffect, useRef, useState } from 'react';
import { formatUndoTimestamp } from '../lib/dateHelpers';
import { adjustIncrementByStep, parsePositiveStep } from '../lib/stepInput';
import type { CounterSummaryDto } from '../lib/types';
import { AnimatedCounterValue } from './AnimatedCounterValue';
import { GoalProgressSection } from './GoalProgressSection';
import { ModalBackdrop } from './ModalBackdrop';
import { StepControl } from './StepControl';

export function CounterCard({
  summary,
  onIncrement,
  onAdjustIncrement,
  onUpdateIncrementStep,
  onToggleExpand,
  onUndo,
  onEdit,
  onViewHistory,
  isBusy = false
}: {
  summary: CounterSummaryDto;
  onIncrement: (amount: number) => void;
  onAdjustIncrement: (nextAmount: number, step: number) => void;
  onUpdateIncrementStep: (step: number) => void;
  onToggleExpand: (isExpanded: boolean, stepToPersist?: number) => void;
  onUndo: () => void;
  onEdit: () => void;
  onViewHistory: () => void;
  isBusy?: boolean;
}) {
  const [showUndoConfirm, setShowUndoConfirm] = useState(false);
  const [editStepText, setEditStepText] = useState(() => String(summary.incrementStep));
  const [isStepFocused, setIsStepFocused] = useState(false);
  const lastCommittedStepRef = useRef(summary.incrementStep);
  const skipNextBlurCommitRef = useRef(false);

  useEffect(() => {
    setEditStepText(String(summary.incrementStep));
    setIsStepFocused(false);
    lastCommittedStepRef.current = summary.incrementStep;
    skipNextBlurCommitRef.current = false;
  }, [summary.id]);

  useEffect(() => {
    lastCommittedStepRef.current = summary.incrementStep;
    if (!isStepFocused) {
      setEditStepText(String(summary.incrementStep));
    }
  }, [summary.incrementStep, isStepFocused]);

  const resolveStepForCommit = (): number => {
    const parsed = parsePositiveStep(editStepText);
    if (parsed !== null) {
      setEditStepText(String(parsed));
      return parsed;
    }
    setEditStepText(String(summary.incrementStep));
    return summary.incrementStep;
  };

  const commitStepEdit = () => {
    const resolved = resolveStepForCommit();
    if (resolved !== lastCommittedStepRef.current) {
      lastCommittedStepRef.current = resolved;
      onUpdateIncrementStep(resolved);
    }
  };

  const handleStepDelta = (deltaSign: -1 | 1) => {
    const parsed = parsePositiveStep(editStepText);
    if (parsed === null) return;
    const nextAmount = adjustIncrementByStep(summary.lastIncrementAmount, parsed, deltaSign);
    setEditStepText(String(parsed));
    if (nextAmount !== summary.lastIncrementAmount || parsed !== lastCommittedStepRef.current) {
      lastCommittedStepRef.current = parsed;
      onAdjustIncrement(nextAmount, parsed);
    }
  };

  const handleToggleExpand = () => {
    if (summary.isExpanded) {
      const stepToPersist = resolveStepForCommit();
      setIsStepFocused(false);
      lastCommittedStepRef.current = stepToPersist;
      onToggleExpand(false, stepToPersist);
    } else {
      onToggleExpand(true, summary.incrementStep);
    }
  };

  const latestLog = summary.latestLog;
  const undoDetailText = latestLog
    ? `This will revert the last entry of ${latestLog.amountChanged > 0 ? '+' : ''}${latestLog.amountChanged} from ${formatUndoTimestamp(latestLog.timestampMs)}.`
    : `This will revert the last count update for "${summary.name}".`;

  return (
    <>
      <article className="rounded-2xl bg-[var(--m3-surface-card)] px-4 py-2.5 shadow-sm border border-[var(--m3-outline-variant)]/40">
        <div className="flex items-center justify-between gap-2">
          <button
            type="button"
            onMouseDown={() => {
              if (summary.isExpanded && isStepFocused) {
                skipNextBlurCommitRef.current = true;
              }
            }}
            onClick={handleToggleExpand}
            aria-expanded={summary.isExpanded}
            aria-label={summary.isExpanded ? `Collapse ${summary.name}` : `Expand ${summary.name}`}
            className="flex-1 min-w-0 flex items-center gap-2 text-left py-1 rounded-lg focus:outline-none focus:ring-2 focus:ring-[var(--m3-primary)] cursor-pointer"
          >
            {summary.isExpanded ? (
              <ChevronUp className="w-5 h-5 shrink-0 text-[var(--m3-on-surface-variant)]" />
            ) : (
              <ChevronDown className="w-5 h-5 shrink-0 text-[var(--m3-on-surface-variant)]" />
            )}
            <div className="min-w-0">
              <h2 className="text-lg font-bold truncate text-[var(--m3-on-surface)]">
                {summary.name}
              </h2>
              {!summary.isExpanded && (
                <AnimatedCounterValue
                  prefix="Count: "
                  count={summary.currentCount}
                  className="text-sm font-medium text-[var(--m3-primary)]"
                />
              )}
            </div>
          </button>

          <div
            className="flex items-center gap-0.5 shrink-0"
            onClick={(e) => e.stopPropagation()}
          >
            {!summary.isExpanded && (
              <button
                type="button"
                onClick={() => onIncrement(summary.lastIncrementAmount)}
                disabled={isBusy}
                className="h-9 px-3 mr-1 rounded-lg bg-[var(--m3-primary)] hover:bg-[var(--m3-primary-hover)] text-[var(--m3-on-primary)] font-semibold text-sm tabular-nums whitespace-nowrap disabled:opacity-50 focus:outline-none focus:ring-2 focus:ring-[var(--m3-primary)] cursor-pointer transition"
              >
                +{summary.lastIncrementAmount}
              </button>
            )}

            <button
              type="button"
              onClick={() => setShowUndoConfirm(true)}
              disabled={isBusy}
              aria-label="Undo last entry"
              className="w-9 h-9 rounded-full flex items-center justify-center text-[var(--m3-on-surface-variant)] hover:bg-[var(--m3-surface-elevated)] hover:text-[var(--m3-on-surface)] disabled:opacity-40 focus:outline-none focus:ring-2 focus:ring-[var(--m3-primary)] cursor-pointer transition"
            >
              <Undo2 className="w-4 h-4" />
            </button>

            <button
              type="button"
              onClick={onViewHistory}
              aria-label="View logs"
              className="w-9 h-9 rounded-full flex items-center justify-center text-[var(--m3-on-surface-variant)] hover:bg-[var(--m3-surface-elevated)] hover:text-[var(--m3-on-surface)] focus:outline-none focus:ring-2 focus:ring-[var(--m3-primary)] cursor-pointer transition"
            >
              <History className="w-4 h-4" />
            </button>

            <button
              type="button"
              onClick={onEdit}
              aria-label="Edit counter"
              className="w-9 h-9 rounded-full flex items-center justify-center text-[var(--m3-on-surface-variant)] hover:bg-[var(--m3-surface-elevated)] hover:text-[var(--m3-on-surface)] focus:outline-none focus:ring-2 focus:ring-[var(--m3-primary)] cursor-pointer transition"
            >
              <Pencil className="w-4 h-4" />
            </button>
          </div>
        </div>

        {summary.isExpanded && (
          <div className="pt-2 pb-3 flex flex-col items-center">
            <div className="py-3 text-center">
              <AnimatedCounterValue
                count={summary.currentCount}
                className="text-5xl font-bold text-[var(--m3-primary)]"
              />
            </div>

            <GoalProgressSection summary={summary} className="mb-3 mt-1" />

            <div className="flex w-full items-center gap-2 mt-1">
              <div className="w-[45%]">
                <StepControl
                  editStepText={editStepText}
                  onEditStepTextChange={setEditStepText}
                  onStepFocus={() => setIsStepFocused(true)}
                  onStepBlur={() => {
                    setIsStepFocused(false);
                    if (skipNextBlurCommitRef.current) {
                      skipNextBlurCommitRef.current = false;
                      return;
                    }
                    commitStepEdit();
                  }}
                  onStepEnter={(inputEl) => {
                    inputEl.blur();
                  }}
                  onStepDelta={handleStepDelta}
                  onStepDeltaMouseDown={() => {
                    if (isStepFocused) {
                      skipNextBlurCommitRef.current = true;
                    }
                  }}
                  lastIncrementAmount={summary.lastIncrementAmount}
                  incrementStep={summary.incrementStep}
                  disabled={isBusy}
                />
              </div>

              <div className="w-[55%]">
                <button
                  type="button"
                  onClick={() => {
                    commitStepEdit();
                    setIsStepFocused(false);
                    onIncrement(summary.lastIncrementAmount);
                  }}
                  disabled={isBusy}
                  className="w-full h-16 rounded-xl bg-[var(--m3-primary)] hover:bg-[var(--m3-primary-hover)] text-[var(--m3-on-primary)] text-2xl sm:text-3xl font-bold tabular-nums whitespace-nowrap flex items-center justify-center shadow-sm active:scale-[0.98] disabled:opacity-50 focus:outline-none focus:ring-2 focus:ring-[var(--m3-primary)] cursor-pointer transition"
                >
                  + {summary.lastIncrementAmount}
                </button>
              </div>
            </div>
          </div>
        )}
      </article>

      {showUndoConfirm && (
        <ModalBackdrop
          onClose={() => setShowUndoConfirm(false)}
          busy={isBusy}
          ariaLabelledBy={`undo-title-${summary.id}`}
          maxWidthClass="max-w-sm"
        >
          <h3 id={`undo-title-${summary.id}`} className="text-lg font-bold mb-2">
            Undo last entry?
          </h3>
          <p className="text-sm text-[var(--m3-on-surface-variant)] mb-5">{undoDetailText}</p>
          <div className="flex justify-end gap-2">
            <button
              type="button"
              onClick={() => setShowUndoConfirm(false)}
              disabled={isBusy}
              className="px-4 py-2 rounded-xl text-sm font-medium text-[var(--m3-primary)] hover:bg-[var(--m3-surface-elevated)] cursor-pointer transition"
            >
              Cancel
            </button>
            <button
              type="button"
              onClick={() => {
                onUndo();
                setShowUndoConfirm(false);
              }}
              disabled={isBusy}
              className="px-4 py-2 rounded-xl text-sm font-semibold bg-[var(--m3-primary)] hover:bg-[var(--m3-primary-hover)] text-[var(--m3-on-primary)] disabled:opacity-50 cursor-pointer transition"
            >
              Undo
            </button>
          </div>
        </ModalBackdrop>
      )}
    </>
  );
}
