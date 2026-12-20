-- Ledger Service Initial Schema (Double-Entry Append-Only Ledger)
-- V1__initial_schema.sql

CREATE SCHEMA IF NOT EXISTS ledger_schema;

CREATE TABLE ledger_schema.accounts (
    id BIGSERIAL PRIMARY KEY,
    account_type VARCHAR(20) NOT NULL CHECK (account_type IN ('DRIVER', 'PLATFORM', 'OPERATOR')),
    owner_id VARCHAR(100) NOT NULL,
    currency VARCHAR(10) NOT NULL DEFAULT 'INR',
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT uq_accounts_type_owner UNIQUE (account_type, owner_id)
);

CREATE INDEX idx_accounts_owner ON ledger_schema.accounts(owner_id);

CREATE TABLE ledger_schema.ledger_entries (
    id BIGSERIAL PRIMARY KEY,
    txn_id VARCHAR(64) NOT NULL,
    account_id BIGINT NOT NULL REFERENCES ledger_schema.accounts(id),
    debit NUMERIC(14, 4) NOT NULL DEFAULT 0.0000 CHECK (debit >= 0),
    credit NUMERIC(14, 4) NOT NULL DEFAULT 0.0000 CHECK (credit >= 0),
    description VARCHAR(255),
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT chk_ledger_single_side CHECK ((debit > 0 AND credit = 0) OR (credit > 0 AND debit = 0))
);

CREATE INDEX idx_ledger_entries_txn_id ON ledger_schema.ledger_entries(txn_id);
CREATE INDEX idx_ledger_entries_account_id ON ledger_schema.ledger_entries(account_id);
CREATE INDEX idx_ledger_entries_created_at ON ledger_schema.ledger_entries(created_at);

-- Enforce insert-only / append-only semantics at the database level
CREATE OR REPLACE FUNCTION ledger_schema.prevent_ledger_mutation()
RETURNS TRIGGER AS $$
BEGIN
    RAISE EXCEPTION 'ledger_entries is append-only; UPDATE and DELETE are forbidden';
END;
$$ LANGUAGE plpgsql;

CREATE TRIGGER trg_ledger_entries_immutable
    BEFORE UPDATE OR DELETE ON ledger_schema.ledger_entries
    FOR EACH ROW EXECUTE FUNCTION ledger_schema.prevent_ledger_mutation();
