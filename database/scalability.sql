-- Install before starting the updated application. Requires PostgreSQL pg_trgm.
-- The projection and version row are maintained transactionally, including SQL edits.
\set ON_ERROR_STOP on
BEGIN;
CREATE EXTENSION IF NOT EXISTS pg_trgm;

CREATE TABLE IF NOT EXISTS frm_admin_search (
    transaction_pk bigint PRIMARY KEY REFERENCES transactions(id) ON DELETE CASCADE,
    transaction_code varchar(50) NOT NULL,
    created_at timestamp NOT NULL,
    status varchar(30) NOT NULL,
    combined_risk double precision,
    search_text text NOT NULL
);

CREATE OR REPLACE FUNCTION frm_admin_search_refresh(target bigint) RETURNS void
LANGUAGE sql AS $$
    INSERT INTO frm_admin_search(transaction_pk,transaction_code,created_at,status,combined_risk,search_text)
    SELECT t.id,t.transaction_id,t.created_at,t.status,a.combined_risk,
        lower(concat(t.transaction_id,' ',u.id,' ',u.name,' ',u.email,' ',t.amount,' ',
            t.latitude,' ',t.longitude,' ',a.risk_score,' ',a.combined_risk,' ',t.status,' ',
            replace(t.created_at::text,' ','T'),' ',a.behavior_category,' ',
            (SELECT string_agg(r.rule_code,' ' ORDER BY r.id) FROM fraud_rule_results r
             WHERE r.fraud_assessment_id=a.id)))
    FROM transactions t JOIN users u ON u.id=t.user_id
    LEFT JOIN fraud_assessments a ON a.transaction_id=t.id
    WHERE t.id=target
    ON CONFLICT(transaction_pk) DO UPDATE SET
        transaction_code=excluded.transaction_code, created_at=excluded.created_at,
        status=excluded.status, combined_risk=excluded.combined_risk, search_text=excluded.search_text;
$$;

CREATE OR REPLACE FUNCTION frm_admin_search_tx_trigger() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    PERFORM frm_admin_search_refresh(NEW.id);
    RETURN NEW;
END $$;
CREATE OR REPLACE FUNCTION frm_admin_search_assessment_trigger() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF TG_OP <> 'INSERT' THEN PERFORM frm_admin_search_refresh(OLD.transaction_id); END IF;
    IF TG_OP <> 'DELETE' AND (TG_OP='INSERT' OR NEW.transaction_id<>OLD.transaction_id) THEN
        PERFORM frm_admin_search_refresh(NEW.transaction_id);
    END IF;
    RETURN NULL;
END $$;
CREATE OR REPLACE FUNCTION frm_admin_search_rule_trigger() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF TG_OP <> 'INSERT' THEN
        PERFORM frm_admin_search_refresh(a.transaction_id) FROM fraud_assessments a WHERE a.id=OLD.fraud_assessment_id;
    END IF;
    IF TG_OP <> 'DELETE' AND (TG_OP='INSERT' OR NEW.fraud_assessment_id<>OLD.fraud_assessment_id) THEN
        PERFORM frm_admin_search_refresh(a.transaction_id) FROM fraud_assessments a WHERE a.id=NEW.fraud_assessment_id;
    END IF;
    RETURN NULL;
END $$;
CREATE OR REPLACE FUNCTION frm_admin_search_user_trigger() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    PERFORM frm_admin_search_refresh(t.id) FROM transactions t WHERE t.user_id=NEW.id;
    RETURN NEW;
END $$;

CREATE OR REPLACE TRIGGER frm_search_tx AFTER INSERT OR UPDATE OF transaction_id,user_id,amount,latitude,longitude,created_at,status
ON transactions FOR EACH ROW EXECUTE FUNCTION frm_admin_search_tx_trigger();
CREATE OR REPLACE TRIGGER frm_search_assessment AFTER INSERT OR DELETE OR UPDATE OF transaction_id,risk_score,combined_risk,behavior_category
ON fraud_assessments FOR EACH ROW EXECUTE FUNCTION frm_admin_search_assessment_trigger();
CREATE OR REPLACE TRIGGER frm_search_rule AFTER INSERT OR DELETE OR UPDATE OF fraud_assessment_id,rule_code
ON fraud_rule_results FOR EACH ROW EXECUTE FUNCTION frm_admin_search_rule_trigger();
CREATE OR REPLACE TRIGGER frm_search_user AFTER UPDATE OF name,email ON users FOR EACH ROW
WHEN (OLD.name IS DISTINCT FROM NEW.name OR OLD.email IS DISTINCT FROM NEW.email)
EXECUTE FUNCTION frm_admin_search_user_trigger();

