package com.cslm.domain;

import jakarta.persistence.*;
import lombok.*;
import org.hibernate.annotations.SQLDelete;
import org.hibernate.annotations.SQLRestriction;

import java.time.LocalDate;
import java.time.LocalDateTime;

@Entity
// Mirrors V10__prevent_duplicate_certificates.sql so H2 (tests, ddl-auto=create-drop) enforces
// the same rule as MySQL (Flyway): two certificates can't share both serial_number and issuer.
// `deleted` is part of the key so a soft-deleted certificate never blocks re-registering the
// same one; either serial_number or issuer being NULL never counts as a duplicate (standard
// SQL UNIQUE semantics - NULL is never equal to NULL).
@Table(name = "certificates", uniqueConstraints = @UniqueConstraint(
        name = "uq_certificates_serial_issuer", columnNames = {"serial_number", "issuer", "deleted"}))
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
// Logical delete: repository.delete(...) turns into this UPDATE instead of a real DELETE,
// and every query against this entity (finders, @Query, counts) transparently excludes
// deleted rows via the restriction below.
@SQLDelete(sql = "UPDATE certificates SET deleted = true, deleted_at = NOW() WHERE id = ?")
@SQLRestriction("deleted = false")
public class Certificate {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, length = 200)
    private String name;

    @Column(length = 200)
    private String alias;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "certificate_type_id")
    private AssetType certificateType;

    @Column(name = "common_name")
    private String commonName;

    @Column(length = 500)
    private String subject;

    @Column(length = 500)
    private String issuer;

    // Points to another Certificate in CSLM (typically its intermediate/root CA) so that an
    // expiring intermediate can be tracked and flagged, instead of only living as free text in
    // `issuer`. Plain id (not a @ManyToOne) so a soft-deleted issuer never breaks a lazy-proxy
    // lookup; resolved manually where needed.
    @Column(name = "issuer_certificate_id")
    private Long issuerCertificateId;

    @Column(name = "serial_number")
    private String serialNumber;

    @Column(length = 100)
    private String algorithm;

    @Column(name = "key_size")
    private Integer keySize;

    @Column(name = "issue_date")
    private LocalDate issueDate;

    @Column(name = "expiration_date", nullable = false)
    private LocalDate expirationDate;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "environment_id", nullable = false)
    private Environment environment;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "team_id")
    private Team team;

    @Column(length = 2000)
    private String notes;

    @Column(nullable = false, length = 20)
    @Builder.Default
    private String status = "ACTIVE";

    // Última referencia de cambio (CHG) o requerimiento (RITM) con la que se actualizó el certificado
    @Column(name = "last_change_reference", length = 50)
    private String lastChangeReference;

    // Public certificate content (PEM, X.509) uploaded by the user, kept so it can be
    // downloaded later as a .crt file. Never holds private key material.
    @Lob
    @Column(name = "certificate_pem", columnDefinition = "LONGTEXT")
    private String certificatePem;

    @Column(name = "created_at", updatable = false)
    private LocalDateTime createdAt;

    @Column(name = "updated_at")
    private LocalDateTime updatedAt;

    @Column(nullable = false)
    @Builder.Default
    private Boolean deleted = false;

    @Column(name = "deleted_at")
    private LocalDateTime deletedAt;

    @PrePersist
    void prePersist() {
        createdAt = LocalDateTime.now();
        updatedAt = LocalDateTime.now();
    }

    @PreUpdate
    void preUpdate() {
        updatedAt = LocalDateTime.now();
    }
}
