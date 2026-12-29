export const MAX_INT32 = 2_147_483_647;
export const MIN_INT32 = -2_147_483_648;

/**
 * Strips all non-digit characters from raw numeric input.
 */
export function filterDigitsOnly(raw: string): string {
  return raw.replace(/\D/g, '');
}

/**
 * Parses a positive 32-bit integer in [1, 2_147_483_647], returning null if invalid or out of range.
 */
export function parsePositiveStep(raw: string): number | null {
  const trimmed = raw.trim();
  if (!/^\d+$/.test(trimmed)) return null;
  const parsed = Number(trimmed);
  if (!Number.isSafeInteger(parsed) || parsed < 1 || parsed > MAX_INT32) {
    return null;
  }
  return parsed;
}

/**
 * Adjusts currentAmount by deltaSign * step, clamped to [1, 2_147_483_647].
 */
export function adjustIncrementByStep(
  currentAmount: number,
  step: number,
  deltaSign: -1 | 1
): number {
  const safeStep = Math.max(1, step);
  return Math.min(MAX_INT32, Math.max(1, currentAmount + deltaSign * safeStep));
}

/**
 * Parses a signed 32-bit integer for log amount editing, returning null if invalid or out of range.
 */
export function parseSignedInt(raw: string): number | null {
  const trimmed = raw.trim();
  if (!/^[+-]?\d+$/.test(trimmed)) return null;
  const parsed = Number(trimmed);
  if (!Number.isSafeInteger(parsed) || parsed < MIN_INT32 || parsed > MAX_INT32) {
    return null;
  }
  return parsed === 0 ? 0 : parsed;
}
