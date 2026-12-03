package com.cslm.repository;

import com.cslm.domain.AssetCategory;
import com.cslm.domain.AssetRenewal;
import com.cslm.domain.RenewalStatus;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Collection;
import java.util.List;

public interface AssetRenewalRepository extends JpaRepository<AssetRenewal, Long> {

    List<AssetRenewal> findByAssetTypeAndAssetIdOrderByRequestedAtDesc(AssetCategory assetType, Long assetId);

    boolean existsByAssetTypeAndAssetIdAndStatusIn(AssetCategory assetType, Long assetId, Collection<RenewalStatus> statuses);
}
