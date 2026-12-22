CREATE INDEX idx_transfers_run_history ON transfers (simulation_run_id, created_at DESC, id DESC);
CREATE INDEX idx_transfers_run_network_state_history
    ON transfers (simulation_run_id, network_id, state, created_at DESC, id DESC);
