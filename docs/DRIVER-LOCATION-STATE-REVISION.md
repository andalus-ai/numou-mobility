# Driver location state revision

## Why this projection exists

The live coordinate row is intentionally high-volume and ephemeral. Driver eligibility is not: it belongs to the versioned Driver aggregate. A timestamp-only location upsert cannot protect the first insert (there is no conflicting row yet), and an availability update that finds no location row cannot leave a tombstone for a delayed GPS request.

This follow-up adds a small durable driver_location_state projection keyed by (tenant_id, driver_id). It stores only the aggregate revision, dispatch availability and whether the driver may still be location-tracked. Coordinates remain in the existing UNLOGGED driver_location table.

## Ordering contract

- Every driver lifecycle mutation passes the aggregate snapshot revision to the location index.
- GPS fixes carry the revision and lifecycle flags observed when the application loaded the aggregate.
- The PostgreSQL adapter locks the durable state row for ordering, and writes a new durable state revision only when the incoming aggregate revision is newer; ordinary same-revision GPS heartbeats do not rewrite the durable state row.
- An older GPS fix may update coordinates only when its timestamp is newer, but it cannot roll availability or trackability back to an older aggregate revision.
- An offline transition records a non-trackable tombstone before deleting the coordinate row. A delayed fix with an older revision cannot recreate that row.
- An online transition, trip claim, and trip release all update the state projection with the aggregate revision. A trip claim makes the driver non-dispatchable without marking the active ride's location untrackable.
- The state table uses the same transaction-local app.tenant_id RLS context as the other high-frequency Mobility tables.

## Recovery and retention

The state projection is durable while the coordinate table remains UNLOGGED. After a database restart, coordinates are expected to repopulate from fresh heartbeats; the durable revision prevents an old in-flight request from resurrecting an obsolete availability state. Driver deletion/tenant erasure must remove both the location and its state row; wire that into the existing driver erasure lifecycle before production rollout.

## Compatibility

DriverLocationIndex retains the original methods and constructors for source compatibility. New lifecycle paths use the revision-aware overloads. Any additional adapter (including Redis) must implement the same monotonic revision contract rather than relying on the compatibility defaults.

## Verification still required

The source and SQL contract tests are not a substitute for PostgreSQL concurrency tests. Before production sign-off, run the migration against the supported PostgreSQL version and test both orderings with concurrent transactions:

1. An old GPS upsert races with goOffline; after both commit, the location row must be absent and the durable state must be non-trackable.
2. An old GPS upsert races with claim; after both commit, the row may remain for active-trip tracking but must not be dispatchable.
3. An old remove races with a newer goOnline; the newer location/state must survive.
4. Two fixes with reversed timestamps and state revisions must preserve the newest coordinate timestamp and newest lifecycle revision independently.
5. Repeat every case across two tenants and assert no cross-tenant reads or writes.

No Maven build, PostgreSQL migration run, concurrency test or load test is claimed by this change.
