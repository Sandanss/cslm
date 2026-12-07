-- =========================================================================
-- V11: AUDITOR role - read-only access to everything in CSLM (including the
-- audit log and the user list, both normally ADMIN-only to read), but never
-- any create/update/delete. See the @PreAuthorize changes on
-- AuditLogController, UserController and the CSV export endpoints.
-- =========================================================================

INSERT INTO roles (name, description) VALUES
    ('AUDITOR', 'Read-only access to everything, including the audit log and the user list');
