package com.cslm.repository;

import com.cslm.domain.Certificate;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDate;
import java.util.List;

public interface CertificateRepository extends JpaRepository<Certificate, Long> {

    @Query("select c from Certificate c where " +
            "(:environmentId is null or c.environment.id = :environmentId) and " +
            "(:production is null or c.environment.production = :production) and " +
            "(:status is null or c.status = :status) and " +
            "(:typeId is null or c.certificateType.id = :typeId) and " +
            "(:applicationId is null or c.id in (select aa.assetId from ApplicationAsset aa " +
            "   where aa.assetType = com.cslm.domain.AssetCategory.CERTIFICATE and aa.application.id = :applicationId)) and " +
            "(:teamId is null or c.team.id = :teamId) and " +
            "(:search is null or lower(c.name) like lower(concat('%',:search,'%')) " +
            "   or lower(c.alias) like lower(concat('%',:search,'%')) " +
            "   or lower(c.commonName) like lower(concat('%',:search,'%')) " +
            "   or lower(c.subject) like lower(concat('%',:search,'%')) " +
            "   or lower(c.serialNumber) like lower(concat('%',:search,'%')))")
    Page<Certificate> search(@Param("environmentId") Long environmentId,
                              @Param("production") Boolean production,
                              @Param("status") String status,
                              @Param("typeId") Long typeId,
                              @Param("applicationId") Long applicationId,
                              @Param("teamId") Long teamId,
                              @Param("search") String search,
                              Pageable pageable);

    @Query("select c.id from Certificate c where c.id in (select aa.assetId from ApplicationAsset aa " +
            "where aa.assetType = com.cslm.domain.AssetCategory.CERTIFICATE and aa.application.id = :applicationId)")
    List<Long> findIdsByApplicationId(@Param("applicationId") Long applicationId);

    List<Certificate> findByExpirationDateBetween(LocalDate from, LocalDate to);

    List<Certificate> findByExpirationDateLessThan(LocalDate date);

    long countByExpirationDateBetween(LocalDate from, LocalDate to);

    long countByExpirationDateLessThan(LocalDate date);

    // Same as above but excluding REPLACED certificates - once a renewal completes, the old
    // certificate is done and should stop cluttering "needs attention" views (dashboard,
    // notifications), even if its old expiration date is still in the past/near future.
    List<Certificate> findByExpirationDateBetweenAndStatusNot(LocalDate from, LocalDate to, String status);

    long countByExpirationDateBetweenAndStatusNot(LocalDate from, LocalDate to, String status);

    long countByExpirationDateLessThanAndStatusNot(LocalDate date, String status);

    // Team-scoped counterparts of the dashboard queries above, used when an OPERATOR/VIEWER
    // is defaulted to "my team only" (see DashboardService). Spring Data resolves "TeamId"
    // as the nested path team.id.
    List<Certificate> findByTeamId(Long teamId);

    long countByTeamId(Long teamId);

    List<Certificate> findByExpirationDateBetweenAndStatusNotAndTeamId(LocalDate from, LocalDate to, String status, Long teamId);

    long countByExpirationDateBetweenAndStatusNotAndTeamId(LocalDate from, LocalDate to, String status, Long teamId);

    long countByExpirationDateLessThanAndStatusNotAndTeamId(LocalDate date, String status, Long teamId);

    // Certificates issued by this one (e.g. leaf certificates signed by an intermediate CA).
    List<Certificate> findByIssuerCertificateId(Long issuerCertificateId);

    // Two certificates are the same physical certificate when both of these match (see
    // uq_certificates_serial_issuer and CertificateService.assertNotDuplicate()). Case-insensitive
    // because `issuer` is free text someone typed/pasted - "DigiCert Global CA" and
    // "digicert global ca" are the same issuer.
    List<Certificate> findBySerialNumberIgnoreCaseAndIssuerIgnoreCase(String serialNumber, String issuer);
}
