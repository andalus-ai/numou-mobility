package tech.kayys.numou.mobility.api;

import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.vertx.RunOnVertxContext;
import io.quarkus.test.vertx.UniAsserter;
import io.smallrye.mutiny.Uni;
import io.vertx.mutiny.pgclient.PgPool;
import io.vertx.mutiny.sqlclient.Tuple;
import jakarta.inject.Inject;
import org.junit.jupiter.api.Test;
import tech.kayys.numou.mobility.driver.spi.DriverLocationIndex;
import tech.kayys.numou.mobility.kernel.domain.DriverId;
import tech.kayys.numou.mobility.kernel.domain.VehicleType;
import tech.kayys.numou.mobility.kernel.geo.LatLng;
import tech.kayys.numou.mobility.persistence.PgDriverLocationIndex;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * PostgreSQL contract tests for the production driver-location adapter.
 * Run with -Ppg-integration against the dedicated, migrated Mobility test database.
 */
@QuarkusTest
class DriverLocationPostgresIntegrationTest {
    private static final Instant NOW = Instant.parse("2026-01-01T00:00:00Z");
    private static final LatLng CENTER = new LatLng(0.0, 0.0);

    @Inject
    PgDriverLocationIndex index;

    @Inject
    PgPool pool;

    @Test
    @RunOnVertxContext
    void nearbyEnforcesTenantVehicleAvailabilityFreshnessExactRadiusOrderingAndLimit(UniAsserter asserter) {
        UUID tenantA = UUID.randomUUID();
        UUID tenantB = UUID.randomUUID();
        var nearest = fix("00000000-0000-0000-0000-000000000101", 0.0005, 0.0, VehicleType.CAR, true, NOW);
        var farther = fix("00000000-0000-0000-0000-000000000102", 0.0010, 0.0, VehicleType.CAR, true, NOW);
        var outsideRadius = fix("00000000-0000-0000-0000-000000000103", 0.0049, 0.0, VehicleType.CAR, true, NOW);
        var unavailable = fix("00000000-0000-0000-0000-000000000104", 0.0002, 0.0, VehicleType.CAR, false, NOW);
        var wrongVehicle = fix("00000000-0000-0000-0000-000000000105", 0.0001, 0.0, VehicleType.BIKE, true, NOW);
        var stale = fix("00000000-0000-0000-0000-000000000106", 0.0001, 0.0, VehicleType.CAR, true, NOW.minusSeconds(1));
        var otherTenant = fix("00000000-0000-0000-0000-000000000107", 0.0001, 0.0, VehicleType.CAR, true, NOW);

        asserter.execute(() -> index.upsert(tenantA, nearest));
        asserter.execute(() -> index.upsert(tenantA, farther));
        asserter.execute(() -> index.upsert(tenantA, outsideRadius));
        asserter.execute(() -> index.upsert(tenantA, unavailable));
        asserter.execute(() -> index.upsert(tenantA, wrongVehicle));
        asserter.execute(() -> index.upsert(tenantA, stale));
        asserter.execute(() -> index.upsert(tenantB, otherTenant));

        asserter.assertThat(() -> index.nearby(tenantA, CENTER, 500.0, VehicleType.CAR, NOW, 10), results -> {
            assertEquals(List.of(nearest.driverId(), farther.driverId()),
                    results.stream().map(n -> n.fix().driverId()).toList());
            assertTrue(results.get(0).distanceMeters() <= results.get(1).distanceMeters());
        });
        asserter.assertThat(() -> index.nearby(tenantA, CENTER, 500.0, VehicleType.CAR, NOW, 1), results ->
                assertEquals(List.of(nearest.driverId()), results.stream().map(n -> n.fix().driverId()).toList()));
    }

