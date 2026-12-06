-- =========================================================================
-- V10: Two certificates are the same physical certificate when they share
-- BOTH serial_number and issuer (the pair a CA assigns is unique to one
-- certificate). The app isn't in production yet, so this is enforced as a
-- hard constraint rather than just flagged for review - see
-- CertificateService.assertNotDuplicate() and CertificateBulkImportService,
-- which also check this up front for a friendlier error message.
--
-- Either column being NULL means we can't tell (MySQL treats NULL as
-- distinct from any other value in a UNIQUE index, so those rows never
-- collide). `deleted` is part of the key so a soft-deleted certificate
-- never blocks re-registering the same one.
-- =========================================================================

ALTER TABLE certificates
    ADD CONSTRAINT uq_certificates_serial_issuer UNIQUE (serial_number, issuer, deleted);
