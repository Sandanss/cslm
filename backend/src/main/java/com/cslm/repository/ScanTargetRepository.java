package com.cslm.repository;

import com.cslm.domain.ScanTarget;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface ScanTargetRepository extends JpaRepository<ScanTarget, Long> {
    List<ScanTarget> findAllByOrderByNameAsc();

    List<ScanTarget> findByEnabledTrue();

    Optional<ScanTarget> findByNameIgnoreCase(String name);
}
