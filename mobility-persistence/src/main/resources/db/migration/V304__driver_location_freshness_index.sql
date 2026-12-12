-- M2: make live driver-location dispatch lookups freshness-aware and reduce index write amplification.
-- The existing three-column index is a strict prefix of the new index and is therefore redundant.
DROP INDEX IF EXISTS driver_location_search_idx;
CREATE INDEX IF NOT EXISTS driver_location_search_fresh_idx
    ON driver_location (tenant_id, vehicle, cell, recorded_at DESC)
    WHERE available;
