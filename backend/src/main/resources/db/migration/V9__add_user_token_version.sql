-- =========================================================================
-- V9: Lets the app revoke already-issued JWTs instead of trusting them until
-- they expire. Every JWT now carries the user's token_version as a claim;
-- JwtAuthFilter rejects a token whose claim no longer matches the current
-- value in this column. Bumping it (on role or password change - see
-- UserService) forces that user to log in again on their next request,
-- picking up a new token with the new roles/credentials.
-- =========================================================================

ALTER TABLE users ADD COLUMN token_version INT NOT NULL DEFAULT 0;
