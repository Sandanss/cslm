package com.cslm.repository;

import com.cslm.domain.LocationType;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;

public interface LocationTypeRepository extends JpaRepository<LocationType, Long> {
    Optional<LocationType> findByCodeIgnoreCase(String code);
}
