-- =========================================================================
-- CSLM - Certificate & Secret Lifecycle Manager
-- V7: audit_log immutability
--
-- audit_log is a compliance record: once a row is written it must never be
-- changed or removed, regardless of which DB user issues the statement
-- (the application's own credentials, a DBA with an ad-hoc client, a bug in
-- future code, etc). The application itself only ever INSERTs into this
-- table (see AuditService.save / AuditLogRepository) and never UPDATEs or
-- DELETEs it, so blocking both at the database level changes no behavior.
--
-- These triggers fire unconditionally for ANY connection, including one with
-- full/root privileges, since MySQL grants are additive and cannot "deny"
-- a privilege back out of a broader schema-level grant (see the companion
-- db/admin/restrict_audit_log_privileges.sql for the complementary,
-- DBA-run privilege lockdown and why it has to live outside Flyway).
-- =========================================================================

CREATE TRIGGER trg_audit_log_no_update
BEFORE UPDATE ON audit_log
FOR EACH ROW
BEGIN
    SIGNAL SQLSTATE '45000'
        SET MESSAGE_TEXT = 'audit_log is immutable: UPDATE is not allowed';
END;

CREATE TRIGGER trg_audit_log_no_delete
BEFORE DELETE ON audit_log
FOR EACH ROW
BEGIN
    SIGNAL SQLSTATE '45000'
        SET MESSAGE_TEXT = 'audit_log is immutable: DELETE is not allowed';
END;
