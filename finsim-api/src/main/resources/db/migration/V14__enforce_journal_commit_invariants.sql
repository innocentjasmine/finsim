-- Enforce commit-time journal run identity, currency consistency, completeness,
-- sealing against post-commit appends, and ATM cash conservation (Issue #346).

-- 1. Preflight existing rows before applying constraints/triggers.
DO $$
DECLARE
    bad_count BIGINT;
BEGIN
    SELECT COUNT(*) INTO bad_count
    FROM journal_entries je
    WHERE (SELECT COUNT(*) FROM journal_postings jp WHERE jp.journal_entry_id = je.id) < 2;
    IF bad_count > 0 THEN
        RAISE EXCEPTION 'Preflight failed: % journal_entries row(s) have fewer than 2 postings', bad_count;
    END IF;

    SELECT COUNT(*) INTO bad_count
    FROM journal_postings jp
    JOIN journal_entries je ON je.id = jp.journal_entry_id
    WHERE jp.simulation_run_id <> je.simulation_run_id;
    IF bad_count > 0 THEN
        RAISE EXCEPTION 'Preflight failed: % journal_postings row(s) mismatch journal_entries.simulation_run_id', bad_count;
    END IF;

    SELECT COUNT(*) INTO bad_count
    FROM journal_postings jp
    JOIN accounts a ON a.id = jp.account_id
    WHERE jp.simulation_run_id <> a.simulation_run_id
       OR jp.currency <> a.currency;
    IF bad_count > 0 THEN
        RAISE EXCEPTION 'Preflight failed: % journal_postings row(s) mismatch accounts (simulation_run_id, currency)', bad_count;
    END IF;

    SELECT COUNT(*) INTO bad_count
    FROM atm_withdrawals
    WHERE requested_amount <= 0
       OR (dispensed_amount IS NOT NULL AND dispensed_amount < 0)
       OR (unfulfilled_amount IS NOT NULL AND unfulfilled_amount < 0)
       OR (dispensed_amount IS NULL) <> (unfulfilled_amount IS NULL)
       OR (
           dispensed_amount IS NOT NULL
           AND unfulfilled_amount IS NOT NULL
           AND dispensed_amount + unfulfilled_amount <> requested_amount
       );
    IF bad_count > 0 THEN
        RAISE EXCEPTION 'Preflight failed: % atm_withdrawals row(s) violate cash conservation', bad_count;
    END IF;
END $$;

-- 2. Composite foreign keys guaranteeing posting run matches its entry and
--    posting (run, currency) matches its account.
ALTER TABLE journal_entries
    ADD CONSTRAINT uk_journal_entries_id_run UNIQUE (id, simulation_run_id);

ALTER TABLE accounts
    ADD CONSTRAINT uk_accounts_id_run_currency UNIQUE (id, simulation_run_id, currency);

ALTER TABLE journal_postings
    ADD CONSTRAINT fk_postings_entry_run
    FOREIGN KEY (journal_entry_id, simulation_run_id)
    REFERENCES journal_entries(id, simulation_run_id);

ALTER TABLE journal_postings
    ADD CONSTRAINT fk_postings_account_run_currency
    FOREIGN KEY (account_id, simulation_run_id, currency)
    REFERENCES accounts(id, simulation_run_id, currency);

-- 3. Record top-level creating transaction id on journal_entries so later
--    transactions cannot append even balanced postings to a finalized entry.
--    Default pg_current_xact_id() assigns the migration xid to pre-existing
--    rows, sealing them against all future transactions.
ALTER TABLE journal_entries
    ADD COLUMN created_xid xid8 NOT NULL DEFAULT pg_current_xact_id();

CREATE OR REPLACE FUNCTION enforce_posting_entry_unsealed() RETURNS trigger AS $$
DECLARE
    entry_xid xid8;
BEGIN
    SELECT created_xid INTO entry_xid
    FROM journal_entries
    WHERE id = NEW.journal_entry_id;

    IF NOT FOUND THEN
        RAISE EXCEPTION 'Journal entry % does not exist', NEW.journal_entry_id;
    END IF;

    IF entry_xid <> pg_current_xact_id() THEN
        RAISE EXCEPTION 'Cannot append posting to finalized journal entry % (entry xid %, current xid %)',
            NEW.journal_entry_id, entry_xid, pg_current_xact_id();
    END IF;
    RETURN NEW;
END;
$$ LANGUAGE plpgsql;

CREATE TRIGGER trg_journal_postings_entry_unsealed
    BEFORE INSERT ON journal_postings
    FOR EACH ROW
    EXECUTE FUNCTION enforce_posting_entry_unsealed();

-- 4. Reject empty journal entries at commit (single-line entries are always
--    rejected as unbalanced by V9's chk_journal_postings_balanced because
--    journal_postings enforces amount > 0).
CREATE OR REPLACE FUNCTION enforce_journal_entry_has_postings() RETURNS trigger AS $$
DECLARE
    posting_count BIGINT;
BEGIN
    SELECT COUNT(*) INTO posting_count
    FROM journal_postings
    WHERE journal_entry_id = NEW.id;

    IF posting_count = 0 THEN
        RAISE EXCEPTION 'Journal entry % must have at least 2 postings at commit (found %)',
            NEW.id, posting_count;
    END IF;
    RETURN NULL;
END;
$$ LANGUAGE plpgsql;

CREATE CONSTRAINT TRIGGER chk_journal_entry_has_postings
    AFTER INSERT ON journal_entries
    DEFERRABLE INITIALLY DEFERRED
    FOR EACH ROW
    EXECUTE FUNCTION enforce_journal_entry_has_postings();

-- 5. Enforce ATM cash conservation on atm_withdrawals.
ALTER TABLE atm_withdrawals
    ADD CONSTRAINT chk_atm_withdrawals_requested_positive
    CHECK (requested_amount > 0);

ALTER TABLE atm_withdrawals
    ADD CONSTRAINT chk_atm_withdrawals_dispensed_non_negative
    CHECK (dispensed_amount IS NULL OR dispensed_amount >= 0);

ALTER TABLE atm_withdrawals
    ADD CONSTRAINT chk_atm_withdrawals_unfulfilled_non_negative
    CHECK (unfulfilled_amount IS NULL OR unfulfilled_amount >= 0);

ALTER TABLE atm_withdrawals
    ADD CONSTRAINT chk_atm_withdrawals_conservation
    CHECK (
        (dispensed_amount IS NULL AND unfulfilled_amount IS NULL)
        OR (
            dispensed_amount IS NOT NULL
            AND unfulfilled_amount IS NOT NULL
            AND dispensed_amount + unfulfilled_amount = requested_amount
        )
    );
