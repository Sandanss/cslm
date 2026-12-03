-- =========================================================================
-- V5: Renewal workflow for certificates (and, later, secrets)
-- =========================================================================

CREATE TABLE asset_renewals (
    id            BIGINT AUTO_INCREMENT PRIMARY KEY,
    -- Polymorphic reference to the asset being renewed, same convention as
    -- application_assets/notification_history: no physical FK since asset_type
    -- decides which table asset_id/new_asset_id actually points to.
    asset_type    VARCHAR(20) NOT NULL, -- CERTIFICATE (SECRET reserved for later)
    asset_id      BIGINT NOT NULL,
    status        VARCHAR(20) NOT NULL DEFAULT 'REQUESTED',
    requested_by  VARCHAR(100) NOT NULL,
    requested_at  DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_by    VARCHAR(100),
    updated_at    DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    -- The replacement certificate, set only once the renewal reaches COMPLETED.
    new_asset_id  BIGINT,
    notes         VARCHAR(2000)
) ENGINE=InnoDB;

CREATE INDEX idx_asset_renewals_asset ON asset_renewals(asset_type, asset_id);
