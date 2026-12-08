-- =========================================================================
-- V12: Network discovery of TLS certificates (proof of concept)
--
-- An ADMIN registers "scan targets" (hosts / IPs / IPv4 CIDR ranges + ports)
-- with a default classification (environment, team, application, location
-- type). A scan connects over TLS to every host:port, reads the public
-- certificate the server presents and either registers it in the inventory
-- (AUTOMATICO mode), leaves it PENDIENTE for (bulk) approval (REVISION mode),
-- or marks it CONOCIDO when the same serial_number + issuer is already
-- registered. See com.cslm.discovery and docs/PROMPT_descubrimiento_red.md.
-- =========================================================================

CREATE TABLE scan_targets (
    id                BIGINT AUTO_INCREMENT PRIMARY KEY,
    name              VARCHAR(150) NOT NULL,
    -- One host / IP / IPv4 CIDR per line (or comma separated).
    hosts             VARCHAR(4000) NOT NULL,
    ports             VARCHAR(500) NOT NULL DEFAULT '443',
    mode              VARCHAR(20) NOT NULL DEFAULT 'REVISION', -- AUTOMATICO, REVISION
    environment_id    BIGINT,
    team_id           BIGINT,
    application_id    BIGINT,
    location_type_id  BIGINT,
    enabled           BOOLEAN NOT NULL DEFAULT TRUE,
    created_by        VARCHAR(100),
    created_at        DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at        DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    CONSTRAINT uq_scan_targets_name UNIQUE (name),
    CONSTRAINT fk_scan_targets_environment FOREIGN KEY (environment_id) REFERENCES environments(id) ON DELETE SET NULL,
    CONSTRAINT fk_scan_targets_team FOREIGN KEY (team_id) REFERENCES teams(id) ON DELETE SET NULL,
    CONSTRAINT fk_scan_targets_application FOREIGN KEY (application_id) REFERENCES applications(id) ON DELETE SET NULL,
    CONSTRAINT fk_scan_targets_location_type FOREIGN KEY (location_type_id) REFERENCES location_types(id) ON DELETE SET NULL
) ENGINE=InnoDB;

CREATE TABLE scan_runs (
    id                    BIGINT AUTO_INCREMENT PRIMARY KEY,
    scan_target_id        BIGINT NOT NULL,
    status                VARCHAR(20) NOT NULL DEFAULT 'EN_CURSO', -- EN_CURSO, COMPLETADO, FALLIDO
    triggered_by          VARCHAR(100),
    started_at            DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    finished_at           DATETIME,
    endpoints_total       INT NOT NULL DEFAULT 0,
    endpoints_scanned     INT NOT NULL DEFAULT 0,
    endpoints_tls         INT NOT NULL DEFAULT 0,
    found_registered      INT NOT NULL DEFAULT 0,
    found_pending         INT NOT NULL DEFAULT 0,
    found_known           INT NOT NULL DEFAULT 0,
    found_ignored         INT NOT NULL DEFAULT 0,
    errors_count          INT NOT NULL DEFAULT 0,
    error_summary         VARCHAR(2000),
    CONSTRAINT fk_scan_runs_target FOREIGN KEY (scan_target_id) REFERENCES scan_targets(id) ON DELETE CASCADE
) ENGINE=InnoDB;

CREATE INDEX idx_scan_runs_target_status ON scan_runs(scan_target_id, status);

CREATE TABLE discovered_certificates (
    id                  BIGINT AUTO_INCREMENT PRIMARY KEY,
    scan_target_id      BIGINT NOT NULL,
    last_run_id         BIGINT,
    fingerprint_sha256  VARCHAR(64) NOT NULL,
    common_name         VARCHAR(255),
    subject             VARCHAR(500),
    issuer              VARCHAR(500),
    serial_number       VARCHAR(255),
    subject_alt_names   VARCHAR(4000),
    not_before          DATE,
    not_after           DATE NOT NULL,
    algorithm           VARCHAR(100),
    key_size            INT,
    certificate_pem     LONGTEXT,
    status              VARCHAR(20) NOT NULL DEFAULT 'PENDIENTE', -- PENDIENTE, REGISTRADO, CONOCIDO, IGNORADO
    -- The inventory certificate this finding was registered as / matched to.
    certificate_id      BIGINT,
    decided_by          VARCHAR(100),
    decided_at          DATETIME,
    ignore_reason       VARCHAR(500),
    first_seen_at       DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    last_seen_at        DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT uq_discovered_certificates_target_fp UNIQUE (scan_target_id, fingerprint_sha256),
    CONSTRAINT fk_discovered_certificates_target FOREIGN KEY (scan_target_id) REFERENCES scan_targets(id) ON DELETE CASCADE,
    CONSTRAINT fk_discovered_certificates_run FOREIGN KEY (last_run_id) REFERENCES scan_runs(id) ON DELETE SET NULL,
    CONSTRAINT fk_discovered_certificates_certificate FOREIGN KEY (certificate_id) REFERENCES certificates(id) ON DELETE SET NULL
) ENGINE=InnoDB;

CREATE INDEX idx_discovered_certificates_status ON discovered_certificates(status);
CREATE INDEX idx_discovered_certificates_serial_issuer ON discovered_certificates(serial_number, issuer(191));

CREATE TABLE discovered_endpoints (
    id                          BIGINT AUTO_INCREMENT PRIMARY KEY,
    discovered_certificate_id   BIGINT NOT NULL,
    host                        VARCHAR(255) NOT NULL,
    port                        INT NOT NULL,
    first_seen_at               DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    last_seen_at                DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT uq_discovered_endpoints UNIQUE (discovered_certificate_id, host, port),
    CONSTRAINT fk_discovered_endpoints_certificate FOREIGN KEY (discovered_certificate_id)
        REFERENCES discovered_certificates(id) ON DELETE CASCADE
) ENGINE=InnoDB;
