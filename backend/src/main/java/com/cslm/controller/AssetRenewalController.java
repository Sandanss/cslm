package com.cslm.controller;

import com.cslm.dto.AssetRenewalDtos.AssetRenewalResponse;
import com.cslm.dto.AssetRenewalDtos.RenewalCompleteRequest;
import com.cslm.dto.AssetRenewalDtos.RenewalStatusUpdateRequest;
import com.cslm.service.AssetRenewalService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Status transitions on an existing renewal, addressed by the renewal's own id rather
 * than nested under its asset - see AssetRenewalService for the state machine and
 * CertificateController for the asset-nested list/request endpoints.
 */
@RestController
@RequestMapping("/api/renewals")
@RequiredArgsConstructor
public class AssetRenewalController {

    private final AssetRenewalService assetRenewalService;

    @PutMapping("/{id}/status")
    @PreAuthorize("hasAnyRole('ADMIN','OPERATOR')")
    public AssetRenewalResponse updateStatus(@PathVariable Long id, @Valid @RequestBody RenewalStatusUpdateRequest request) {
        return assetRenewalService.changeStatus(id, request.status(), request.notes());
    }

    @PutMapping("/{id}/complete")
    @PreAuthorize("hasAnyRole('ADMIN','OPERATOR')")
    public AssetRenewalResponse complete(@PathVariable Long id, @Valid @RequestBody RenewalCompleteRequest request) {
        return assetRenewalService.complete(id, request.newCertificateId());
    }
}
