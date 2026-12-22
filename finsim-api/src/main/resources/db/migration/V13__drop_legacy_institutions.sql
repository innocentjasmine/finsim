-- Drop unused legacy institutions table created in V1__baseline.sql.
-- Registry data lives exclusively in registry_institutions (V2__registry.sql).
DROP TABLE IF EXISTS institutions;
