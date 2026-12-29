-- While a transition is pending or failed, active_run_id identifies its target.
-- Older rows did not record the source. Do not guess it during upgrade.
ALTER TABLE simulation_state ADD COLUMN source_run_id VARCHAR(64);

-- Preserve the last durable observation when startup or recovery replaces the singleton.
CREATE TABLE simulation_interrupted_runs (
    target_run_id VARCHAR(64) PRIMARY KEY,
    source_run_id VARCHAR(64),
    boot_id VARCHAR(64) NOT NULL,
    lifecycle_status VARCHAR(32) NOT NULL CHECK (lifecycle_status IN ('RESTORE_PENDING', 'FAILED_RESTORE')),
    updated_at TIMESTAMPTZ NOT NULL,
    superseded_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP
);
