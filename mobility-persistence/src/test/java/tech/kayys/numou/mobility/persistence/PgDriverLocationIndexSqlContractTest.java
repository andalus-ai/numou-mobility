package tech.kayys.numou.mobility.persistence;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertTrue;

class PgDriverLocationIndexSqlContractTest {

    @Test
    void locationUpsertReconcilesAggregateRevisionBeforeWritingCoordinates() {
        assertTrue(PgDriverLocationIndex.UPSERT_STATE.contains("EXCLUDED.state_version > driver_location_state.state_version"));
        assertTrue(PgDriverLocationIndex.LOCK_STATE.contains("FOR UPDATE"));
        assertTrue(PgDriverLocationIndex.UPSERT_LOCATION.contains("recorded_at = GREATEST(EXCLUDED.recorded_at, driver_location.recorded_at)"));
        assertTrue(PgDriverLocationIndex.UPSERT_LOCATION.contains("OR EXCLUDED.available IS DISTINCT FROM driver_location.available"));
        assertTrue(PgDriverLocationIndex.UPSERT_STATE.contains("EXCLUDED.state_version > driver_location_state.state_version"));
        assertTrue(PgDriverLocationIndex.LOCK_STATE.contains("FOR UPDATE"));
        assertTrue(PgDriverLocationIndex.UPSERT_LOCATION.contains("recorded_at = GREATEST(EXCLUDED.recorded_at, driver_location.recorded_at)"));
        assertTrue(PgDriverLocationIndex.UPSERT_LOCATION.contains("OR EXCLUDED.available IS DISTINCT FROM driver_location.available"));
    }

    @Test
    void offlineRemovalCannotDeleteANewerTrackableProjection() {
        assertTrue(PgDriverLocationIndex.REMOVE.contains("EXCLUDED.state_version > driver_location_state.state_version"));
        assertTrue(PgDriverLocationIndex.REMOVE.contains("AND NOT state.trackable"));
    }


    @Test
    void compatibilityAvailabilityUpdatesBothDurableAndHotProjection() {
        assertTrue(PgDriverLocationIndex.LEGACY_SET_AVAILABLE.contains("INSERT INTO driver_location_state"));
        assertTrue(PgDriverLocationIndex.LEGACY_SET_AVAILABLE.contains("UPDATE driver_location AS location"));
    }

    @Test
    void permanentPurgeDeletesBothProjectionRows() {
        assertTrue(PgDriverLocationIndex.PURGE.contains("DELETE FROM driver_location"));
        assertTrue(PgDriverLocationIndex.PURGE.contains("DELETE FROM driver_location_state"));
    }

    @Test
    void nearbySearchRequiresBothLocationAndDurableAvailabilityProjection() {
        assertTrue(PgDriverLocationIndex.NEARBY.contains("location.available AND state.available"));
        assertTrue(PgDriverLocationIndex.NEARBY.contains("state.trackable"));
        assertTrue(PgDriverLocationIndex.NEARBY.contains("location.tenant_id = $1"));
    }
}
