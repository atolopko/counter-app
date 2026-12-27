import type { LoggerOptions } from 'pino';
import type { AppConfig } from '../config.js';

const PINO_LEVEL_TO_GCP_SEVERITY: Record<number, string> = {
  10: 'DEBUG',
  20: 'DEBUG',
  30: 'INFO',
  40: 'WARNING',
  50: 'ERROR',
  60: 'CRITICAL'
};

export function createLoggerOptions(config: AppConfig): LoggerOptions {
  return {
    level: config.NODE_ENV === 'test' ? 'silent' : config.LOG_LEVEL,
    messageKey: 'message',
    base: {
      service: 'counter-app-api',
      env: config.APP_ENV
    },
    formatters: {
      level(_label, number) {
        return {
          severity: PINO_LEVEL_TO_GCP_SEVERITY[number] ?? 'DEFAULT'
        };
      }
    }
  };
}
