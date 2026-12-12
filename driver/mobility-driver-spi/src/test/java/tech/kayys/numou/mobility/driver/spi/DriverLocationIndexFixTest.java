package tech.kayys.numou.mobility.driver.spi;

import org.junit.jupiter.api.Test;
import tech.kayys.numou.mobility.kernel.domain.DriverId;
import tech.kayys.numou.mobility.kernel.domain.VehicleType;
import tech.kayys.numou.mobility.kernel.geo.LatLng;

import java.time.Instant;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;

class DriverLocationIndexFixTest {

    @Test
    void acceptsValidTelemetryAndBoundaryHeading() {
        assertDoesNotThrow(() -> new DriverLocationIndex.Fix(DriverId.of(UUID.randomUUID()), VehicleType.BIKE,
                new LatLng(-6.2, 106.8), 359.9, 120.0, Instant.EPOCH, true));
        assertDoesNotThrow(() -> new DriverLocationIndex.Fix(DriverId.of(UUID.randomUUID()), VehicleType.BIKE,
                new LatLng(-6.2, 106.8), 0.0, 0.0, Instant.EPOCH, true));
    }

    @Test
    void acceptsVersionedTrackableAndNonTrackableFixes() {
        assertDoesNotThrow(() -> new DriverLocationIndex.Fix(DriverId.of(UUID.randomUUID()), VehicleType.BIKE,
                new LatLng(-6.2, 106.8), 90.0, 20.0, Instant.EPOCH, true, 4L, true));
        assertDoesNotThrow(() -> new DriverLocationIndex.Fix(DriverId.of(UUID.randomUUID()), VehicleType.BIKE,
                new LatLng(-6.2, 106.8), 90.0, 20.0, Instant.EPOCH, false, 5L, false));
    }

    @Test
    void rejectsInvalidStateRevisionAndAvailabilityCombination() {
        assertThrows(IllegalArgumentException.class, () -> new DriverLocationIndex.Fix(
                DriverId.of(UUID.randomUUID()), VehicleType.BIKE, new LatLng(-6.2, 106.8),
                90.0, 10.0, Instant.EPOCH, true, -1L, true));
        assertThrows(IllegalArgumentException.class, () -> new DriverLocationIndex.Fix(
                DriverId.of(UUID.randomUUID()), VehicleType.BIKE, new LatLng(-6.2, 106.8),
                90.0, 10.0, Instant.EPOCH, true, 2L, false));
    }

    @Test
    void rejectsInvalidHeading() {
        assertThrows(IllegalArgumentException.class, () -> new DriverLocationIndex.Fix(
                DriverId.of(UUID.randomUUID()), VehicleType.BIKE, new LatLng(-6.2, 106.8),
                Double.NaN, 10.0, Instant.EPOCH, true));
        assertThrows(IllegalArgumentException.class, () -> new DriverLocationIndex.Fix(
                DriverId.of(UUID.randomUUID()), VehicleType.BIKE, new LatLng(-6.2, 106.8),
                360.0, 10.0, Instant.EPOCH, true));
    }

    @Test
    void rejectsInvalidSpeed() {
        assertThrows(IllegalArgumentException.class, () -> new DriverLocationIndex.Fix(
                DriverId.of(UUID.randomUUID()), VehicleType.BIKE, new LatLng(-6.2, 106.8),
                90.0, Double.POSITIVE_INFINITY, Instant.EPOCH, true));
        assertThrows(IllegalArgumentException.class, () -> new DriverLocationIndex.Fix(
                DriverId.of(UUID.randomUUID()), VehicleType.BIKE, new LatLng(-6.2, 106.8),
                90.0, -1.0, Instant.EPOCH, true));
        assertThrows(IllegalArgumentException.class, () -> new DriverLocationIndex.Fix(
                DriverId.of(UUID.randomUUID()), VehicleType.BIKE, new LatLng(-6.2, 106.8),
                90.0, 251.0, Instant.EPOCH, true));
    }
}
