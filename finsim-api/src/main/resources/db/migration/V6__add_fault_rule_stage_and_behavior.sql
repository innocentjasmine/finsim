-- Add stage targeting and fault delivery behavior columns to fault_rules (Issue #189)

ALTER TABLE fault_rules
    ADD COLUMN stage VARCHAR(64),
    ADD COLUMN behavior VARCHAR(48) NOT NULL DEFAULT 'BEFORE_PROCESSING';
