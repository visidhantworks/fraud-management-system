-- Run once after upgrading the analyzer. Only correct exact matches to the
-- old counting rule, preserving every original value and every decision.
BEGIN;

CREATE TABLE IF NOT EXISTS frm_success_count_corrections (
    assessment_id bigint PRIMARY KEY,
    previous_count integer NOT NULL,
    corrected_count integer NOT NULL,
    corrected_at timestamptz NOT NULL DEFAULT CURRENT_TIMESTAMP
);

WITH history AS (
    SELECT id,
           count(*) OVER recent AS total,
           count(*) FILTER (WHERE status = 'SUCCESS') OVER recent AS approved,
           count(*) FILTER (WHERE status = 'FAILED') OVER recent AS failed,
           count(*) FILTER (WHERE status = 'BLOCKED') OVER recent AS blocked
    FROM transactions
    WINDOW recent AS (
        PARTITION BY user_id ORDER BY created_at, id
        ROWS BETWEEN 20 PRECEDING AND 1 PRECEDING
    )
), saved AS (
    INSERT INTO frm_success_count_corrections (assessment_id, previous_count, corrected_count)
    SELECT a.id, a.successful_transactions, h.approved
    FROM fraud_assessments a JOIN history h ON h.id = a.transaction_id
    WHERE h.blocked > 0
      AND a.transaction_count = h.total
      AND a.failed_transactions = h.failed
      AND a.successful_transactions = h.approved + h.blocked
      AND h.total = h.approved + h.blocked + h.failed
    ON CONFLICT (assessment_id) DO NOTHING
    RETURNING assessment_id, previous_count, corrected_count
)
UPDATE fraud_assessments a SET successful_transactions = saved.corrected_count
FROM saved
WHERE a.id = saved.assessment_id AND a.successful_transactions = saved.previous_count;

COMMIT;

-- To restore only these counters if needed, run the following in one transaction.
-- UPDATE fraud_assessments a SET successful_transactions = c.previous_count
-- FROM frm_success_count_corrections c
-- WHERE a.id = c.assessment_id AND a.successful_transactions = c.corrected_count;
