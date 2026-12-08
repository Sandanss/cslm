package com.cslm.repository;

import com.cslm.domain.DiscoveredCertificate;
import com.cslm.domain.DiscoveryStatus;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

public interface DiscoveredCertificateRepository extends JpaRepository<DiscoveredCertificate, Long> {

    Optional<DiscoveredCertificate> findByScanTargetIdAndFingerprintSha256(Long scanTargetId, String fingerprintSha256);

    List<DiscoveredCertificate> findByScanTargetId(Long scanTargetId);

    @Query("""
            select d from DiscoveredCertificate d
            where (:status is null or d.status = :status)
              and (:targetId is null or d.scanTarget.id = :targetId)
              and (:q is null
                   or lower(d.commonName) like lower(concat('%', :q, '%'))
                   or lower(d.issuer) like lower(concat('%', :q, '%'))
                   or lower(d.subjectAltNames) like lower(concat('%', :q, '%'))
                   or exists (select e from DiscoveredEndpoint e
                              where e.discoveredCertificate = d
                                and lower(e.host) like lower(concat('%', :q, '%'))))
            """)
    Page<DiscoveredCertificate> search(@Param("status") DiscoveryStatus status,
                                       @Param("targetId") Long targetId,
                                       @Param("q") String q,
                                       Pageable pageable);
}
