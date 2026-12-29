import { Trash2 } from 'lucide-react';
import React, { useState } from 'react';
import { buildGoalPatch, parseOptionalGoalInput } from '../lib/goals';
import { filterDigitsOnly, parsePositiveStep } from '../lib/stepInput';
import type {
  CounterDto,
  CreateCounterRequest,
  UpdateCounterRequest
} from '../lib/types';
import { ModalBackdrop } from './ModalBackdrop';

export function AddEditCounterModal({
  initialCounter,
  onClose,
  onCreate,
  onUpdate,
  onDelete,
  busy = false
}: {
  initialCounter?: CounterDto;
  onClose: () => void;
  onCreate?: (body: CreateCounterRequest) => void;
  onUpdate?: (id: string, body: UpdateCounterRequest) => void;
  onDelete?: (id: string) => void;
  busy?: boolean;
}) {
  const isEdit = Boolean(initialCounter);
  const initialName = initialCounter?.name ?? '';

  const [name, setName] = useState(initialName);
  const [nameEdited, setNameEdited] = useState(isEdit);
  const [amountText, setAmountText] = useState(
    String(initialCounter?.lastIncrementAmount ?? 10)
  );
  const [stepText, setStepText] = useState(String(initialCounter?.incrementStep ?? 1));
  const [dailyGoalText, setDailyGoalText] = useState(
    initialCounter?.dailyGoal != null ? String(initialCounter.dailyGoal) : ''
  );
  const [weeklyGoalText, setWeeklyGoalText] = useState(
    initialCounter?.weeklyGoal != null ? String(initialCounter.weeklyGoal) : ''
  );
  const [monthlyGoalText, setMonthlyGoalText] = useState(
    initialCounter?.monthlyGoal != null ? String(initialCounter.monthlyGoal) : ''
  );
  const [yearlyGoalText, setYearlyGoalText] = useState(
    initialCounter?.yearlyGoal != null ? String(initialCounter.yearlyGoal) : ''
  );

  const [showDeleteConfirm, setShowDeleteConfirm] = useState(false);
  const [deleteConfirmName, setDeleteConfirmName] = useState('');

  const trimmedName = name.trim();
  const nameInvalid = trimmedName.length === 0;
  const showNameError = nameEdited && nameInvalid;

  const parsedAmount = parsePositiveStep(amountText);
  const parsedStep = parsePositiveStep(stepText);
  const dailyGoalParsed = parseOptionalGoalInput(dailyGoalText);
  const weeklyGoalParsed = parseOptionalGoalInput(weeklyGoalText);
  const monthlyGoalParsed = parseOptionalGoalInput(monthlyGoalText);
  const yearlyGoalParsed = parseOptionalGoalInput(yearlyGoalText);

  const isFormValid =
    !nameInvalid &&
    parsedAmount !== null &&
    parsedStep !== null &&
    !dailyGoalParsed.error &&
    !weeklyGoalParsed.error &&
    !monthlyGoalParsed.error &&
    !yearlyGoalParsed.error;

  const handleSubmit = (e: React.FormEvent) => {
    e.preventDefault();
    setNameEdited(true);
    if (!isFormValid || parsedAmount === null || parsedStep === null) return;

    if (initialCounter && onUpdate) {
      const patch: UpdateCounterRequest = {};
      if (trimmedName !== initialCounter.name) {
        patch.name = trimmedName;
      }
      if (parsedAmount !== initialCounter.lastIncrementAmount) {
        patch.lastIncrementAmount = parsedAmount;
      }
      if (parsedStep !== initialCounter.incrementStep) {
        patch.incrementStep = parsedStep;
      }
      const goalPatch = buildGoalPatch(
        {
          dailyGoal: initialCounter.dailyGoal,
          weeklyGoal: initialCounter.weeklyGoal,
          monthlyGoal: initialCounter.monthlyGoal,
          yearlyGoal: initialCounter.yearlyGoal
        },
        {
          dailyGoal: dailyGoalParsed.value,
          weeklyGoal: weeklyGoalParsed.value,
          monthlyGoal: monthlyGoalParsed.value,
          yearlyGoal: yearlyGoalParsed.value
        }
      );
      Object.assign(patch, goalPatch);
      onUpdate(initialCounter.id, patch);
    } else if (onCreate) {
      onCreate({
        name: trimmedName,
        lastIncrementAmount: parsedAmount,
        incrementStep: parsedStep,
        dailyGoal: dailyGoalParsed.value,
        weeklyGoal: weeklyGoalParsed.value,
        monthlyGoal: monthlyGoalParsed.value,
        yearlyGoal: yearlyGoalParsed.value,
        isExpanded: true
      });
    }
  };

  const goalFields = [
    {
      id: 'counter-daily-goal',
      label: 'Daily Goal',
      value: dailyGoalText,
      setter: setDailyGoalText,
      error: dailyGoalParsed.error
    },
    {
      id: 'counter-weekly-goal',
      label: 'Weekly Goal',
      value: weeklyGoalText,
      setter: setWeeklyGoalText,
      error: weeklyGoalParsed.error
    },
    {
      id: 'counter-monthly-goal',
      label: 'Monthly Goal',
      value: monthlyGoalText,
      setter: setMonthlyGoalText,
      error: monthlyGoalParsed.error
    },
    {
      id: 'counter-yearly-goal',
      label: 'Yearly Goal',
      value: yearlyGoalText,
      setter: setYearlyGoalText,
      error: yearlyGoalParsed.error
    }
  ];

  return (
    <>
      <ModalBackdrop
        onClose={onClose}
        busy={busy}
        disableEscape={showDeleteConfirm}
        ariaLabelledBy="add-edit-counter-title"
      >
        <h2 id="add-edit-counter-title" className="text-lg font-bold mb-4">
          {isEdit ? 'Edit Counter' : 'New Counter'}
        </h2>

        <form onSubmit={handleSubmit} className="space-y-3 max-h-[75vh] overflow-y-auto pr-1">
          <div>
            <label
              htmlFor="counter-name"
              className="block text-xs font-semibold text-[var(--m3-on-surface-variant)] mb-1"
            >
              Name
            </label>
            <input
              id="counter-name"
              type="text"
              maxLength={160}
              value={name}
              onChange={(e) => {
                setName(e.target.value);
                setNameEdited(true);
              }}
              placeholder="e.g. Push-ups"
              autoFocus={!isEdit}
              className="w-full rounded-xl border border-[var(--m3-outline-variant)] bg-[var(--m3-surface)] px-3 py-2 text-sm text-[var(--m3-on-surface)] focus:outline-none focus:ring-2 focus:ring-[var(--m3-primary)]"
            />
            {showNameError && (
              <p className="text-xs text-[var(--m3-error)] mt-1">Name is required</p>
            )}
          </div>

          <div className="grid grid-cols-2 gap-3">
            <div>
              <label
                htmlFor="counter-default-increment"
                className="block text-xs font-semibold text-[var(--m3-on-surface-variant)] mb-1"
              >
                Default Increment
              </label>
              <input
                id="counter-default-increment"
                type="text"
                inputMode="numeric"
                value={amountText}
                onChange={(e) => setAmountText(filterDigitsOnly(e.target.value))}
                className="w-full rounded-xl border border-[var(--m3-outline-variant)] bg-[var(--m3-surface)] px-3 py-2 text-sm tabular-nums text-[var(--m3-on-surface)] focus:outline-none focus:ring-2 focus:ring-[var(--m3-primary)]"
              />
              {parsedAmount === null && (
                <p className="text-xs text-[var(--m3-error)] mt-1">Must be greater than 0</p>
              )}
            </div>

            <div>
              <label
                htmlFor="counter-step"
                className="block text-xs font-semibold text-[var(--m3-on-surface-variant)] mb-1"
              >
                Step
              </label>
              <input
                id="counter-step"
                type="text"
                inputMode="numeric"
                value={stepText}
                onChange={(e) => setStepText(filterDigitsOnly(e.target.value))}
                className="w-full rounded-xl border border-[var(--m3-outline-variant)] bg-[var(--m3-surface)] px-3 py-2 text-sm tabular-nums text-[var(--m3-on-surface)] focus:outline-none focus:ring-2 focus:ring-[var(--m3-primary)]"
              />
              {parsedStep === null && (
                <p className="text-xs text-[var(--m3-error)] mt-1">Must be greater than 0</p>
              )}
            </div>
          </div>

          <div className="pt-2">
            <h3 className="text-xs font-semibold uppercase tracking-wider text-[var(--m3-on-surface-variant)] mb-2">
              Goals
            </h3>
            <div className="grid grid-cols-2 gap-3">
              {goalFields.map((field) => (
                <div key={field.id}>
                  <label
                    htmlFor={field.id}
                    className="block text-xs font-medium text-[var(--m3-on-surface-variant)] mb-1"
                  >
                    {field.label}
                  </label>
                  <input
                    id={field.id}
                    type="text"
                    inputMode="numeric"
                    value={field.value}
                    onChange={(e) => field.setter(filterDigitsOnly(e.target.value))}
                    placeholder="Optional"
                    className="w-full rounded-xl border border-[var(--m3-outline-variant)] bg-[var(--m3-surface)] px-3 py-2 text-sm tabular-nums text-[var(--m3-on-surface)] placeholder:text-[var(--m3-on-surface-variant)]/60 focus:outline-none focus:ring-2 focus:ring-[var(--m3-primary)]"
                  />
                  {field.error && (
                    <p className="text-xs text-[var(--m3-error)] mt-1">{field.error}</p>
                  )}
                </div>
              ))}
            </div>
          </div>

          {isEdit && initialCounter && onDelete && (
            <div className="pt-3 border-t border-[var(--m3-outline-variant)]/40">
              <button
                type="button"
                onClick={() => setShowDeleteConfirm(true)}
                disabled={busy}
                className="inline-flex items-center gap-2 px-3 py-2 rounded-xl text-sm font-medium text-[var(--m3-error)] hover:bg-[var(--m3-error-container)]/50 cursor-pointer transition"
              >
                <Trash2 className="w-4 h-4" />
                <span>Delete Counter</span>
              </button>
            </div>
          )}

          <div className="flex justify-end gap-2 pt-3">
            <button
              type="button"
              onClick={onClose}
              disabled={busy}
              className="px-4 py-2 rounded-xl text-sm font-medium text-[var(--m3-primary)] hover:bg-[var(--m3-surface-elevated)] cursor-pointer transition"
            >
              Cancel
            </button>
            <button
              type="submit"
              disabled={!isFormValid || busy}
              className="px-5 py-2 rounded-xl text-sm font-semibold bg-[var(--m3-primary)] hover:bg-[var(--m3-primary-hover)] text-[var(--m3-on-primary)] disabled:opacity-50 cursor-pointer transition"
            >
              {busy ? 'Saving...' : 'Save'}
            </button>
          </div>
        </form>
      </ModalBackdrop>

      {showDeleteConfirm && initialCounter && onDelete && (
        <ModalBackdrop
          onClose={() => {
            setShowDeleteConfirm(false);
            setDeleteConfirmName('');
          }}
          busy={busy}
          ariaLabelledBy="delete-counter-title"
          maxWidthClass="max-w-sm"
        >
          <h3 id="delete-counter-title" className="text-lg font-bold mb-2">
            Delete Counter?
          </h3>
          <p className="text-sm text-[var(--m3-on-surface-variant)] mb-3">
            This will permanently delete &ldquo;{initialName}&rdquo; and all its historical data.
            This action cannot be undone.
          </p>
          <p className="text-xs font-bold text-[var(--m3-on-surface)] mb-2">
            Please type &ldquo;{initialName}&rdquo; to confirm:
          </p>
          <input
            type="text"
            value={deleteConfirmName}
            onChange={(e) => setDeleteConfirmName(e.target.value)}
            placeholder={initialName}
            autoFocus
            className="w-full rounded-xl border border-[var(--m3-outline-variant)] bg-[var(--m3-surface)] px-3 py-2 text-sm text-[var(--m3-on-surface)] focus:outline-none focus:ring-2 focus:ring-[var(--m3-error)] mb-4"
          />
          <div className="flex justify-end gap-2">
            <button
              type="button"
              onClick={() => {
                setShowDeleteConfirm(false);
                setDeleteConfirmName('');
              }}
              disabled={busy}
              className="px-4 py-2 rounded-xl text-sm font-medium text-[var(--m3-on-surface-variant)] hover:bg-[var(--m3-surface-elevated)] cursor-pointer transition"
            >
              Cancel
            </button>
            <button
              type="button"
              disabled={busy || deleteConfirmName.trim() !== initialName.trim()}
              onClick={() => {
                onDelete(initialCounter.id);
                setShowDeleteConfirm(false);
                setDeleteConfirmName('');
              }}
              className="px-4 py-2 rounded-xl text-sm font-semibold bg-[var(--m3-error)] text-white disabled:opacity-40 cursor-pointer transition"
            >
              Delete Permanently
            </button>
          </div>
        </ModalBackdrop>
      )}
    </>
  );
}
