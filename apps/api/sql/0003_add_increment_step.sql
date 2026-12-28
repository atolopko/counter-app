-- Add persisted increment_step column to counters (default 1, must be positive)

ALTER TABLE counters
  ADD COLUMN IF NOT EXISTS increment_step INT NOT NULL DEFAULT 1 CHECK (increment_step > 0);
