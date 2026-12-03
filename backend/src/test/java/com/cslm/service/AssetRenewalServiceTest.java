package com.cslm.service;

import com.cslm.audit.AuditService;
import com.cslm.domain.AssetCategory;
import com.cslm.domain.AssetRenewal;
import com.cslm.domain.RenewalStatus;
import com.cslm.dto.AssetRenewalDtos.AssetRenewalResponse;
import com.cslm.exception.BadRequestException;
import com.cslm.exception.ResourceNotFoundException;
import com.cslm.repository.AssetRenewalRepository;
import com.cslm.repository.CertificateRepository;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AssetRenewalServiceTest {

    private final AssetRenewalRepository assetRenewalRepository = mock(AssetRenewalRepository.class);
    private final CertificateRepository certificateRepository = mock(CertificateRepository.class);
    private final CertificateService certificateService = mock(CertificateService.class);
    private final AuditService auditService = mock(AuditService.class);

    private final AssetRenewalService service =
            new AssetRenewalService(assetRenewalRepository, certificateRepository, certificateService, auditService);

    @Test
    void requestRenewalCreatesOneInRequestedStatus() {
        when(certificateRepository.existsById(10L)).thenReturn(true);
        when(certificateRepository.findById(10L))
                .thenReturn(Optional.of(com.cslm.domain.Certificate.builder().id(10L).name("api-prod").build()));
        when(assetRenewalRepository.existsByAssetTypeAndAssetIdAndStatusIn(eq(AssetCategory.CERTIFICATE), eq(10L), any()))
                .thenReturn(false);
        when(assetRenewalRepository.save(any())).thenAnswer(inv -> {
            AssetRenewal r = inv.getArgument(0);
            r.setId(1L);
            return r;
        });

        AssetRenewalResponse response = service.requestRenewal(10L, "CHG-123");

        assertThat(response.status()).isEqualTo(RenewalStatus.REQUESTED);
        assertThat(response.assetId()).isEqualTo(10L);
        assertThat(response.assetName()).isEqualTo("api-prod");
        assertThat(response.notes()).isEqualTo("CHG-123");
        verify(auditService).logCreate("AssetRenewal", 1L);
    }

    @Test
    void requestRenewalRejectsWhenCertificateDoesNotExist() {
        when(certificateRepository.existsById(404L)).thenReturn(false);

        assertThatThrownBy(() -> service.requestRenewal(404L, null))
                .isInstanceOf(ResourceNotFoundException.class);
        verify(assetRenewalRepository, never()).save(any());
    }

    @Test
    void requestRenewalRejectsWhenAnOpenRenewalAlreadyExists() {
        when(certificateRepository.existsById(10L)).thenReturn(true);
        when(assetRenewalRepository.existsByAssetTypeAndAssetIdAndStatusIn(eq(AssetCategory.CERTIFICATE), eq(10L), any()))
                .thenReturn(true);

        assertThatThrownBy(() -> service.requestRenewal(10L, null))
                .isInstanceOf(BadRequestException.class)
                .hasMessageContaining("already has an open renewal");
        verify(assetRenewalRepository, never()).save(any());
    }

    @Test
    void changeStatusAllowsEachDocumentedTransition() {
        assertAllowedTransition(RenewalStatus.REQUESTED, RenewalStatus.IN_PROGRESS);
        assertAllowedTransition(RenewalStatus.REQUESTED, RenewalStatus.CANCELLED);
        assertAllowedTransition(RenewalStatus.IN_PROGRESS, RenewalStatus.CANCELLED);
    }

    @Test
    void changeStatusRejectsTransitionsNotInTheStateMachine() {
        assertRejectedTransition(RenewalStatus.IN_PROGRESS, RenewalStatus.REQUESTED);
        assertRejectedTransition(RenewalStatus.CANCELLED, RenewalStatus.IN_PROGRESS);
    }

    @Test
    void changeStatusNeverAcceptsCompletedDirectly() {
        AssetRenewal renewal = sampleRenewal(1L, RenewalStatus.IN_PROGRESS);
        when(assetRenewalRepository.findById(1L)).thenReturn(Optional.of(renewal));

        assertThatThrownBy(() -> service.changeStatus(1L, RenewalStatus.COMPLETED, null))
                .isInstanceOf(BadRequestException.class)
                .hasMessageContaining("/complete");
        verify(assetRenewalRepository, never()).save(any());
    }

    @Test
    void changeStatusUpdatesNotesAndAudits() {
        AssetRenewal renewal = sampleRenewal(1L, RenewalStatus.REQUESTED);
        when(assetRenewalRepository.findById(1L)).thenReturn(Optional.of(renewal));
        when(assetRenewalRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));
        when(certificateRepository.findById(10L)).thenReturn(Optional.empty());

        AssetRenewalResponse response = service.changeStatus(1L, RenewalStatus.IN_PROGRESS, "working on it");

        assertThat(response.status()).isEqualTo(RenewalStatus.IN_PROGRESS);
        assertThat(response.notes()).isEqualTo("working on it");
        verify(auditService).logFieldChange("AssetRenewal", 1L, "status", RenewalStatus.REQUESTED, RenewalStatus.IN_PROGRESS);
    }

    @Test
    void completeRejectsWhenNotInACompletableStatus() {
        AssetRenewal renewal = sampleRenewal(1L, RenewalStatus.REQUESTED);
        when(assetRenewalRepository.findById(1L)).thenReturn(Optional.of(renewal));

        assertThatThrownBy(() -> service.complete(1L, 99L))
                .isInstanceOf(BadRequestException.class)
                .hasMessageContaining("IN_PROGRESS");
        verify(certificateService, never()).markReplaced(any());
    }

    @Test
    void completeRejectsReplacingACertificateWithItself() {
        AssetRenewal renewal = sampleRenewal(1L, RenewalStatus.IN_PROGRESS);
        when(assetRenewalRepository.findById(1L)).thenReturn(Optional.of(renewal));

        assertThatThrownBy(() -> service.complete(1L, renewal.getAssetId()))
                .isInstanceOf(BadRequestException.class)
                .hasMessageContaining("must be a different certificate");
    }

    @Test
    void completeRejectsWhenTheReplacementCertificateDoesNotExist() {
        AssetRenewal renewal = sampleRenewal(1L, RenewalStatus.IN_PROGRESS);
        when(assetRenewalRepository.findById(1L)).thenReturn(Optional.of(renewal));
        when(certificateRepository.existsById(99L)).thenReturn(false);

        assertThatThrownBy(() -> service.complete(1L, 99L))
                .isInstanceOf(ResourceNotFoundException.class);
        verify(certificateService, never()).markReplaced(any());
    }

    @Test
    void completeLinksTheNewCertificateAndMarksTheOldOneReplaced() {
        AssetRenewal renewal = sampleRenewal(1L, RenewalStatus.IN_PROGRESS);
        when(assetRenewalRepository.findById(1L)).thenReturn(Optional.of(renewal));
        when(certificateRepository.existsById(99L)).thenReturn(true);
        when(assetRenewalRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));
        when(certificateRepository.findById(any())).thenReturn(Optional.empty());

        AssetRenewalResponse response = service.complete(1L, 99L);

        assertThat(response.status()).isEqualTo(RenewalStatus.COMPLETED);
        assertThat(response.newAssetId()).isEqualTo(99L);
        verify(certificateService).markReplaced(renewal.getAssetId());

        ArgumentCaptor<AssetRenewal> savedCaptor = ArgumentCaptor.forClass(AssetRenewal.class);
        verify(assetRenewalRepository).save(savedCaptor.capture());
        assertThat(savedCaptor.getValue().getNewAssetId()).isEqualTo(99L);
    }

    @Test
    void findForCertificateThrowsWhenCertificateDoesNotExist() {
        when(certificateRepository.existsById(404L)).thenReturn(false);

        assertThatThrownBy(() -> service.findForCertificate(404L)).isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    void findForCertificateReturnsMappedHistoryOrderedByRepository() {
        when(certificateRepository.existsById(10L)).thenReturn(true);
        AssetRenewal older = sampleRenewal(1L, RenewalStatus.CANCELLED);
        AssetRenewal newer = sampleRenewal(2L, RenewalStatus.REQUESTED);
        when(assetRenewalRepository.findByAssetTypeAndAssetIdOrderByRequestedAtDesc(AssetCategory.CERTIFICATE, 10L))
                .thenReturn(List.of(newer, older));
        when(certificateRepository.findById(any())).thenReturn(Optional.empty());

        List<AssetRenewalResponse> result = service.findForCertificate(10L);

        assertThat(result).extracting(AssetRenewalResponse::id).containsExactly(2L, 1L);
    }

    private void assertAllowedTransition(RenewalStatus from, RenewalStatus to) {
        AssetRenewal renewal = sampleRenewal(1L, from);
        when(assetRenewalRepository.findById(1L)).thenReturn(Optional.of(renewal));
        when(assetRenewalRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));
        when(certificateRepository.findById(any())).thenReturn(Optional.empty());

        AssetRenewalResponse response = service.changeStatus(1L, to, null);

        assertThat(response.status()).as("%s -> %s should be allowed", from, to).isEqualTo(to);
    }

    private void assertRejectedTransition(RenewalStatus from, RenewalStatus to) {
        AssetRenewal renewal = sampleRenewal(1L, from);
        when(assetRenewalRepository.findById(1L)).thenReturn(Optional.of(renewal));

        assertThatThrownBy(() -> service.changeStatus(1L, to, null))
                .as("%s -> %s should be rejected", from, to)
                .isInstanceOf(BadRequestException.class);
    }

    private AssetRenewal sampleRenewal(Long id, RenewalStatus status) {
        return AssetRenewal.builder()
                .id(id)
                .assetType(AssetCategory.CERTIFICATE)
                .assetId(10L)
                .status(status)
                .requestedBy("jsmith")
                .requestedAt(LocalDateTime.now())
                .build();
    }
}
