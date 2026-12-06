package com.cslm.repository;

import com.cslm.domain.Environment;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface EnvironmentRepository extends JpaRepository<Environment, Long> {
    List<Environment> findAllByOrderBySortOrderAsc();
    List<Environment> findAllByActiveTrueOrderBySortOrderAsc();
    Optional<Environment> findByCodeIgnoreCase(String code);
}
