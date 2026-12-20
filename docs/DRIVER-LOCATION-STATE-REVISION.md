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

The state projection is durable while the coordinate table remains UNLOGGED. After a database restart, coordinates are expected to repopulate from fresh heartbeats; the durable revision prevents an old in-flight request from resurrecting an obsolete availability state. Permanent data erasure must remove both the location and its state row. The index now exposes an explicit tenant-scoped `purge` operation for that purpose; ordinary offline transitions must continue to use versioned `remove` so their tombstones remain. The repository does not yet have a Driver aggregate deletion/data-subject workflow, so the future erasure orchestrator must revoke the driver's ability to submit new fixes, drain or invalidate in-flight location commands, and only then call `purge`. Until that orchestration exists, `purge` is a projection cleanup primitive—not a complete driver data-subject workflow.

## Compatibility

DriverLocationIndex retains the original methods and constructors for source compatibility. New lifecycle paths use the revision-aware overloads. The in-memory and PostgreSQL adapters now implement the same revision behavior. `purge` is a separate permanent-erasure operation and is not interchangeable with offline `remove`. Any additional adapter (including Redis) must implement the same monotonic revision contract rather than relying on the compatibility defaults.

## Verification

The opt-in PostgreSQL suite now exercises the production adapter against a real PostgreSQL database. It covers the first-insert/offline race, a delayed GPS fix racing with a ride claim, a stale offline removal racing with a newer online revision, stale coordinate timestamps, tenant RLS on both projection tables, and permanent projection purge.

Run it from the repository root against a dedicated database (never production):

```bash
DB_HOST=localhost DB_PORT=5432 DB_NAME=numou_test DB_USER=numou DB_PASSWORD=numou mvn -B -ntp -pl mobility-api -am -Ppg-integration -Dtest=DriverLocationPostgresIntegrationTest -Dsurefire.failIfNoSpecifiedTests=false verify
```

The PostgreSQL job in the existing Maven CI workflow provisions PostgreSQL 16 and creates a non-superuser, NOBYPASSRLS application role so RLS tests are meaningful. The workflow result—not source inspection—is the evidence gate.

The concurrency cases run both operations in parallel and assert the committed final state. Before production sign-off, also run the suite repeatedly under realistic connection-pool contention and verify the full reactor. Load/soak testing remains separate.
