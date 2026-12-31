-- Allow optional ACCOUNT_INQUIRY capability in registry_institution_capabilities
-- (Issue #171 Phase 2 / ADR 0009). Existing registrations are preserved without automatic opt-in.
ALTER TABLE registry_institution_capabilities
    DROP CONSTRAINT IF EXISTS chk_registry_institution_capabilities_capability;

ALTER TABLE registry_institution_capabilities
    DROP CONSTRAINT IF EXISTS registry_institution_capabilities_capability_check;

ALTER TABLE registry_institution_capabilities
    ADD CONSTRAINT chk_registry_institution_capabilities_capability
    CHECK (capability IN (
        'ACCOUNT_DEBIT',
        'ACCOUNT_CREDIT',
        'STATUS_QUERY',
        'CASH_DISPENSE',
        'ACCOUNT_INQUIRY'
    ));