    @Test
    @RunOnVertxContext
    void upsertMovesTheIndexedCellAndRemoveClearsThePersistedFix(UniAsserter asserter) {
        UUID tenant = UUID.randomUUID();
        var id = DriverId.of("00000000-0000-0000-0000-000000000121");
        var original = new DriverLocationIndex.Fix(id, VehicleType.CAR, new LatLng(0.0005, 0.0),
                0.0, 0.0, NOW, true);
        var moved = new DriverLocationIndex.Fix(id, VehicleType.CAR, new LatLng(0.0200, 0.0),
                0.0, 0.0, NOW.plusSeconds(5), true);

        asserter.execute(() -> index.upsert(tenant, original));
        asserter.execute(() -> index.upsert(tenant, moved));
        asserter.assertThat(() -> index.nearby(tenant, CENTER, 500.0, VehicleType.CAR, NOW, 10),
                results -> assertTrue(results.isEmpty()));
        asserter.assertThat(() -> index.last(tenant, id), last -> {
            assertTrue(last.isPresent());
            assertEquals(moved, last.get());
        });
        asserter.execute(() -> index.remove(tenant, id));
        asserter.assertThat(() -> index.last(tenant, id), last -> assertTrue(last.isEmpty()));
        asserter.assertThat(() -> index.nearby(tenant, moved.at(), 500.0, VehicleType.CAR, NOW, 10),
                results -> assertTrue(results.isEmpty()));
    }

    @Test
    @RunOnVertxContext
    void availabilityMutationIsTenantScopedAndDoesNotChangeCoordinates(UniAsserter asserter) {
        UUID tenantA = UUID.randomUUID();
        UUID tenantB = UUID.randomUUID();
        var fix = fix("00000000-0000-0000-0000-000000000131", 0.0005, 0.0, VehicleType.CAR, true, NOW);

        asserter.execute(() -> index.upsert(tenantA, fix));
        asserter.execute(() -> index.setAvailable(tenantB, fix.driverId(), false));
        asserter.assertThat(() -> index.last(tenantA, fix.driverId()), last -> {
            assertTrue(last.isPresent());
            assertTrue(last.get().available());
        });
        asserter.execute(() -> index.setAvailable(tenantA, fix.driverId(), false));
        asserter.assertThat(() -> index.last(tenantA, fix.driverId()), last -> {
            assertTrue(last.isPresent());
            assertEquals(fix.at(), last.get().at());
            assertFalse(last.get().available());
        });
        asserter.assertThat(() -> index.nearby(tenantA, CENTER, 500.0, VehicleType.CAR, NOW, 10),
                results -> assertTrue(results.isEmpty()));
    }

    @Test
    @RunOnVertxContext
    void rowLevelSecurityScopesRowsToTransactionTenantAndFailsClosedWithoutTenant(UniAsserter asserter) {
        UUID tenantA = UUID.randomUUID();
        UUID tenantB = UUID.randomUUID();
        var fixA = fix("00000000-0000-0000-0000-000000000141", 0.0005, 0.0, VehicleType.CAR, true, NOW);
        var fixB = fix("00000000-0000-0000-0000-000000000142", 0.0006, 0.0, VehicleType.CAR, true, NOW);

        asserter.execute(() -> index.upsert(tenantA, fixA));
        asserter.execute(() -> index.upsert(tenantB, fixB));
        asserter.assertThat(() -> visibleLocationCount(null), count -> assertEquals(0L, count));
        asserter.assertThat(() -> visibleLocationCount(tenantA), count -> assertEquals(1L, count));
        asserter.assertThat(() -> visibleLocationCount(tenantB), count -> assertEquals(1L, count));
        asserter.assertThat(() -> visibleStateCount(null), count -> assertEquals(0L, count));
        asserter.assertThat(() -> visibleStateCount(tenantA), count -> assertEquals(1L, count));
        asserter.assertThat(() -> visibleStateCount(tenantB), count -> assertEquals(1L, count));
        asserter.execute(() -> index.remove(tenantA, fixA.driverId()));
        asserter.execute(() -> index.remove(tenantB, fixB.driverId()));
    }