CREATE OR REPLACE FUNCTION frm_admin_search_truncate_trigger() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    PERFORM frm_admin_search_refresh(t.id) FROM transactions t;
    RETURN NULL;
END $$;
CREATE OR REPLACE TRIGGER frm_search_assessment_truncate AFTER TRUNCATE ON fraud_assessments
FOR EACH STATEMENT EXECUTE FUNCTION frm_admin_search_truncate_trigger();
CREATE OR REPLACE TRIGGER frm_search_rule_truncate AFTER TRUNCATE ON fraud_rule_results
FOR EACH STATEMENT EXECUTE FUNCTION frm_admin_search_truncate_trigger();

-- Backfill existing transactions in one set-based operation. Trigger-created
-- rows are upserted so rerunning this migration is safe.
INSERT INTO frm_admin_search(transaction_pk,transaction_code,created_at,status,combined_risk,search_text)
SELECT t.id,t.transaction_id,t.created_at,t.status,a.combined_risk,
    lower(concat(t.transaction_id,' ',u.id,' ',u.name,' ',u.email,' ',t.amount,' ',
        t.latitude,' ',t.longitude,' ',a.risk_score,' ',a.combined_risk,' ',t.status,' ',
        replace(t.created_at::text,' ','T'),' ',a.behavior_category,' ',r.codes))
FROM transactions t JOIN users u ON u.id=t.user_id
LEFT JOIN fraud_assessments a ON a.transaction_id=t.id
LEFT JOIN (SELECT fraud_assessment_id,string_agg(rule_code,' ' ORDER BY id) codes
           FROM fraud_rule_results GROUP BY fraud_assessment_id) r ON r.fraud_assessment_id=a.id
ON CONFLICT(transaction_pk) DO UPDATE SET transaction_code=excluded.transaction_code,
    created_at=excluded.created_at,status=excluded.status,combined_risk=excluded.combined_risk,search_text=excluded.search_text;

CREATE INDEX IF NOT EXISTS frm_search_text_trgm_idx ON frm_admin_search USING gin(search_text gin_trgm_ops);
CREATE INDEX IF NOT EXISTS frm_search_code_idx ON frm_admin_search (lower(transaction_code));
CREATE INDEX IF NOT EXISTS frm_search_recent_idx ON frm_admin_search (created_at DESC,transaction_pk DESC);
CREATE INDEX IF NOT EXISTS frm_search_oldest_seek_idx ON frm_admin_search (created_at ASC,(-transaction_pk) ASC);
CREATE INDEX IF NOT EXISTS frm_search_status_recent_idx ON frm_admin_search (status,created_at DESC,transaction_pk DESC);
CREATE INDEX IF NOT EXISTS frm_search_risk_desc_seek_idx ON frm_admin_search ((coalesce(combined_risk, '-Infinity'::double precision)) DESC,created_at DESC,transaction_pk DESC);
CREATE INDEX IF NOT EXISTS frm_search_risk_asc_seek_idx ON frm_admin_search ((coalesce(-combined_risk, '-Infinity'::double precision)) DESC,created_at DESC,transaction_pk DESC);
CREATE INDEX IF NOT EXISTS transactions_user_status_created_idx ON transactions (user_id,status,created_at DESC);

CREATE SEQUENCE IF NOT EXISTS frm_rule_revision_seq;
CREATE TABLE IF NOT EXISTS frm_rule_revision (singleton boolean PRIMARY KEY CHECK(singleton), revision bigint NOT NULL);
INSERT INTO frm_rule_revision(singleton,revision) VALUES(true,0) ON CONFLICT DO NOTHING;
CREATE OR REPLACE FUNCTION frm_bump_rule_revision() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    UPDATE frm_rule_revision SET revision=nextval('frm_rule_revision_seq') WHERE singleton;
    RETURN NULL;
END $$;
CREATE OR REPLACE TRIGGER frm_rule_revision_trigger AFTER INSERT OR UPDATE OR DELETE OR TRUNCATE ON frm_rules
FOR EACH STATEMENT EXECUTE FUNCTION frm_bump_rule_revision();
COMMIT;
ANALYZE frm_admin_search;
