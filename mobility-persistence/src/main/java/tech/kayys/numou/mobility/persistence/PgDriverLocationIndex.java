package tech.kayys.numou.mobility.persistence;

import io.smallrye.mutiny.Uni;
import io.vertx.mutiny.pgclient.PgPool;
import io.vertx.mutiny.sqlclient.Row;
import io.vertx.mutiny.sqlclient.Tuple;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import tech.kayys.numou.mobility.driver.spi.DriverLocationIndex;
import tech.kayys.numou.mobility.kernel.domain.DriverId;
import tech.kayys.numou.mobility.kernel.domain.VehicleType;
import tech.kayys.numou.mobility.kernel.geo.GeoCell;
import tech.kayys.numou.mobility.kernel.geo.LatLng;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.StreamSupport;

/**
 * PostgreSQL live-location projection. A small durable state row serializes lifecycle revisions with GPS ingestion;
 * the high-volume coordinates remain in the UNLOGGED location table.
 */
@ApplicationScoped
public class PgDriverLocationIndex implements DriverLocationIndex {

    static final String UPSERT_STATE = """
            INSERT INTO driver_location_state (tenant_id, driver_id, state_version, available, trackable)
            VALUES ($1, $2, $11, $10, $12)
            ON CONFLICT (tenant_id, driver_id) DO UPDATE SET
                state_version = EXCLUDED.state_version,
                available = EXCLUDED.available,
                trackable = EXCLUDED.trackable
            WHERE EXCLUDED.state_version > driver_location_state.state_version""";
    static final String LOCK_STATE = """
            SELECT available, trackable
            FROM driver_location_state
            WHERE tenant_id = $1 AND driver_id = $2
            FOR UPDATE""";
    static final String UPSERT_LOCATION = """
            INSERT INTO driver_location (tenant_id, driver_id, vehicle, cell, lat, lng, heading, speed_kmh, recorded_at, available)
            VALUES ($1, $2, $3, $4, $5, $6, $7, $8, $9, $10)
            ON CONFLICT (tenant_id, driver_id) DO UPDATE SET
                vehicle = CASE WHEN EXCLUDED.recorded_at > driver_location.recorded_at THEN EXCLUDED.vehicle ELSE driver_location.vehicle END,
                cell = CASE WHEN EXCLUDED.recorded_at > driver_location.recorded_at THEN EXCLUDED.cell ELSE driver_location.cell END,
                lat = CASE WHEN EXCLUDED.recorded_at > driver_location.recorded_at THEN EXCLUDED.lat ELSE driver_location.lat END,
                lng = CASE WHEN EXCLUDED.recorded_at > driver_location.recorded_at THEN EXCLUDED.lng ELSE driver_location.lng END,
                heading = CASE WHEN EXCLUDED.recorded_at > driver_location.recorded_at THEN EXCLUDED.heading ELSE driver_location.heading END,
                speed_kmh = CASE WHEN EXCLUDED.recorded_at > driver_location.recorded_at THEN EXCLUDED.speed_kmh ELSE driver_location.speed_kmh END,
                recorded_at = GREATEST(EXCLUDED.recorded_at, driver_location.recorded_at),
                available = EXCLUDED.available
            WHERE EXCLUDED.recorded_at > driver_location.recorded_at
               OR EXCLUDED.available IS DISTINCT FROM driver_location.available""";

    static final String SET_AVAILABLE = """
            WITH state AS (
                INSERT INTO driver_location_state (tenant_id, driver_id, state_version, available, trackable)
                VALUES ($1, $2, $4, $3, TRUE)
                ON CONFLICT (tenant_id, driver_id) DO UPDATE SET
                    state_version = GREATEST(driver_location_state.state_version, EXCLUDED.state_version),
                    available = CASE WHEN EXCLUDED.state_version > driver_location_state.state_version
                                     THEN EXCLUDED.available ELSE driver_location_state.available END,
                    trackable = CASE WHEN EXCLUDED.state_version > driver_location_state.state_version
                                     THEN TRUE ELSE driver_location_state.trackable END
                RETURNING available, trackable
            )
            UPDATE driver_location AS location
            SET available = state.available
            FROM state
            WHERE location.tenant_id = $1 AND location.driver_id = $2 AND state.trackable""";