    @Test
    @RunOnVertxContext
    void staleGpsCannotResurrectOfflineDriverDuringFirstInsertRace(UniAsserter asserter) {
        UUID tenant = UUID.randomUUID();
        List<UUID> drivers = java.util.stream.IntStream.range(0, 20).mapToObj(i -> UUID.randomUUID()).toList();
        drivers.forEach(driver -> {
            var fix = versionedFix(driver, 0.0005, 0.0, true, NOW, 10L, true);
            asserter.execute(() -> concurrently(index.upsert(tenant, fix),
                    index.remove(tenant, fix.driverId(), 11L)));
            asserter.assertThat(() -> index.last(tenant, fix.driverId()), last -> assertTrue(last.isEmpty()));
            asserter.assertThat(() -> state(tenant, fix.driverId()), state -> {
                assertEquals(11L, state.version());
                assertFalse(state.available());
                assertFalse(state.trackable());
            });
        });
    }

    @Test
    @RunOnVertxContext
    void staleGpsCannotRestoreDispatchAvailabilityAfterConcurrentRideClaim(UniAsserter asserter) {
        UUID tenant = UUID.randomUUID();
        UUID driver = UUID.randomUUID();
        var initial = versionedFix(driver, 0.0005, 0.0, true, NOW, 20L, true);
        var delayed = versionedFix(driver, 0.0008, 0.0, true, NOW.plusSeconds(5), 20L, true);

        asserter.execute(() -> index.upsert(tenant, initial));
        asserter.execute(() -> concurrently(index.upsert(tenant, delayed),
                index.setAvailable(tenant, initial.driverId(), false, 21L)));
        asserter.assertThat(() -> index.last(tenant, initial.driverId()), last -> {
            assertTrue(last.isPresent());
            assertFalse(last.get().available());
        });
        asserter.assertThat(() -> index.nearby(tenant, CENTER, 500.0, VehicleType.CAR, NOW, 10),
                results -> assertTrue(results.isEmpty()));
        asserter.assertThat(() -> state(tenant, initial.driverId()), state -> {
            assertEquals(21L, state.version());
            assertFalse(state.available());
            assertTrue(state.trackable());
        });
    }

    @Test
    @RunOnVertxContext
    void delayedOfflineRemovalCannotRollBackNewerOnlineRevision(UniAsserter asserter) {
        UUID tenant = UUID.randomUUID();
        UUID driver = UUID.randomUUID();
        var initial = versionedFix(driver, 0.0005, 0.0, true, NOW, 30L, true);

        asserter.execute(() -> index.upsert(tenant, initial));
        asserter.execute(() -> concurrently(index.remove(tenant, initial.driverId(), 31L),
                index.setAvailable(tenant, initial.driverId(), true, 32L)));
        asserter.assertThat(() -> state(tenant, initial.driverId()), state -> {
            assertEquals(32L, state.version());
            assertTrue(state.available());
            assertTrue(state.trackable());
        });
        // If the offline transaction won first, a fresh heartbeat is what recreates the ephemeral coordinate row.
        var heartbeat = versionedFix(driver, 0.0006, 0.0, true, NOW.plusSeconds(10), 32L, true);
        asserter.execute(() -> index.upsert(tenant, heartbeat));
        asserter.assertThat(() -> index.last(tenant, heartbeat.driverId()), last -> {
            assertTrue(last.isPresent());
            assertTrue(last.get().available());
            assertEquals(heartbeat.at(), last.get().at());
        });
    }

    @Test
    @RunOnVertxContext
    void staleGpsCanReconcileAvailabilityButCannotMoveCoordinatesBackwards(UniAsserter asserter) {
        UUID tenant = UUID.randomUUID();
        UUID driver = UUID.randomUUID();
        var newest = versionedFix(driver, 0.0010, 0.0, true, NOW.plusSeconds(20), 40L, true);
        var delayed = versionedFix(driver, 0.0005, 0.0, true, NOW.plusSeconds(10), 40L, true);

        asserter.execute(() -> index.upsert(tenant, newest));
        asserter.execute(() -> concurrently(index.upsert(tenant, delayed),
                index.setAvailable(tenant, newest.driverId(), false, 41L)));
        asserter.assertThat(() -> index.last(tenant, newest.driverId()), last -> {
            assertTrue(last.isPresent());
            assertEquals(newest.at(), last.get().at());
            assertEquals(newest.recordedAt(), last.get().recordedAt());
            assertFalse(last.get().available());
        });
    }

