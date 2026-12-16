# Database migrations

Apply these scripts using the application's PostgreSQL database and an account
that can create indexes, functions, triggers and the pg_trgm extension.

```sh
psql -v ON_ERROR_STOP=1 -d frm_db -f database/performance-indexes.sql
psql -v ON_ERROR_STOP=1 -d frm_db -f database/scalability.sql
psql -v ON_ERROR_STOP=1 -d frm_db -f database/workflow-hardening.sql
```

Apply all three migrations before starting the new application build.
It backfills the search projection without changing payment or fraud assessment
records. It is transactional and can be rerun. Schedule the initial backfill
during a maintenance window on a large database because it holds write locks.
Run integration tests against a dedicated PostgreSQL database with all three scripts
applied. Do not run load tests against a live payment database.

## Pagination and search

The dashboard uses keyset pagination. Start with an empty cursor and page 0.
Pass the returned nextCursor with the same filters and the next page number.
The cursor encodes the stable sort boundary and filter scope. It confers no
authorization. Previous/next navigation retains the cursor for each visited page.
Refreshing or changing filters starts a new traversal. As with other live views,
changes to transactions' sort keys between page requests can change their order.

The existing offset API remains available through page 1000. Deep traversal
uses cursors. The legacy array endpoints return the complete list only when it
contains at most 500 transactions. Larger histories return HTTP 422 with
PAGINATION_REQUIRED and must use the paged endpoints.

The frm_admin_search table is a derived projection maintained by database
triggers on transactions, users, fraud assessments and rule results. Exact
canonical IDs use a B-tree lookup. Substring search uses pg_trgm, and separate
ordered indexes support risk and date traversal. Short or very common search
terms may still require broad scans.

## Cache and payment consistency

- The admin summary is cached for at most two seconds per process. Committed
  payment or challenge changes invalidate the local summary immediately.
  Direct database edits and changes made by other instances are visible on
  the next cache refresh.
- Fraud rule reads use a database revision updated by a trigger for every rules
  change, including direct SQL edits. The cache stores immutable rule settings.
  A version mismatch loads a fresh snapshot before evaluation.
- Every authenticated request checks the active session in PostgreSQL. Recent
  activity writes are coalesced to one update per five seconds. A logout or
  replacement is checked on every new request. The persisted idle timestamp
  can trail actual activity by up to five seconds.
- Payments verify the analyzed history again under the database user lock.
  When it changes, fraud analysis is retried outside the write transaction.
  Up to six attempts are allowed. If history keeps changing the request returns
  HTTP 409 PAYMENT_BUSY without writing a payment or assessment.

Run the fixed application on the updated port. Do not mix old and new payment
writers against a shared database because old builds lack history revalidation.

## Payment workflow hardening

Apply `workflow-hardening.sql` before deploying code that uses it. It adds two
columns and a per-user unique payment-key index without deleting any history.
Previously recorded transactions intentionally keep a null key.

- Every new payment request must include a client-generated UUID
  `idempotencyKey`, latitude in [-90, 90], longitude in [-180, 180], a positive
  amount with at most two decimal places and a PIN. Coordinates must be finite.
  The server validates geographic bounds, not whether the device location
  is genuine.
- Retry the same logical payment with the same UUID, amount and coordinates.
  The key is scoped to the authenticated user. Replays return the existing
  decision (including any later security-challenge resolution) and do not
  rerun the fraud analyzer or create another transaction/assessment. Reusing a
  key with different amount/coordinates yields HTTP 409 `IDEMPOTENCY_CONFLICT`.
  A confirmed wrong PIN is a failed attempt; a corrected PIN uses a new key.
  PINs are never included in the stored retry data. The user dashboard keeps
  its unconfirmed key in tab session storage across refreshes and failed
  requests, until a confirmed result or an explicit choice to start another
  payment.
- A security challenge expires 2 minutes after the original transaction
  timestamp. Verification and same-key replay enforce the deadline immediately;
  a cleanup job also scans up to 100 abandoned transactions every 2 seconds
  and transitions them to FAILED, records `challenge_expired=true` and
  updates the fraud assessment in the same transaction. The FAILED filter
  includes cancellations, which the dashboards label Cancelled (expired).
  The server checks the two-minute deadline again after answer verification,
  and the authenticated payment-status endpoint also settles overdue pending
  payments without requiring an answer. The modal counts down using the
  server's remaining duration; it confirms the actual outcome when time runs out.
  Changing the deadline from ten to two minutes requires no additional schema
  migration after workflow-hardening.sql has been applied.
  Existing overdue pending payments will also be expired when this build runs.
- Malformed, missing, non-finite, out-of-range or internally inconsistent
  analyzer responses fail closed as HTTP 503 `FRAUD_ANALYSIS_UNAVAILABLE`.
  This does not create a payment or fraud-assessment record.

The application still uses Hibernate schema validation; the migration is a
required deployment step, not an automatic schema alteration. Do not run older
payment writers after deploying it, because they do not require a key or enforce
challenge expiry.

### Verification

Run database-independent tests:

```sh
./mvnw -Dtest=PerformanceRegressionTests,RepositoryQueryTests,WorkflowHardeningTests test
node --test src/test/js/*.test.cjs
(cd fraud-analysis-service && python -m unittest discover -s tests -v)
```

Run `./mvnw test` against a dedicated, migrated PostgreSQL test database to
also exercise database-backed workflow, replay, expiry, and uniqueness tests.
