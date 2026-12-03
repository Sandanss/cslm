package com.cslm.service;

import com.cslm.audit.AuditService;
import com.cslm.domain.Application;
import com.cslm.domain.ApplicationAsset;
import com.cslm.domain.AssetCategory;
import com.cslm.domain.LocationType;
import com.cslm.dto.ApplicationAssetDtos.LinkAssetRequest;
import com.cslm.exception.BadRequestException;
import com.cslm.exception.ResourceNotFoundException;
import com.cslm.repository.ApplicationAssetRepository;
import com.cslm.repository.ApplicationRepository;
import com.cslm.repository.CertificateRepository;
import com.cslm.repository.LocationTypeRepository;
import com.cslm.repository.SecretRepository;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class ApplicationAssetServiceTest {

    private final ApplicationAssetRepository applicationAssetRepository = mock(ApplicationAssetRepository.class);
    private final ApplicationRepository applicationRepository = mock(ApplicationRepository.class);
    private final CertificateRepository certificateRepository = mock(CertificateRepository.class);
    private final SecretRepository secretRepository = mock(SecretRepository.class);
    private final LocationTypeRepository locationTypeRepository = mock(LocationTypeRepository.class);
    private final AuditService auditService = mock(AuditService.class);

    private final ApplicationAssetService service = new ApplicationAssetService(
            applicationAssetRepository, applicationRepository, certificateRepository,
            secretRepository, locationTypeRepository, auditService);

    @Test
    void linkCreatesAssociationAndAudits() {
        Application app = Application.builder().id(1L).name("Corporate Banking").code("CB").build();
        when(applicationRepository.findById(1L)).thenReturn(Optional.of(app));
        when(certificateRepository.existsById(10L)).thenReturn(true);
        when(applicationAssetRepository.existsByApplicationIdAndAssetTypeAndAssetId(1L, AssetCategory.CERTIFICATE, 10L))
                .thenReturn(false);

        service.link(new LinkAssetRequest(1L, "CERTIFICATE", 10L, null, null));

        ArgumentCaptor<ApplicationAsset> captor = ArgumentCaptor.forClass(ApplicationAsset.class);
        verify(applicationAssetRepository).save(captor.capture());
        ApplicationAsset saved = captor.getValue();
        assertThat(saved.getApplication()).isEqualTo(app);
        assertThat(saved.getAssetType()).isEqualTo(AssetCategory.CERTIFICATE);
        assertThat(saved.getAssetId()).isEqualTo(10L);
        assertThat(saved.getIsPrimary()).isTrue(); // null isPrimary in the request defaults to true
        verify(auditService).logCreate("ApplicationAsset", "1:CERTIFICATE:10");
    }

    @Test
    void linkResolvesOptionalLocationTypeAndRespectsExplicitIsPrimary() {
        Application app = Application.builder().id(1L).build();
        LocationType location = LocationType.builder().id(5L).code("OCP").name("OpenShift").build();
        when(applicationRepository.findById(1L)).thenReturn(Optional.of(app));
        when(secretRepository.existsById(20L)).thenReturn(true);
        when(locationTypeRepository.findById(5L)).thenReturn(Optional.of(location));

        // lower-case asset type must still resolve via AssetCategory.valueOf(...toUpperCase())
        service.link(new LinkAssetRequest(1L, "secret", 20L, 5L, false));

        ArgumentCaptor<ApplicationAsset> captor = ArgumentCaptor.forClass(ApplicationAsset.class);
        verify(applicationAssetRepository).save(captor.capture());
        assertThat(captor.getValue().getLocationType()).isEqualTo(location);
        assertThat(captor.getValue().getAssetType()).isEqualTo(AssetCategory.SECRET);
        assertThat(captor.getValue().getIsPrimary()).isFalse();
    }

    @Test
    void linkRejectsDuplicateAssociation() {
        Application app = Application.builder().id(1L).build();
        when(applicationRepository.findById(1L)).thenReturn(Optional.of(app));
        when(certificateRepository.existsById(10L)).thenReturn(true);
        when(applicationAssetRepository.existsByApplicationIdAndAssetTypeAndAssetId(1L, AssetCategory.CERTIFICATE, 10L))
                .thenReturn(true);

        assertThatThrownBy(() -> service.link(new LinkAssetRequest(1L, "CERTIFICATE", 10L, null, null)))
                .isInstanceOf(BadRequestException.class);

        verify(applicationAssetRepository, never()).save(any());
        verifyNoInteractions(auditService);
    }

    @Test
    void linkRejectsWhenAssetDoesNotExist() {
        Application app = Application.builder().id(1L).build();
        when(applicationRepository.findById(1L)).thenReturn(Optional.of(app));
        when(certificateRepository.existsById(999L)).thenReturn(false);

        assertThatThrownBy(() -> service.link(new LinkAssetRequest(1L, "CERTIFICATE", 999L, null, null)))
                .isInstanceOf(ResourceNotFoundException.class);

        verify(applicationAssetRepository, never()).save(any());
    }

    @Test
    void linkRejectsWhenApplicationDoesNotExist() {
        when(applicationRepository.findById(404L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.link(new LinkAssetRequest(404L, "CERTIFICATE", 10L, null, null)))
                .isInstanceOf(ResourceNotFoundException.class);

        verifyNoInteractions(certificateRepository);
        verifyNoInteractions(applicationAssetRepository);
    }

    @Test
    void unlinkRemovesAssociationAndAudits() {
        Application app = Application.builder().id(1L).build();
        ApplicationAsset link = ApplicationAsset.builder().id(99L).application(app)
                .assetType(AssetCategory.CERTIFICATE).assetId(10L).build();
        when(applicationAssetRepository.findByApplicationIdAndAssetTypeAndAssetId(1L, AssetCategory.CERTIFICATE, 10L))
                .thenReturn(Optional.of(link));

        service.unlink(1L, "CERTIFICATE", 10L);

        verify(applicationAssetRepository).delete(link);
        verify(auditService).logDelete("ApplicationAsset", "1:CERTIFICATE:10");
    }

    @Test
    void unlinkThrowsWhenLinkNotFound() {
        when(applicationAssetRepository.findByApplicationIdAndAssetTypeAndAssetId(1L, AssetCategory.CERTIFICATE, 10L))
                .thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.unlink(1L, "CERTIFICATE", 10L))
                .isInstanceOf(ResourceNotFoundException.class);

        verify(applicationAssetRepository, never()).delete(any());
        verifyNoInteractions(auditService);
    }
}
