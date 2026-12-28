-- Add optional positive goal columns (daily, weekly, monthly, yearly) to counters

ALTER TABLE counters
  ADD COLUMN IF NOT EXISTS daily_goal   INT CHECK (daily_goal IS NULL OR daily_goal > 0),
  ADD COLUMN IF NOT EXISTS weekly_goal  INT CHECK (weekly_goal IS NULL OR weekly_goal > 0),
  ADD COLUMN IF NOT EXISTS monthly_goal INT CHECK (monthly_goal IS NULL OR monthly_goal > 0),
  ADD COLUMN IF NOT EXISTS yearly_goal  INT CHECK (yearly_goal IS NULL OR yearly_goal > 0);
