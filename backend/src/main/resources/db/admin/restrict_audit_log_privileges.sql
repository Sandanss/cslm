-- =========================================================================
-- CSLM - audit_log privilege lockdown (run manually by a DBA, NOT by Flyway)
--
-- Why this isn't a Flyway migration:
--   The application's DB user (DB_USERNAME) is created with
--   `GRANT ALL PRIVILEGES ON <db>.*` (schema-level). MySQL privileges are
--   additive across levels (global -> schema -> table), so a table-level
--   `REVOKE UPDATE, DELETE ON <db>.audit_log FROM <app_user>` fails with
--   "ERROR 1147: There is no such grant defined" as long as that broader
--   schema-level grant stands - there is no "deny" that carves an exception
--   out of it. Verified empirically against mysql:8.0 while designing this.
--
--   The only way to actually restrict the app user to audit_log is to stop
--   granting ALL at the schema level and instead grant every *other*
--   privilege/table explicitly. Doing that from inside a Flyway migration
--   would mean the application user revokes its own broad grant and must
--   re-grant itself access table-by-table - which requires GRANT OPTION,
--   something it should never hold. It also means every future migration
--   that adds a table needing UPDATE/DELETE from the app must be paired
--   with a change to this script - a DBA-owned step, not an app-owned one.
--   That coupling is intentional: it's the same "the app can't widen its
--   own database rights" boundary a bank would require anyway.
--
-- Run this once, as a privileged user (root or equivalent), AFTER the
-- schema is up to date (i.e. after Flyway has run V1..V7). Re-run it
-- (it's idempotent) whenever a new table is added that the app needs to
-- UPDATE or DELETE.
--
-- Usage:
--   mysql -h <host> -u root -p <db_name> < restrict_audit_log_privileges.sql
--
-- This is a defense-in-depth complement to the triggers in
-- V7__audit_log_immutability.sql, not a replacement: the triggers block
-- UPDATE/DELETE on audit_log for EVERY connection (including this app user,
-- and even a DBA's own session); this script additionally makes it
-- impossible for the app's own credentials to run UPDATE/DELETE against
-- audit_log in the first place, even if someone first dropped the triggers
-- using those same credentials.
-- =========================================================================

-- Adjust these two if your deployment overrides DB_NAME / DB_USERNAME.
SET @db_name = 'cslm';
SET @app_user = 'cslm';
SET @app_host = '%';

-- 1. Drop the broad schema-level grant.
SET @sql = CONCAT('REVOKE ALL PRIVILEGES ON `', @db_name, '`.* FROM ''', @app_user, '''@''', @app_host, '''');
PREPARE stmt FROM @sql; EXECUTE stmt; DEALLOCATE PREPARE stmt;

-- 2. Re-grant everything the app needs schema-wide EXCEPT UPDATE/DELETE
--    (those are re-granted per table below, explicitly excluding audit_log).
SET @sql = CONCAT(
    'GRANT SELECT, INSERT, CREATE, ALTER, DROP, INDEX, REFERENCES, ',
    'CREATE TEMPORARY TABLES, LOCK TABLES, EXECUTE, TRIGGER ',
    'ON `', @db_name, '`.* TO ''', @app_user, '''@''', @app_host, ''''
);
PREPARE stmt FROM @sql; EXECUTE stmt; DEALLOCATE PREPARE stmt;

-- 3. Re-grant UPDATE/DELETE per table, for every table EXCEPT audit_log.
--    Keep this list in sync with the schema (see db/migration/V1..V7).
--    (MySQL has no loop in plain SQL without a stored procedure, so this is
--    spelled out one table at a time via a throwaway helper procedure.)
DROP PROCEDURE IF EXISTS _cslm_grant_update_delete;
DELIMITER //
CREATE PROCEDURE _cslm_grant_update_delete(IN tbl_name VARCHAR(64))
BEGIN
    SET @g = CONCAT('GRANT UPDATE, DELETE ON `', @db_name, '`.`', tbl_name, '` TO ''', @app_user, '''@''', @app_host, '''');
    PREPARE stmt FROM @g; EXECUTE stmt; DEALLOCATE PREPARE stmt;
END //
DELIMITER ;

CALL _cslm_grant_update_delete('roles');
CALL _cslm_grant_update_delete('users');
CALL _cslm_grant_update_delete('user_roles');
CALL _cslm_grant_update_delete('teams');
CALL _cslm_grant_update_delete('environments');
CALL _cslm_grant_update_delete('applications');
CALL _cslm_grant_update_delete('asset_types');
CALL _cslm_grant_update_delete('location_types');
CALL _cslm_grant_update_delete('certificates');
CALL _cslm_grant_update_delete('secrets');
CALL _cslm_grant_update_delete('application_assets');
CALL _cslm_grant_update_delete('asset_renewals');
CALL _cslm_grant_update_delete('notification_rules');
CALL _cslm_grant_update_delete('notification_history');
CALL _cslm_grant_update_delete('system_settings');
-- audit_log deliberately omitted: app keeps only SELECT, INSERT on it.

DROP PROCEDURE _cslm_grant_update_delete;

FLUSH PRIVILEGES;

-- Verify with: SHOW GRANTS FOR 'cslm'@'%';
