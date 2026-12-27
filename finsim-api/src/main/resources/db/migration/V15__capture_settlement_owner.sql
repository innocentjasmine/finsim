-- Ownership survives short transactions. A new application boot can recover interrupted work.
ALTER TABLE authorization_captures
    ADD COLUMN settlement_owner UUID,
    ADD COLUMN settlement_boot VARCHAR(64),
    ADD CONSTRAINT capture_owner_consistency CHECK (
        (settlement_owner IS NULL AND settlement_boot IS NULL) OR
        (settlement_owner IS NOT NULL AND settlement_boot IS NOT NULL
          AND outcome IN ('PENDING', 'UNKNOWN') AND idempotency_key IS NOT NULL)
    );
