import { describe, expect, it } from 'vitest';
import {
  MAX_INT32,
  MIN_INT32,
  adjustIncrementByStep,
  filterDigitsOnly,
  parsePositiveStep,
  parseSignedInt
} from './stepInput';

describe('stepInput', () => {
  it('filters out non-digit characters', () => {
    expect(filterDigitsOnly('12abc34')).toBe('1234');
    expect(filterDigitsOnly('-5')).toBe('5');
    expect(filterDigitsOnly('')).toBe('');
  });

  it('parses positive steps within 1..MAX_INT32', () => {
    expect(parsePositiveStep('1')).toBe(1);
    expect(parsePositiveStep(' 25 ')).toBe(25);
    expect(parsePositiveStep(String(MAX_INT32))).toBe(MAX_INT32);

    expect(parsePositiveStep('')).toBeNull();
    expect(parsePositiveStep('0')).toBeNull();
    expect(parsePositiveStep('-3')).toBeNull();
    expect(parsePositiveStep('1.5')).toBeNull();
    expect(parsePositiveStep('abc')).toBeNull();
    expect(parsePositiveStep(String(MAX_INT32 + 1))).toBeNull();
  });

  it('adjusts increment by step and clamps to [1, MAX_INT32]', () => {
    expect(adjustIncrementByStep(10, 5, 1)).toBe(15);
    expect(adjustIncrementByStep(10, 5, -1)).toBe(5);
    expect(adjustIncrementByStep(3, 5, -1)).toBe(1);
    expect(adjustIncrementByStep(1, 1, -1)).toBe(1);
    expect(adjustIncrementByStep(MAX_INT32 - 2, 10, 1)).toBe(MAX_INT32);
    expect(adjustIncrementByStep(10, 0, 1)).toBe(11);
  });

  it('parses signed 32-bit integers', () => {
    expect(parseSignedInt('42')).toBe(42);
    expect(parseSignedInt('+42')).toBe(42);
    expect(parseSignedInt('-15')).toBe(-15);
    expect(parseSignedInt('-0')).toBe(0);
    expect(parseSignedInt(String(MAX_INT32))).toBe(MAX_INT32);
    expect(parseSignedInt(String(MIN_INT32))).toBe(MIN_INT32);

    expect(parseSignedInt('')).toBeNull();
    expect(parseSignedInt('-')).toBeNull();
    expect(parseSignedInt('12.3')).toBeNull();
    expect(parseSignedInt(String(MAX_INT32 + 1))).toBeNull();
    expect(parseSignedInt(String(MIN_INT32 - 1))).toBeNull();
  });
});
