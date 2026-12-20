package tech.kayys.numou.mobility.driver.adapter.memory;

import io.smallrye.mutiny.Uni;
import tech.kayys.numou.mobility.driver.spi.DriverLocationIndex;
import tech.kayys.numou.mobility.kernel.domain.DriverId;
import tech.kayys.numou.mobility.kernel.domain.VehicleType;
import tech.kayys.numou.mobility.kernel.geo.GeoCell;
import tech.kayys.numou.mobility.kernel.geo.LatLng;

import java.time.Instant;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/** Grid-indexed in-memory driver locations (tests / dev profile), including the PostgreSQL revision contract. */
public class InMemoryDriverLocationIndex implements DriverLocationIndex {

    private record Key(UUID tenant, DriverId driver) { }
    private record CellKey(UUID tenant, String cell) { }
    private record State(long version, boolean available, boolean trackable) { }

    private final Map<Key, Fix> fixes = new HashMap<>();
    private final Map<Key, State> states = new HashMap<>();
    private final Map<CellKey, Set<DriverId>> cells = new HashMap<>();

    @Override
    public synchronized Uni<Void> upsert(UUID tenantId, Fix fix) {
        return Uni.createFrom().item(() -> {
            final var key = new Key(tenantId, fix.driverId());
            State state = states.get(key);
            if (state == null) {
                state = new State(fix.stateVersion(), fix.available(), fix.trackable());
                states.put(key, state);
            } else if (fix.stateVersion() > state.version()) {
                state = new State(fix.stateVersion(), fix.available(), fix.trackable());
                states.put(key, state);
            }
            if (!state.trackable()) {
                removeFix(key);
                return null;
            }

            final Fix old = fixes.get(key);
            final boolean newerCoordinates = old == null || fix.recordedAt().isAfter(old.recordedAt());
            if (!newerCoordinates && old != null && old.available() == state.available()) return null;

            final Fix projected = newerCoordinates
                    ? new Fix(fix.driverId(), fix.vehicle(), fix.at(), fix.headingDegrees(), fix.speedKmh(),
                            fix.recordedAt(), state.available(), state.version(), true)
                    : new Fix(old.driverId(), old.vehicle(), old.at(), old.headingDegrees(), old.speedKmh(),
                            old.recordedAt(), state.available(), state.version(), true);
            if (old != null) unindex(tenantId, old);
            fixes.put(key, projected);
            cells.computeIfAbsent(new CellKey(tenantId, GeoCell.of(projected.at()).key()), ignored -> new HashSet<>())
                    .add(projected.driverId());
            return null;
        });
    }

    /** Compatibility update; revision-aware application code should use the overload below. */
    @Override
    public synchronized Uni<Void> setAvailable(UUID tenantId, DriverId driverId, boolean available) {
        return Uni.createFrom().item(() -> {
            final var key = new Key(tenantId, driverId);
            final State current = states.getOrDefault(key, new State(0L, available, true));
            final State next = new State(current.version(), available, current.trackable());
            states.put(key, next);
            updateFixAvailability(key, next);
            return null;
        });
    }

    @Override
    public synchronized Uni<Void> setAvailable(UUID tenantId, DriverId driverId, boolean available, long stateVersion) {
        if (stateVersion < 0L) throw new IllegalArgumentException("stateVersion must be non-negative");
        return Uni.createFrom().item(() -> {
            final var key = new Key(tenantId, driverId);
            final State current = states.get(key);
            if (current == null || stateVersion > current.version()) {
                final State next = new State(stateVersion, available, true);
                states.put(key, next);
                updateFixAvailability(key, next);
            }
            return null;
        });
    }

    /** Compatibility removal of only the ephemeral coordinate row. */
    @Override
    public synchronized Uni<Void> remove(UUID tenantId, DriverId driverId) {
        return Uni.createFrom().item(() -> {
            removeFix(new Key(tenantId, driverId));
            return null;
        });
    }

    @Override
    public synchronized Uni<Void> remove(UUID tenantId, DriverId driverId, long stateVersion) {
        if (stateVersion < 0L) throw new IllegalArgumentException("stateVersion must be non-negative");
        return Uni.createFrom().item(() -> {
            final var key = new Key(tenantId, driverId);
            final State current = states.get(key);
            if (current == null || stateVersion > current.version()) {
                states.put(key, new State(stateVersion, false, false));
                removeFix(key);
            }
            return null;
        });
    }

    @Override
    public synchronized Uni<Void> purge(UUID tenantId, DriverId driverId) {
        return Uni.createFrom().item(() -> {
            final var key = new Key(tenantId, driverId);
            removeFix(key);
            states.remove(key);
            return null;
        });
    }

    @Override
    public synchronized Uni<Optional<Fix>> last(UUID tenantId, DriverId driverId) {
        return Uni.createFrom().item(() -> Optional.ofNullable(fixes.get(new Key(tenantId, driverId))));
    }

    @Override
    public synchronized Uni<List<Nearby>> nearby(UUID tenantId, LatLng center, double radiusMeters,
                                                  VehicleType vehicle, Instant freshSince, int limit) {
        return Uni.createFrom().item(() -> {
            final var out = new java.util.ArrayList<Nearby>();
            for (final var cell : GeoCell.around(center, radiusMeters)) {
                for (final var id : cells.getOrDefault(new CellKey(tenantId, cell.key()), Set.of())) {
                    final var f = fixes.get(new Key(tenantId, id));
                    if (f == null || !f.available() || f.vehicle() != vehicle || f.recordedAt().isBefore(freshSince)) continue;
                    final double d = center.distanceTo(f.at());
                    if (d <= radiusMeters) out.add(new Nearby(f, d));
                }
            }
            out.sort(Comparator.comparingDouble(Nearby::distanceMeters).thenComparing(n -> n.fix().driverId().value()));
            return List.copyOf(out.subList(0, Math.min(limit, out.size())));
        });
    }

    private void updateFixAvailability(Key key, State state) {
        final Fix old = fixes.get(key);
        if (old == null || !state.trackable()) return;
        fixes.put(key, new Fix(old.driverId(), old.vehicle(), old.at(), old.headingDegrees(), old.speedKmh(),
                old.recordedAt(), state.available(), state.version(), true));
    }

    private void removeFix(Key key) {
        final Fix old = fixes.remove(key);
        if (old != null) unindex(key.tenant(), old);
    }

    private void unindex(UUID tenant, Fix fix) {
        final var cellKey = new CellKey(tenant, GeoCell.of(fix.at()).key());
        final var set = cells.get(cellKey);
        if (set != null) {
            set.remove(fix.driverId());
            if (set.isEmpty()) cells.remove(cellKey);
        }
    }
}
