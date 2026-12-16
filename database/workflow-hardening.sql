-- Run after scalability.sql and before deploying the new application.
\set ON_ERROR_STOP on
BEGIN;
ALTER TABLE transactions ADD COLUMN IF NOT EXISTS idempotency_key uuid;
ALTER TABLE transactions ADD COLUMN IF NOT EXISTS challenge_expired boolean NOT NULL DEFAULT false;
-- Historical rows have no client idempotency key; every new payment requires one.
CREATE UNIQUE INDEX IF NOT EXISTS transactions_user_idempotency_uq
    ON transactions (user_id, idempotency_key) WHERE idempotency_key IS NOT NULL;
CREATE INDEX IF NOT EXISTS transactions_pending_expiry_idx
    ON transactions (created_at, id) WHERE status = 'SECURITY_CHALLENGE_REQUIRED';
COMMIT;
