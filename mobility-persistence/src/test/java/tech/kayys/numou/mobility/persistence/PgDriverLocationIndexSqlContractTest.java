package tech.kayys.numou.mobility.persistence;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertTrue;

class PgDriverLocationIndexSqlContractTest {

    @Test
    void locationUpsertReconcilesAggregateRevisionBeforeWritingCoordinates() {
        assertTrue(PgDriverLocationIndex.UPSERT.contains("WITH state AS"));
        assertTrue(PgDriverLocationIndex.UPSERT.contains("EXCLUDED.state_version > driver_location_state.state_version"));
        assertTrue(PgDriverLocationIndex.UPSERT.contains("FOR UPDATE"));
        assertTrue(PgDriverLocationIndex.UPSERT.contains("WHERE state.trackable"));
        assertTrue(PgDriverLocationIndex.UPSERT.contains("recorded_at = GREATEST(EXCLUDED.recorded_at, driver_location.recorded_at)"));
        assertTrue(PgDriverLocationIndex.UPSERT.contains("OR EXCLUDED.available IS DISTINCT FROM driver_location.available"));
    }

    @Test
    void offlineRemovalCannotDeleteANewerTrackableProjection() {
        assertTrue(PgDriverLocationIndex.REMOVE.contains("EXCLUDED.state_version >= driver_location_state.state_version"));
        assertTrue(PgDriverLocationIndex.REMOVE.contains("AND NOT state.trackable"));
    }

    @Test
    void nearbySearchRequiresBothLocationAndDurableAvailabilityProjection() {
        assertTrue(PgDriverLocationIndex.NEARBY.contains("location.available AND state.available"));
        assertTrue(PgDriverLocationIndex.NEARBY.contains("state.trackable"));
        assertTrue(PgDriverLocationIndex.NEARBY.contains("location.tenant_id = $1"));
    }
}
