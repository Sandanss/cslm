package com.cslm.service;

import com.cslm.audit.AuditService;
import com.cslm.domain.AssetCategory;
import com.cslm.domain.AssetRenewal;
import com.cslm.domain.Certificate;
import com.cslm.domain.Environment;
import com.cslm.domain.RenewalStatus;
import com.cslm.domain.Team;
import com.cslm.domain.User;
import com.cslm.dto.AssetRenewalDtos.AssetRenewalResponse;
import com.cslm.dto.CertificateDtos.CertificateParseResponse;
import com.cslm.dto.CertificateDtos.CertificateRequest;
import com.cslm.dto.CertificateDtos.CertificateResponse;
import com.cslm.exception.BadRequestException;
import com.cslm.exception.ForbiddenException;
import com.cslm.exception.ResourceNotFoundException;
import com.cslm.repository.AssetRenewalRepository;
import com.cslm.repository.CertificateRepository;
import com.cslm.repository.UserRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.multipart.MultipartFile;

import java.security.PublicKey;
import java.security.cert.X509Certificate;
import java.time.LocalDate;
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
    private final com.cslm.repository.ApplicationAssetRepository applicationAssetRepository =
            mock(com.cslm.repository.ApplicationAssetRepository.class);
    private final UserRepository userRepository = mock(UserRepository.class);
    private final CertificateService certificateService = mock(CertificateService.class);
    private final CertificateParsingService certificateParsingService = mock(CertificateParsingService.class);
    private final CsrService csrService = mock(CsrService.class);
    private final AuditService auditService = mock(AuditService.class);

    private final AssetRenewalService service =
            new AssetRenewalService(assetRenewalRepository, certificateRepository, applicationAssetRepository,
                    userRepository, certificateService, certificateParsingService, csrService, auditService);

    @AfterEach
    void clearSecurityContext() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void requestRenewalCreatesOneInRequestedStatus() {
        when(certificateRepository.findById(10L))
                .thenReturn(Optional.of(Certificate.builder().id(10L).name("api-prod").build()));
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
        when(certificateRepository.findById(404L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.requestRenewal(404L, null))
                .isInstanceOf(ResourceNotFoundException.class);
        verify(assetRenewalRepository, never()).save(any());
    }

    @Test
    void requestRenewalRejectsWhenAnOpenRenewalAlreadyExists() {
        when(certificateRepository.findById(10L)).thenReturn(Optional.of(teamlessCert(10L)));
        when(assetRenewalRepository.existsByAssetTypeAndAssetIdAndStatusIn(eq(AssetCategory.CERTIFICATE), eq(10L), any()))
                .thenReturn(true);

        assertThatThrownBy(() -> service.requestRenewal(10L, null))
                .isInstanceOf(BadRequestException.class)
                .hasMessageContaining("already has an open renewal");
        verify(assetRenewalRepository, never()).save(any());
    }

    @Test
    void requestRenewalRejectsForANonAdminWhenTheCertificateBelongsToAnotherTeam() {
        Team otherTeam = Team.builder().id(99L).name("Other Team").build();
        when(certificateRepository.findById(10L))
                .thenReturn(Optional.of(Certificate.builder().id(10L).name("api-prod").team(otherTeam).build()));
        actAs("jdoe", "OPERATOR", null);

        assertThatThrownBy(() -> service.requestRenewal(10L, null))
                .isInstanceOf(ForbiddenException.class)
                .hasMessageContaining("otro equipo responsable");
        verify(assetRenewalRepository, never()).save(any());
    }

    @Test
    void requestRenewalAllowsANonAdminWhenTheCertificateBelongsToTheirOwnTeam() {
        Team myTeam = Team.builder().id(5L).name("My Team").build();
        when(certificateRepository.findById(10L))
                .thenReturn(Optional.of(Certificate.builder().id(10L).name("api-prod").team(myTeam).build()));
        when(assetRenewalRepository.existsByAssetTypeAndAssetIdAndStatusIn(eq(AssetCategory.CERTIFICATE), eq(10L), any()))
                .thenReturn(false);
        when(assetRenewalRepository.save(any())).thenAnswer(inv -> {
            AssetRenewal r = inv.getArgument(0);
            r.setId(1L);
            return r;
        });
        actAs("jdoe", "OPERATOR", myTeam);

        AssetRenewalResponse response = service.requestRenewal(10L, null);

        assertThat(response.status()).isEqualTo(RenewalStatus.REQUESTED);
    }

    @Test
    void requestRenewalAllowsAnAdminRegardlessOfTeam() {
        Team otherTeam = Team.builder().id(99L).name("Other Team").build();
        when(certificateRepository.findById(10L))
                .thenReturn(Optional.of(Certificate.builder().id(10L).name("api-prod").team(otherTeam).build()));
        when(assetRenewalRepository.existsByAssetTypeAndAssetIdAndStatusIn(eq(AssetCategory.CERTIFICATE), eq(10L), any()))
                .thenReturn(false);
        when(assetRenewalRepository.save(any())).thenAnswer(inv -> {
            AssetRenewal r = inv.getArgument(0);
            r.setId(1L);
            return r;
        });
        actAs("admin", "ADMIN", null);

        AssetRenewalResponse response = service.requestRenewal(10L, null);

        assertThat(response.status()).isEqualTo(RenewalStatus.REQUESTED);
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
        when(certificateRepository.findById(10L)).thenReturn(Optional.of(teamlessCert(10L)));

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
        when(certificateRepository.findById(10L)).thenReturn(Optional.of(teamlessCert(10L)));

        AssetRenewalResponse response = service.changeStatus(1L, RenewalStatus.IN_PROGRESS, "working on it");

        assertThat(response.status()).isEqualTo(RenewalStatus.IN_PROGRESS);
        assertThat(response.notes()).isEqualTo("working on it");
        verify(auditService).logFieldChange("AssetRenewal", 1L, "status", RenewalStatus.REQUESTED, RenewalStatus.IN_PROGRESS);
    }

    @Test
    void changeStatusRejectsForANonAdminWhenTheCertificateBelongsToAnotherTeam() {
        AssetRenewal renewal = sampleRenewal(1L, RenewalStatus.REQUESTED);
        when(assetRenewalRepository.findById(1L)).thenReturn(Optional.of(renewal));
        Team otherTeam = Team.builder().id(99L).name("Other Team").build();
        when(certificateRepository.findById(10L)).thenReturn(Optional.of(
                Certificate.builder().id(10L).team(otherTeam).build()));
        actAs("jdoe", "OPERATOR", null);

        assertThatThrownBy(() -> service.changeStatus(1L, RenewalStatus.IN_PROGRESS, null))
                .isInstanceOf(ForbiddenException.class);
        verify(assetRenewalRepository, never()).save(any());
    }

    @Test
    void completeRejectsWhenNotInACompletableStatus() {
        AssetRenewal renewal = sampleRenewal(1L, RenewalStatus.REQUESTED);
        when(assetRenewalRepository.findById(1L)).thenReturn(Optional.of(renewal));
        when(certificateRepository.findById(10L)).thenReturn(Optional.of(teamlessCert(10L)));

        assertThatThrownBy(() -> service.complete(1L, 99L))
                .isInstanceOf(BadRequestException.class)
                .hasMessageContaining("IN_PROGRESS");
        verify(certificateService, never()).markReplaced(any());
    }

    @Test
    void completeRejectsReplacingACertificateWithItself() {
        AssetRenewal renewal = sampleRenewal(1L, RenewalStatus.IN_PROGRESS);
        when(assetRenewalRepository.findById(1L)).thenReturn(Optional.of(renewal));
        when(certificateRepository.findById(10L)).thenReturn(Optional.of(teamlessCert(10L)));

        assertThatThrownBy(() -> service.complete(1L, renewal.getAssetId()))
                .isInstanceOf(BadRequestException.class)
                .hasMessageContaining("must be a different certificate");
    }

    @Test
    void completeRejectsWhenTheReplacementCertificateDoesNotExist() {
        AssetRenewal renewal = sampleRenewal(1L, RenewalStatus.IN_PROGRESS);
        when(assetRenewalRepository.findById(1L)).thenReturn(Optional.of(renewal));
        when(certificateRepository.findById(10L)).thenReturn(Optional.of(teamlessCert(10L)));
        when(certificateRepository.existsById(99L)).thenReturn(false);

        assertThatThrownBy(() -> service.complete(1L, 99L))
                .isInstanceOf(ResourceNotFoundException.class);
        verify(certificateService, never()).markReplaced(any());
    }

    @Test
    void completeLinksTheNewCertificateAndMarksTheOldOneReplaced() {
        AssetRenewal renewal = sampleRenewal(1L, RenewalStatus.IN_PROGRESS);
        when(assetRenewalRepository.findById(1L)).thenReturn(Optional.of(renewal));
        when(certificateRepository.findById(any())).thenReturn(Optional.of(teamlessCert(10L)));
        when(certificateRepository.existsById(99L)).thenReturn(true);
        when(assetRenewalRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));

        AssetRenewalResponse response = service.complete(1L, 99L);

        assertThat(response.status()).isEqualTo(RenewalStatus.COMPLETED);
        assertThat(response.newAssetId()).isEqualTo(99L);
        verify(certificateService).markReplaced(renewal.getAssetId());

        ArgumentCaptor<AssetRenewal> savedCaptor = ArgumentCaptor.forClass(AssetRenewal.class);
        verify(assetRenewalRepository).save(savedCaptor.capture());
        assertThat(savedCaptor.getValue().getNewAssetId()).isEqualTo(99L);
    }

    @Test
    void completeRejectsForANonAdminWhenTheCertificateBelongsToAnotherTeam() {
        AssetRenewal renewal = sampleRenewal(1L, RenewalStatus.IN_PROGRESS);
        when(assetRenewalRepository.findById(1L)).thenReturn(Optional.of(renewal));
        Team otherTeam = Team.builder().id(99L).name("Other Team").build();
        when(certificateRepository.findById(10L)).thenReturn(Optional.of(
                Certificate.builder().id(10L).team(otherTeam).build()));
        actAs("jdoe", "OPERATOR", null);

        assertThatThrownBy(() -> service.complete(1L, 50L))
                .isInstanceOf(ForbiddenException.class);
        verify(certificateService, never()).markReplaced(any());
    }

    @Test
    void attachCsrValidatesAndStoresTheCsrAndBumpsRequestedToInProgress() {
        AssetRenewal renewal = sampleRenewal(1L, RenewalStatus.REQUESTED);
        when(assetRenewalRepository.findById(1L)).thenReturn(Optional.of(renewal));
        when(assetRenewalRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));
        when(certificateRepository.findById(10L)).thenReturn(Optional.of(teamlessCert(10L)));

        AssetRenewalResponse response = service.attachCsr(1L, "-----BEGIN CERTIFICATE REQUEST-----");

        verify(csrService).extractSubjectPublicKeyInfo("-----BEGIN CERTIFICATE REQUEST-----");
        assertThat(response.status()).isEqualTo(RenewalStatus.IN_PROGRESS);
        assertThat(response.csrPem()).isEqualTo("-----BEGIN CERTIFICATE REQUEST-----");
        assertThat(response.csrGeneratedAt()).isNotNull();
    }

    @Test
    void attachCsrRejectsWhenTheRenewalIsAlreadyClosed() {
        AssetRenewal renewal = sampleRenewal(1L, RenewalStatus.COMPLETED);
        when(assetRenewalRepository.findById(1L)).thenReturn(Optional.of(renewal));
        when(certificateRepository.findById(10L)).thenReturn(Optional.of(teamlessCert(10L)));

        assertThatThrownBy(() -> service.attachCsr(1L, "csr"))
                .isInstanceOf(BadRequestException.class)
                .hasMessageContaining("abierta");
        verify(assetRenewalRepository, never()).save(any());
    }

    @Test
    void attachCsrRejectsForANonAdminWhenTheCertificateBelongsToAnotherTeam() {
        AssetRenewal renewal = sampleRenewal(1L, RenewalStatus.REQUESTED);
        when(assetRenewalRepository.findById(1L)).thenReturn(Optional.of(renewal));
        Team otherTeam = Team.builder().id(99L).name("Other Team").build();
        when(certificateRepository.findById(10L)).thenReturn(Optional.of(
                Certificate.builder().id(10L).team(otherTeam).build()));
        actAs("jdoe", "OPERATOR", null);

        assertThatThrownBy(() -> service.attachCsr(1L, "csr"))
                .isInstanceOf(ForbiddenException.class);
        verify(assetRenewalRepository, never()).save(any());
    }

    @Test
    void completeWithSignedCertificateRejectsWhenNoCsrWasGeneratedYet() {
        AssetRenewal renewal = sampleRenewal(1L, RenewalStatus.IN_PROGRESS);
        when(assetRenewalRepository.findById(1L)).thenReturn(Optional.of(renewal));
        when(certificateRepository.findById(10L)).thenReturn(Optional.of(teamlessCert(10L)));
        MultipartFile file = new MockMultipartFile("file", "cert.pem", "application/x-pem-file", new byte[0]);

        assertThatThrownBy(() -> service.completeWithSignedCertificate(1L, file))
                .isInstanceOf(BadRequestException.class)
                .hasMessageContaining("CSR");
        verify(certificateService, never()).create(any());
    }

    @Test
    void completeWithSignedCertificateRejectsWhenThePublicKeyDoesNotMatchTheCsr() {
        AssetRenewal renewal = sampleRenewal(1L, RenewalStatus.IN_PROGRESS);
        renewal.setCsrPem("-----BEGIN CERTIFICATE REQUEST-----");
        when(assetRenewalRepository.findById(1L)).thenReturn(Optional.of(renewal));
        when(certificateRepository.findById(10L)).thenReturn(Optional.of(teamlessCert(10L)));
        X509Certificate parsedCert = mock(X509Certificate.class);
        PublicKey publicKey = mock(PublicKey.class);
        when(parsedCert.getPublicKey()).thenReturn(publicKey);
        MultipartFile file = new MockMultipartFile("file", "cert.pem", "application/x-pem-file", new byte[0]);
        when(certificateParsingService.readLeafCertificate(file)).thenReturn(parsedCert);
        when(csrService.matchesPublicKey(renewal.getCsrPem(), publicKey)).thenReturn(false);

        assertThatThrownBy(() -> service.completeWithSignedCertificate(1L, file))
                .isInstanceOf(BadRequestException.class)
                .hasMessageContaining("no corresponde");
        verify(certificateService, never()).create(any());
    }

    @Test
    void completeWithSignedCertificateRejectsForANonAdminWhenTheCertificateBelongsToAnotherTeam() {
        AssetRenewal renewal = sampleRenewal(1L, RenewalStatus.IN_PROGRESS);
        renewal.setCsrPem("-----BEGIN CERTIFICATE REQUEST-----");
        when(assetRenewalRepository.findById(1L)).thenReturn(Optional.of(renewal));
        Team otherTeam = Team.builder().id(99L).name("Other Team").build();
        when(certificateRepository.findById(10L)).thenReturn(Optional.of(
                Certificate.builder().id(10L).team(otherTeam).build()));
        actAs("jdoe", "OPERATOR", null);
        MultipartFile file = new MockMultipartFile("file", "cert.pem", "application/x-pem-file", new byte[0]);

        assertThatThrownBy(() -> service.completeWithSignedCertificate(1L, file))
                .isInstanceOf(ForbiddenException.class);
        verify(certificateService, never()).create(any());
    }

    @Test
    void completeWithSignedCertificateCreatesTheReplacementAndCompletesTheRenewal() {
        AssetRenewal renewal = sampleRenewal(1L, RenewalStatus.IN_PROGRESS);
        renewal.setCsrPem("-----BEGIN CERTIFICATE REQUEST-----");
        when(assetRenewalRepository.findById(1L)).thenReturn(Optional.of(renewal));

        Environment env = Environment.builder().id(5L).build();
        Certificate oldCert = Certificate.builder()
                .id(10L).name("api-prod").environment(env).build();
        when(certificateRepository.findById(10L)).thenReturn(Optional.of(oldCert));
        when(applicationAssetRepository.findByAssetTypeAndAssetId(any(), eq(10L))).thenReturn(List.of());

        X509Certificate parsedCert = mock(X509Certificate.class);
        PublicKey publicKey = mock(PublicKey.class);
        when(parsedCert.getPublicKey()).thenReturn(publicKey);
        MultipartFile file = new MockMultipartFile("file", "cert.pem", "application/x-pem-file", new byte[0]);
        when(certificateParsingService.readLeafCertificate(file)).thenReturn(parsedCert);
        when(csrService.matchesPublicKey(renewal.getCsrPem(), publicKey)).thenReturn(true);
        CertificateParseResponse parsed = new CertificateParseResponse(
                "new.example.com", "CN=new.example.com", "CN=Test CA", "01",
                "SHA256withRSA", 2048, LocalDate.now(), LocalDate.now().plusYears(1),
                "new.example.com", "-----BEGIN CERTIFICATE-----");
        when(certificateParsingService.toParseResponse(parsedCert)).thenReturn(parsed);

        when(certificateService.create(any())).thenReturn(certificateResponseWithId(55L));
        when(certificateRepository.existsById(55L)).thenReturn(true);
        when(assetRenewalRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));

        AssetRenewalResponse response = service.completeWithSignedCertificate(1L, file);

        assertThat(response.status()).isEqualTo(RenewalStatus.COMPLETED);
        assertThat(response.newAssetId()).isEqualTo(55L);
        verify(certificateService).markReplaced(10L);

        ArgumentCaptor<CertificateRequest> requestCaptor = ArgumentCaptor.forClass(CertificateRequest.class);
        verify(certificateService).create(requestCaptor.capture());
        assertThat(requestCaptor.getValue().name()).isEqualTo("api-prod");
        assertThat(requestCaptor.getValue().environmentId()).isEqualTo(5L);
        assertThat(requestCaptor.getValue().commonName()).isEqualTo("new.example.com");
    }

    private CertificateResponse certificateResponseWithId(Long id) {
        return new CertificateResponse(
                id, "api-prod-new", null,
                null, null,
                null, null, null, null,
                null, null,
                null, null,
                null, null,
                null, null,
                null, null,
                null, "ACTIVE", null,
                false,
                List.of(),
                null,
                List.of(),
                null, null);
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
        when(certificateRepository.findById(10L)).thenReturn(Optional.of(teamlessCert(10L)));

        AssetRenewalResponse response = service.changeStatus(1L, to, null);

        assertThat(response.status()).as("%s -> %s should be allowed", from, to).isEqualTo(to);
    }

    private void assertRejectedTransition(RenewalStatus from, RenewalStatus to) {
        AssetRenewal renewal = sampleRenewal(1L, from);
        when(assetRenewalRepository.findById(1L)).thenReturn(Optional.of(renewal));
        when(certificateRepository.findById(10L)).thenReturn(Optional.of(teamlessCert(10L)));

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

    private Certificate teamlessCert(Long id) {
        return Certificate.builder().id(id).name("api-prod").build();
    }

    // Puts a non-ADMIN authentication in the SecurityContext (CurrentUser reads straight
    // from it) and stubs the user lookup assertCanManage() does to resolve their team.
    private void actAs(String username, String role, Team team) {
        List<GrantedAuthority> authorities = List.of(new SimpleGrantedAuthority("ROLE_" + role));
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(username, null, authorities));
        when(userRepository.findByUsername(username)).thenReturn(Optional.of(
                User.builder().username(username).team(team).build()));
    }
}
