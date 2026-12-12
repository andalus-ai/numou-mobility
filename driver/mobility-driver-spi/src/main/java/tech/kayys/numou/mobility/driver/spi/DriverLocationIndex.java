package tech.kayys.numou.mobility.driver.spi;

import io.smallrye.mutiny.Uni;
import tech.kayys.numou.mobility.kernel.domain.DriverId;
import tech.kayys.numou.mobility.kernel.domain.VehicleType;
import tech.kayys.numou.mobility.kernel.geo.LatLng;

import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * Where drivers are, right now. Deliberately not an aggregate: positions change every few seconds, are worthless
 * minutes later, and must never go through the transactional outbox. The aggregate remains the source of truth for whether
 * a driver may take a ride; the index only narrows "who is nearby" cheaply.
 *
 * <p>Implementations: in-memory (tests/dev), Postgres UNLOGGED table (default production), Redis GEO (at larger scale).
 */
public interface DriverLocationIndex {

    /**
     * A validated live GPS sample. Heading is normalized to [0, 360); speed is bounded to reject corrupt telemetry before
     * it reaches a spatial index. Timestamp ordering is enforced atomically by persistent adapters as well as by ingestion.
     */
    record Fix(DriverId driverId, VehicleType vehicle, LatLng at, double headingDegrees, double speedKmh,
               Instant recordedAt, boolean available) {
        public Fix {
            Objects.requireNonNull(driverId, "driverId");
            Objects.requireNonNull(vehicle, "vehicle");
            Objects.requireNonNull(at, "at");
            Objects.requireNonNull(recordedAt, "recordedAt");
            if (!Double.isFinite(headingDegrees) || headingDegrees < 0.0 || headingDegrees >= 360.0) {
                throw new IllegalArgumentException("headingDegrees must be finite and in [0, 360)");
            }
            if (!Double.isFinite(speedKmh) || speedKmh < 0.0 || speedKmh > 250.0) {
                throw new IllegalArgumentException("speedKmh must be finite and in [0, 250]");
            }
        }
    }

    record Nearby(Fix fix, double distanceMeters) {
        public Nearby {
            Objects.requireNonNull(fix, "fix");
            if (!Double.isFinite(distanceMeters) || distanceMeters < 0.0) {
                throw new IllegalArgumentException("distanceMeters must be finite and non-negative");
            }
        }
    }

    Uni<Void> upsert(UUID tenantId, Fix fix);

    /** Flips the availability flag without moving the driver (going offline / on trip / back online). */
    Uni<Void> setAvailable(UUID tenantId, DriverId driverId, boolean available);

    Uni<Void> remove(UUID tenantId, DriverId driverId);

    Uni<Optional<Fix>> last(UUID tenantId, DriverId driverId);

    /** Available drivers of the vehicle class within the radius whose fix is newer than {@code freshSince}, nearest first. */
    Uni<List<Nearby>> nearby(UUID tenantId, LatLng center, double radiusMeters, VehicleType vehicle, Instant freshSince, int limit);
}
