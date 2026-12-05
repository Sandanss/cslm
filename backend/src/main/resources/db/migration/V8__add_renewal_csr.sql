-- =========================================================================
-- V8: Lets a renewal carry its own CSR (PKCS#10 certificate request).
-- =========================================================================
-- A CSR only contains a public key plus a signature proving possession of the matching
-- private key - never the private key itself - so storing it here (unlike the private key,
-- which is generated and downloaded once in the browser and never sent to the backend) is
-- safe and lets the CSR be re-downloaded as many times as needed, and lets the signed
-- certificate uploaded later be validated against it.

ALTER TABLE asset_renewals
    ADD COLUMN csr_pem LONGTEXT,
    ADD COLUMN csr_generated_at DATETIME;
