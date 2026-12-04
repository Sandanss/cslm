-- =========================================================================
-- V6: Track how each user authenticates, for the optional Google SSO
-- (cslm.sso.google.enabled). LOCAL = username/password (everyone today);
-- GOOGLE = provisioned automatically on first Google sign-in, with no
-- roles until an admin assigns one from Administracion > Usuarios.
-- =========================================================================

ALTER TABLE users ADD COLUMN auth_provider VARCHAR(20) NOT NULL DEFAULT 'LOCAL';