    static final String REMOVE = """
            WITH state AS (
                INSERT INTO driver_location_state (tenant_id, driver_id, state_version, available, trackable)
                VALUES ($1, $2, $3, FALSE, FALSE)
                ON CONFLICT (tenant_id, driver_id) DO UPDATE SET
                    state_version = GREATEST(driver_location_state.state_version, EXCLUDED.state_version),
                    available = CASE WHEN EXCLUDED.state_version > driver_location_state.state_version
                                     THEN FALSE ELSE driver_location_state.available END,
                    trackable = CASE WHEN EXCLUDED.state_version > driver_location_state.state_version
                                     THEN FALSE ELSE driver_location_state.trackable END
                RETURNING trackable
            )
            DELETE FROM driver_location AS location
            USING state
            WHERE location.tenant_id = $1 AND location.driver_id = $2 AND NOT state.trackable""";

    static final String LEGACY_SET_AVAILABLE = """
            WITH state AS (
                INSERT INTO driver_location_state (tenant_id, driver_id, state_version, available, trackable)
                VALUES ($1, $2, 0, $3, TRUE)
                ON CONFLICT (tenant_id, driver_id) DO UPDATE
                    SET available = EXCLUDED.available
                RETURNING available, trackable
            )
            UPDATE driver_location AS location
            SET available = state.available
            FROM state
            WHERE location.tenant_id = $1 AND location.driver_id = $2 AND state.trackable""";
    static final String LEGACY_REMOVE =
            "DELETE FROM driver_location WHERE tenant_id = $1 AND driver_id = $2";
    static final String PURGE = """
            WITH removed_location AS (
                DELETE FROM driver_location WHERE tenant_id = $1 AND driver_id = $2 RETURNING 1
            ),
            removed_state AS (
                DELETE FROM driver_location_state WHERE tenant_id = $1 AND driver_id = $2 RETURNING 1
            )
            SELECT 1""";
    static final String LAST = """
            SELECT location.driver_id, location.vehicle, location.lat, location.lng, location.heading, location.speed_kmh,
                   location.recorded_at, state.available, state.state_version
            FROM driver_location AS location
            JOIN driver_location_state AS state
              ON state.tenant_id = location.tenant_id AND state.driver_id = location.driver_id
            WHERE location.tenant_id = $1 AND location.driver_id = $2 AND state.trackable""";
    static final String NEARBY = """
            SELECT location.driver_id, location.vehicle, location.lat, location.lng, location.heading, location.speed_kmh,
                   location.recorded_at, state.available, state.state_version
            FROM driver_location AS location
            JOIN driver_location_state AS state
              ON state.tenant_id = location.tenant_id AND state.driver_id = location.driver_id
            WHERE location.tenant_id = $1 AND location.vehicle = $2 AND location.available AND state.available
              AND state.trackable AND location.cell = ANY($3) AND location.recorded_at >= $4""";

    @Inject
    PgPool pool;

    @Override
    public Uni<Void> upsert(UUID tenantId, Fix f) {
        Objects.requireNonNull(tenantId, "tenantId");
        Objects.requireNonNull(f, "fix");
        return PgTenantPool.run(pool, tenantId, c -> {
            Tuple stateRevision = Tuple.tuple()
                    .addUUID(tenantId).addUUID(f.driverId().value()).addString(f.vehicle().name()).addString(GeoCell.of(f.at()).key())
                    .addDouble(f.at().lat()).addDouble(f.at().lng()).addFloat((float) f.headingDegrees()).addFloat((float) f.speedKmh())
                    .addOffsetDateTime(utc(f.recordedAt())).addBoolean(f.available()).addLong(f.stateVersion()).addBoolean(f.trackable());
            return c.preparedQuery(UPSERT_STATE).execute(stateRevision)
                    .flatMap(ignored -> c.preparedQuery(LOCK_STATE).execute(Tuple.of(tenantId, f.driverId().value())))
                    .flatMap(rows -> {
                        Row state = rows.iterator().next();
                        if (!state.getBoolean("trackable")) return Uni.createFrom().voidItem();
                        return c.preparedQuery(UPSERT_LOCATION).execute(Tuple.tuple()
                                .addUUID(tenantId).addUUID(f.driverId().value()).addString(f.vehicle().name())
                                .addString(GeoCell.of(f.at()).key()).addDouble(f.at().lat()).addDouble(f.at().lng())
                                .addFloat((float) f.headingDegrees()).addFloat((float) f.speedKmh())
                                .addOffsetDateTime(utc(f.recordedAt())).addBoolean(state.getBoolean("available")))
                                .replaceWithVoid();
                    });
        });
    }

    /** Compatibility update. New application code must use the revision-aware overload. */
    @Override
    public Uni<Void> setAvailable(UUID tenantId, DriverId id, boolean available) {
        Objects.requireNonNull(tenantId, "tenantId");
        Objects.requireNonNull(id, "driverId");
        return PgTenantPool.run(pool, tenantId, c -> c.preparedQuery(LEGACY_SET_AVAILABLE)
                .execute(Tuple.of(tenantId, id.value(), available))).replaceWithVoid();
    }