    private Uni<Void> concurrently(Uni<?> first, Uni<?> second) {
        return Uni.combine().all().unis(first, second).asTuple().replaceWithVoid();
    }

    private Uni<State> state(UUID tenantId, DriverId driverId) {
        return pool.withTransaction(connection -> connection
                .preparedQuery("SELECT set_config('app.tenant_id', $1, true)")
                .execute(Tuple.of(tenantId.toString()))
                .flatMap(ignored -> connection.preparedQuery("""
                        SELECT state_version, available, trackable
                        FROM driver_location_state
                        WHERE tenant_id = $1 AND driver_id = $2
                        """).execute(Tuple.of(tenantId, driverId.value())))
                .map(rows -> {
                    var row = rows.iterator().next();
                    return new State(row.getLong("state_version"), row.getBoolean("available"), row.getBoolean("trackable"));
                }));
    }

    private record State(long version, boolean available, boolean trackable) { }

    private static DriverLocationIndex.Fix versionedFix(
            UUID id, double latitude, double longitude, boolean available, Instant recordedAt,
            long stateVersion, boolean trackable) {
        return new DriverLocationIndex.Fix(DriverId.of(id), VehicleType.CAR, new LatLng(latitude, longitude),
                0.0, 0.0, recordedAt, available, stateVersion, trackable);
    }


    @Test
    @RunOnVertxContext
    void permanentPurgeRemovesCoordinatesAndDurableStateForErasure(UniAsserter asserter) {
        UUID tenant = UUID.randomUUID();
        UUID driver = UUID.randomUUID();
        var fix = versionedFix(driver, 0.0005, 0.0, true, NOW, 50L, true);

        asserter.execute(() -> index.upsert(tenant, fix));
        asserter.assertThat(() -> visibleStateCount(tenant), count -> assertEquals(1L, count));
        asserter.execute(() -> index.purge(tenant, fix.driverId()));
        asserter.assertThat(() -> index.last(tenant, fix.driverId()), last -> assertTrue(last.isEmpty()));
        asserter.assertThat(() -> visibleStateCount(tenant), count -> assertEquals(0L, count));
        asserter.assertThat(() -> visibleLocationCount(tenant), count -> assertEquals(0L, count));
    }

    private Uni<Long> visibleStateCount(UUID tenantId) {
        return pool.withTransaction(connection -> {
            Uni<Void> setTenant = tenantId == null
                    ? Uni.createFrom().voidItem()
                    : connection.preparedQuery("SELECT set_config('app.tenant_id', $1, true)")
                            .execute(Tuple.of(tenantId.toString()))
                            .replaceWithVoid();
            return setTenant
                    .flatMap(ignored -> connection.query("SELECT count(*) AS total FROM driver_location_state").execute())
                    .map(rows -> rows.iterator().next().getLong("total"));
        });
    }

    private Uni<Long> visibleLocationCount(UUID tenantId) {
        return pool.withTransaction(connection -> {
            Uni<Void> setTenant = tenantId == null
                    ? Uni.createFrom().voidItem()
                    : connection.preparedQuery("SELECT set_config('app.tenant_id', $1, true)")
                            .execute(Tuple.of(tenantId.toString()))
                            .replaceWithVoid();
            return setTenant
                    .flatMap(ignored -> connection.query("SELECT count(*) AS total FROM driver_location").execute())
                    .map(rows -> rows.iterator().next().getLong("total"));
        });
    }

    private static DriverLocationIndex.Fix fix(
            String id, double latitude, double longitude, VehicleType vehicle, boolean available, Instant recordedAt) {
        return new DriverLocationIndex.Fix(
                DriverId.of(id), vehicle, new LatLng(latitude, longitude), 0.0, 0.0, recordedAt, available);
    }
}
