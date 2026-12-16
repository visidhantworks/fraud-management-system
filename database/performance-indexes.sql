-- Apply with psql outside an explicit transaction so PostgreSQL can build each index concurrently.
\set ON_ERROR_STOP on

-- Default admin page order.
CREATE INDEX CONCURRENTLY IF NOT EXISTS transactions_created_at_id_idx
    ON transactions (created_at DESC, id DESC);

-- User history pages, recent payment history, and per-user time-window counts.
CREATE INDEX CONCURRENTLY IF NOT EXISTS transactions_user_created_at_id_idx
    ON transactions (user_id, created_at DESC, id DESC);

-- Batched rule details for the assessments on an admin page.
CREATE INDEX CONCURRENTLY IF NOT EXISTS fraud_rule_results_assessment_id_idx
    ON fraud_rule_results (fraud_assessment_id);

-- Transaction-to-assessment lookups and joins in admin search and summaries.
CREATE INDEX CONCURRENTLY IF NOT EXISTS fraud_assessments_transaction_id_idx
    ON fraud_assessments (transaction_id);
