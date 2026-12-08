package com.cslm.repository;

import com.cslm.domain.ScanRun;
import com.cslm.domain.ScanRunStatus;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;

public interface ScanRunRepository extends JpaRepository<ScanRun, Long> {
    Page<ScanRun> findByScanTargetId(Long scanTargetId, Pageable pageable);

    boolean existsByScanTargetIdAndStatus(Long scanTargetId, ScanRunStatus status);

    List<ScanRun> findByStatus(ScanRunStatus status);

    @Modifying
    @Query("delete from ScanRun r where r.scanTarget.id = :targetId")
    void deleteByScanTargetId(@Param("targetId") Long targetId);
}
