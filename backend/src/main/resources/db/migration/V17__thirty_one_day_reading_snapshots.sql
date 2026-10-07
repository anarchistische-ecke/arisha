-- Extend local snapshot capacity; configured source scope and existing rows are unchanged.
ALTER TABLE pilot_snapshot DROP CONSTRAINT pilot_snapshot_check;
ALTER TABLE pilot_snapshot ADD CONSTRAINT pilot_snapshot_period_bounds
    CHECK (period_end > period_start AND period_end - period_start <= interval '31 days');
