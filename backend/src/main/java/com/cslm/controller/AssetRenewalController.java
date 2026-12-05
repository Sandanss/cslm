package com.cslm.controller;

import com.cslm.dto.AssetRenewalDtos.AssetRenewalResponse;
import com.cslm.dto.AssetRenewalDtos.AttachCsrRequest;
import com.cslm.dto.AssetRenewalDtos.RenewalCompleteRequest;
import com.cslm.dto.AssetRenewalDtos.RenewalStatusUpdateRequest;
import com.cslm.service.AssetRenewalService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.MediaType;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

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

    @PutMapping("/{id}/csr")
    @PreAuthorize("hasAnyRole('ADMIN','OPERATOR')")
    public AssetRenewalResponse attachCsr(@PathVariable Long id, @Valid @RequestBody AttachCsrRequest request) {
        return assetRenewalService.attachCsr(id, request.csrPem());
    }

    @PostMapping(value = "/{id}/complete-with-certificate", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @PreAuthorize("hasAnyRole('ADMIN','OPERATOR')")
    public AssetRenewalResponse completeWithCertificate(@PathVariable Long id, @RequestParam("file") MultipartFile file) {
        return assetRenewalService.completeWithSignedCertificate(id, file);
    }
}
