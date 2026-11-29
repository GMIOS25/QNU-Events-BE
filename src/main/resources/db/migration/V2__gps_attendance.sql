-- QE-55: GPS attendance columns aligned with docs/Design/v2-schema-blueprint.md
-- (Temporary V2 migration on feature/QE-55-gps-attendance; to be replaced once A0 merges V2__sprint2_core_extensions.sql)

ALTER TABLE events
  ADD COLUMN gps_lat double precision,
  ADD COLUMN gps_lng double precision,
  ADD COLUMN allowed_radius_meters int DEFAULT 50,
  ADD CONSTRAINT ck_events_gps_lat CHECK (gps_lat IS NULL OR (gps_lat BETWEEN -90.0 AND 90.0)),
  ADD CONSTRAINT ck_events_gps_lng CHECK (gps_lng IS NULL OR (gps_lng BETWEEN -180.0 AND 180.0)),
  ADD CONSTRAINT ck_events_allowed_radius CHECK (allowed_radius_meters IS NULL OR (allowed_radius_meters BETWEEN 10 AND 500));

ALTER TABLE attendances
  ADD COLUMN gps_lat double precision,
  ADD COLUMN gps_lng double precision,
  ADD COLUMN gps_accuracy double precision,
  ADD COLUMN suspicious_flag boolean NOT NULL DEFAULT false,
  ADD COLUMN suspicious_reason varchar(200);