    @Override
    public Uni<Void> setAvailable(UUID tenantId, DriverId id, boolean available, long stateVersion) {
        Objects.requireNonNull(tenantId, "tenantId");
        Objects.requireNonNull(id, "driverId");
        if (stateVersion < 0L) throw new IllegalArgumentException("stateVersion must be non-negative");
        return PgTenantPool.run(pool, tenantId, c -> c.preparedQuery(SET_AVAILABLE)
                .execute(Tuple.of(tenantId, id.value(), available, stateVersion))).replaceWithVoid();
    }

    /** Legacy deletion retained for callers not yet passing aggregate revisions. */
    @Override
    public Uni<Void> remove(UUID tenantId, DriverId id) {
        Objects.requireNonNull(tenantId, "tenantId");
        Objects.requireNonNull(id, "driverId");
        return PgTenantPool.run(pool, tenantId, c -> c.preparedQuery(LEGACY_REMOVE)
                .execute(Tuple.of(tenantId, id.value()))).replaceWithVoid();
    }

    @Override
    public Uni<Void> remove(UUID tenantId, DriverId id, long stateVersion) {
        Objects.requireNonNull(tenantId, "tenantId");
        Objects.requireNonNull(id, "driverId");
        if (stateVersion < 0L) throw new IllegalArgumentException("stateVersion must be non-negative");
        return PgTenantPool.run(pool, tenantId, c -> c.preparedQuery(REMOVE)
                .execute(Tuple.of(tenantId, id.value(), stateVersion))).replaceWithVoid();
    }

    /** Permanently deletes the live fix and revision tombstone for an authorized data-erasure request. */
    @Override
    public Uni<Void> purge(UUID tenantId, DriverId id) {
        Objects.requireNonNull(tenantId, "tenantId");
        Objects.requireNonNull(id, "driverId");
        return PgTenantPool.run(pool, tenantId, c -> c.preparedQuery(PURGE)
                .execute(Tuple.of(tenantId, id.value()))).replaceWithVoid();
    }

    @Override
    public Uni<Optional<Fix>> last(UUID tenantId, DriverId id) {
        Objects.requireNonNull(tenantId, "tenantId");
        Objects.requireNonNull(id, "driverId");
        return PgTenantPool.run(pool, tenantId, c -> c.preparedQuery(LAST).execute(Tuple.of(tenantId, id.value())))
                .map(rows -> rows.iterator().hasNext() ? Optional.of(toFix(rows.iterator().next())) : Optional.empty());
    }

    @Override
    public Uni<List<Nearby>> nearby(UUID tenantId, LatLng center, double radiusMeters, VehicleType vehicle, Instant freshSince, int limit) {
        Objects.requireNonNull(tenantId, "tenantId");
        Objects.requireNonNull(center, "center");
        Objects.requireNonNull(vehicle, "vehicle");
        Objects.requireNonNull(freshSince, "freshSince");
        if (!Double.isFinite(radiusMeters) || radiusMeters <= 0.0 || radiusMeters > 50_000.0) {
            throw new IllegalArgumentException("radiusMeters must be finite and in (0, 50000]");
        }
        if (limit < 1 || limit > 1000) {
            throw new IllegalArgumentException("limit must be in [1, 1000]");
        }
        final String[] cells = GeoCell.around(center, radiusMeters).stream().map(GeoCell::key).toArray(String[]::new);
        return PgTenantPool.run(pool, tenantId, c -> c.preparedQuery(NEARBY).execute(Tuple.tuple()
                        .addUUID(tenantId).addString(vehicle.name()).addArrayOfString(cells).addOffsetDateTime(utc(freshSince))))
                .map(rows -> StreamSupport.stream(rows.spliterator(), false).map(PgDriverLocationIndex::toFix)
                        .map(f -> new Nearby(f, center.distanceTo(f.at())))
                        .filter(n -> n.distanceMeters() <= radiusMeters)
                        .sorted(Comparator.comparingDouble(Nearby::distanceMeters).thenComparing(n -> n.fix().driverId().value()))
                        .limit(limit).toList());
    }

    private static Fix toFix(Row r) {
        return new Fix(DriverId.of(r.getUUID("driver_id")), VehicleType.valueOf(r.getString("vehicle")),
                new LatLng(r.getDouble("lat"), r.getDouble("lng")), r.getFloat("heading"), r.getFloat("speed_kmh"),
                r.getOffsetDateTime("recorded_at").toInstant(), r.getBoolean("available"), r.getLong("state_version"), true);
    }

    private static OffsetDateTime utc(Instant i) {
        return i.atOffset(ZoneOffset.UTC);
    }
}
