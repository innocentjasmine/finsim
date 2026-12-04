-- Expand registry constraints for ATM / CASH_DISPENSE and create atm_withdrawals table (Issue #33, ADR 0002)

DO $$
DECLARE
  c_name text;
BEGIN
  FOR c_name IN
    SELECT con.conname
    FROM pg_constraint con
    JOIN pg_class rel ON rel.oid = con.conrelid
    WHERE rel.relname = 'registry_institutions'
      AND con.contype = 'c'
      AND pg_get_constraintdef(con.oid) LIKE '%institution_type%'
  LOOP
    EXECUTE format('ALTER TABLE registry_institutions DROP CONSTRAINT %I', c_name);
  END LOOP;

  FOR c_name IN
    SELECT con.conname
    FROM pg_constraint con
    JOIN pg_class rel ON rel.oid = con.conrelid
    WHERE rel.relname = 'registry_institution_capabilities'
      AND con.contype = 'c'
      AND pg_get_constraintdef(con.oid) LIKE '%capability%'
  LOOP
    EXECUTE format('ALTER TABLE registry_institution_capabilities DROP CONSTRAINT %I', c_name);
  END LOOP;
END $$;

ALTER TABLE registry_institutions
    ADD CONSTRAINT chk_registry_institutions_type
    CHECK (institution_type IN ('BANK', 'MERCHANT', 'PAYMENT_GATEWAY', 'ATM', 'CUSTOM'));

ALTER TABLE registry_institution_capabilities
    ADD CONSTRAINT chk_registry_institution_capabilities_capability
    CHECK (capability IN ('ACCOUNT_DEBIT', 'ACCOUNT_CREDIT', 'STATUS_QUERY', 'CASH_DISPENSE'));

CREATE TABLE atm_withdrawals (
    transfer_id VARCHAR(64) PRIMARY KEY REFERENCES transfers(id) ON DELETE CASCADE,
    terminal_id VARCHAR(64) NOT NULL,
    requested_amount NUMERIC(22, 8) NOT NULL,
    dispensed_amount NUMERIC(22, 8),
    unfulfilled_amount NUMERIC(22, 8),
    currency VARCHAR(3) NOT NULL,
    hardware_state VARCHAR(32) NOT NULL DEFAULT 'PENDING',
    reason_code VARCHAR(32),
    adjustment_transaction_id VARCHAR(64) NOT NULL,
    adjustment_idempotency_key VARCHAR(128) NOT NULL,
    conflicting_event_detected BOOLEAN NOT NULL DEFAULT FALSE,
    provenance VARCHAR(32) NOT NULL DEFAULT 'SYNTHETIC' CHECK (provenance = 'SYNTHETIC'),
    version BIGINT NOT NULL DEFAULT 0,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP
);
