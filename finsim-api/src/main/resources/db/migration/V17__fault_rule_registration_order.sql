-- Historical timestamps can tie. Rank older rows first, with ID as the final tie-breaker.
-- Negative positions leave the positive sequence independent of backfills and restores.
ALTER TABLE fault_rules ADD COLUMN registration_order BIGINT;

WITH legacy AS (
    SELECT id, -row_number() OVER (ORDER BY created_at DESC, id DESC) AS position
    FROM fault_rules
)
UPDATE fault_rules AS f SET registration_order = legacy.position
FROM legacy WHERE legacy.id = f.id;

CREATE SEQUENCE fault_rule_registration_seq OWNED BY fault_rules.registration_order;
ALTER TABLE fault_rules
    ALTER COLUMN registration_order SET DEFAULT nextval('fault_rule_registration_seq'),
    ALTER COLUMN registration_order SET NOT NULL;
