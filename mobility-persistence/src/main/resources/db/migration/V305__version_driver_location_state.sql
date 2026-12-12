-- M2 follow-up: serialize location ingestion with driver lifecycle revisions.
-- Coordinates stay in the UNLOGGED hot-path table; this small state projection is durable so a restart
-- cannot erase the latest online/offline revision and allow an old GPS request to resurrect availability.
CREATE TABLE IF NOT EXISTS driver_location_state (
    tenant_id UUID NOT NULL,
    driver_id UUID NOT NULL,
    state_version BIGINT NOT NULL DEFAULT 0 CHECK (state_version >= 0),
    available BOOLEAN NOT NULL DEFAULT FALSE,
    trackable BOOLEAN NOT NULL DEFAULT TRUE,
    PRIMARY KEY (tenant_id, driver_id)
);

-- Preserve the current dispatch projection for locations that already exist when this migration is applied.
INSERT INTO driver_location_state (tenant_id, driver_id, state_version, available, trackable)
SELECT tenant_id, driver_id, 0, available, TRUE
FROM driver_location
ON CONFLICT (tenant_id, driver_id) DO NOTHING;

ALTER TABLE driver_location_state ENABLE ROW LEVEL SECURITY;
ALTER TABLE driver_location_state FORCE ROW LEVEL SECURITY;
DROP POLICY IF EXISTS driver_location_state_tenant_isolation ON driver_location_state;
CREATE POLICY driver_location_state_tenant_isolation ON driver_location_state
    USING (tenant_id = NULLIF(current_setting('app.tenant_id', TRUE), '')::UUID)
    WITH CHECK (tenant_id = NULLIF(current_setting('app.tenant_id', TRUE), '')::UUID);
