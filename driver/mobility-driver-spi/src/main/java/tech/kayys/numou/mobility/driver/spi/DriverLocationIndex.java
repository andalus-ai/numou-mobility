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
 * Ephemeral live driver positions. The driver aggregate remains authoritative for eligibility; this index is only a
 * dispatch lookup projection. Lifecycle writes carry the aggregate revision so delayed GPS work cannot restore old state.
 *
 * <p>Implementations: in-memory (tests/dev), PostgreSQL (default production), Redis GEO (at larger scale).
 */
public interface DriverLocationIndex {

    /** A validated live GPS sample and the driver-state revision observed when it was captured. */
    record Fix(DriverId driverId, VehicleType vehicle, LatLng at, double headingDegrees, double speedKmh,
               Instant recordedAt, boolean available, long stateVersion, boolean trackable) {
        /** Source-compatible constructor for adapters that do not yet use versioned projection state. */
        public Fix(DriverId driverId, VehicleType vehicle, LatLng at, double headingDegrees, double speedKmh,
                   Instant recordedAt, boolean available) {
            this(driverId, vehicle, at, headingDegrees, speedKmh, recordedAt, available, 0L, true);
        }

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
            if (stateVersion < 0L) {
                throw new IllegalArgumentException("stateVersion must be non-negative");
            }
            if (available && !trackable) {
                throw new IllegalArgumentException("an available driver location must be trackable");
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

    /** Compatibility-only operation without revision ordering. Prefer the revision-aware overload. */
    @Deprecated(forRemoval = false)
    Uni<Void> setAvailable(UUID tenantId, DriverId driverId, boolean available);

    /** Version-aware lifecycle projection update. */
    default Uni<Void> setAvailable(UUID tenantId, DriverId driverId, boolean available, long stateVersion) {
        return setAvailable(tenantId, driverId, available);
    }

    /** Compatibility-only coordinate removal without a durable revision tombstone. Prefer the revision-aware overload. */
    @Deprecated(forRemoval = false)
    Uni<Void> remove(UUID tenantId, DriverId driverId);

    /** Version-aware removal; a newer online transition must not be removed by a delayed offline command. */
    default Uni<Void> remove(UUID tenantId, DriverId driverId, long stateVersion) {
        return remove(tenantId, driverId);
    }

    /**
     * Permanently erases both the coordinate row and durable lifecycle tombstone.
     * Use only for an authorized driver/tenant data-erasure operation, never for ordinary offline transitions.
     */
    Uni<Void> purge(UUID tenantId, DriverId driverId);

    Uni<Optional<Fix>> last(UUID tenantId, DriverId driverId);

    /** Available drivers of the vehicle class within the radius whose fix is newer than {@code freshSince}, nearest first. */
    Uni<List<Nearby>> nearby(UUID tenantId, LatLng center, double radiusMeters, VehicleType vehicle, Instant freshSince, int limit);
}
