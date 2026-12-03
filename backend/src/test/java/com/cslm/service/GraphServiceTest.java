package com.cslm.service;

import com.cslm.domain.Application;
import com.cslm.domain.ApplicationAsset;
import com.cslm.domain.AssetCategory;
import com.cslm.domain.Certificate;
import com.cslm.domain.Environment;
import com.cslm.domain.LocationType;
import com.cslm.domain.Secret;
import com.cslm.dto.GraphDtos.GraphNode;
import com.cslm.dto.GraphDtos.GraphResponse;
import com.cslm.exception.ResourceNotFoundException;
import com.cslm.repository.ApplicationAssetRepository;
import com.cslm.repository.ApplicationRepository;
import com.cslm.repository.CertificateRepository;
import com.cslm.repository.SecretRepository;
import com.cslm.repository.SystemSettingRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class GraphServiceTest {

    private final CertificateRepository certificateRepository = mock(CertificateRepository.class);
    private final SecretRepository secretRepository = mock(SecretRepository.class);
    private final ApplicationRepository applicationRepository = mock(ApplicationRepository.class);
    private final ApplicationAssetRepository applicationAssetRepository = mock(ApplicationAssetRepository.class);
    private final SystemSettingRepository systemSettingRepository = mock(SystemSettingRepository.class);
    private final SemaphoreService semaphoreService = new SemaphoreService(systemSettingRepository);

    private final GraphService graphService = new GraphService(
            certificateRepository, secretRepository, applicationRepository, applicationAssetRepository, semaphoreService);

    private Environment productionEnv;
    private Application corporateBanking;
    private LocationType openShift;

    @BeforeEach
    void setUp() {
        when(systemSettingRepository.findBySettingKey(anyString())).thenReturn(Optional.empty());
        productionEnv = Environment.builder().id(1L).name("Production").code("PROD").build();
        corporateBanking = Application.builder().id(10L).name("Corporate Banking").code("CB").criticality("HIGH").build();
        openShift = LocationType.builder().id(5L).code("OCP").name("OpenShift").build();
    }

    @Test
    void certificateDependenciesIncludesApplicationLocationAndEnvironment() {
        Certificate cert = Certificate.builder().id(100L).name("api-prod")
                .environment(productionEnv).status("ACTIVE")
                .expirationDate(LocalDate.now().plusDays(200)).build();
        when(certificateRepository.findById(100L)).thenReturn(Optional.of(cert));

        ApplicationAsset link = ApplicationAsset.builder()
                .application(corporateBanking).assetType(AssetCategory.CERTIFICATE).assetId(100L)
                .locationType(openShift).build();
        when(applicationAssetRepository.findByAssetTypeAndAssetId(AssetCategory.CERTIFICATE, 100L))
                .thenReturn(List.of(link));
        when(certificateRepository.findByIssuerCertificateId(100L)).thenReturn(List.of());

        GraphResponse graph = graphService.certificateDependencies(100L);

        assertThat(graph.nodes()).extracting(GraphNode::type)
                .containsExactlyInAnyOrder("CERTIFICATE", "APPLICATION", "LOCATION", "ENVIRONMENT");
        assertThat(graph.nodes()).anyMatch(n -> n.id().equals("cert-100") && n.label().equals("api-prod"));
        assertThat(graph.nodes()).anyMatch(n -> n.id().equals("app-10") && n.label().equals("Corporate Banking"));
        assertThat(graph.nodes()).anyMatch(n -> n.id().equals("env-1") && n.label().equals("Production"));
        assertThat(graph.edges()).anyMatch(e ->
                e.source().equals("cert-100") && e.target().equals("app-10") && e.label().equals("used by"));
        assertThat(graph.edges()).anyMatch(e ->
                e.source().equals("app-10") && e.target().startsWith("loc-") && e.label().equals("located at"));
        assertThat(graph.edges()).anyMatch(e ->
                e.source().equals("cert-100") && e.target().equals("env-1") && e.label().equals("in"));
    }

    @Test
    void certificateDependenciesThrowsWhenCertificateNotFound() {
        when(certificateRepository.findById(999L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> graphService.certificateDependencies(999L))
                .isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    void certificateDependenciesWalksIssuerChainUpwardAndIncludesCertificatesItIssued() {
        Certificate root = Certificate.builder().id(1L).name("root-ca")
                .environment(productionEnv).expirationDate(LocalDate.now().plusDays(1000)).build();
        Certificate intermediate = Certificate.builder().id(2L).name("intermediate-ca")
                .environment(productionEnv).issuerCertificateId(1L)
                .expirationDate(LocalDate.now().plusDays(500)).build();
        Certificate leaf = Certificate.builder().id(3L).name("api-prod")
                .environment(productionEnv).issuerCertificateId(2L)
                .expirationDate(LocalDate.now().plusDays(200)).build();

        // Viewing the intermediate certificate: it has both an issuer above it (root) and a
        // certificate it issued below it (leaf), exercising both directions in one call.
        when(certificateRepository.findById(2L)).thenReturn(Optional.of(intermediate));
        when(certificateRepository.findById(1L)).thenReturn(Optional.of(root));
        when(applicationAssetRepository.findByAssetTypeAndAssetId(AssetCategory.CERTIFICATE, 2L)).thenReturn(List.of());
        when(certificateRepository.findByIssuerCertificateId(2L)).thenReturn(List.of(leaf));

        GraphResponse graph = graphService.certificateDependencies(2L);

        assertThat(graph.nodes()).extracting(GraphNode::id).contains("cert-2", "cert-1", "cert-3");
        assertThat(graph.edges()).anyMatch(e ->
                e.source().equals("cert-2") && e.target().equals("cert-1") && e.label().equals("issued by"));
        assertThat(graph.edges()).anyMatch(e ->
                e.source().equals("cert-2") && e.target().equals("cert-3") && e.label().equals("issues"));
    }

    @Test
    void certificateDependenciesStopsWalkingOnCircularIssuerReference() {
        // issuerCertificateId pointing back at itself must not loop forever.
        Certificate selfReferencing = Certificate.builder().id(1L).name("broken-cert")
                .environment(productionEnv).issuerCertificateId(1L)
                .expirationDate(LocalDate.now().plusDays(100)).build();
        when(certificateRepository.findById(1L)).thenReturn(Optional.of(selfReferencing));
        when(applicationAssetRepository.findByAssetTypeAndAssetId(AssetCategory.CERTIFICATE, 1L)).thenReturn(List.of());
        when(certificateRepository.findByIssuerCertificateId(1L)).thenReturn(List.of());

        GraphResponse graph = graphService.certificateDependencies(1L);

        assertThat(graph.nodes()).extracting(GraphNode::id).containsOnlyOnce("cert-1");
    }

    @Test
    void secretDependenciesIncludesApplicationAndEnvironment() {
        Secret secret = Secret.builder().id(200L).name("db-password")
                .environment(productionEnv).expirationDate(LocalDate.now().plusDays(60)).build();
        when(secretRepository.findById(200L)).thenReturn(Optional.of(secret));
        when(applicationAssetRepository.findByAssetTypeAndAssetId(AssetCategory.SECRET, 200L)).thenReturn(List.of());

        GraphResponse graph = graphService.secretDependencies(200L);

        assertThat(graph.nodes()).anyMatch(n -> n.id().equals("secret-200") && n.type().equals("SECRET"));
        assertThat(graph.nodes()).anyMatch(n -> n.id().equals("env-1"));
    }

    @Test
    void secretDependenciesThrowsWhenSecretNotFound() {
        when(secretRepository.findById(404L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> graphService.secretDependencies(404L))
                .isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    void applicationGraphGroupsAssetsUnderASingleEnvironmentNode() {
        when(applicationRepository.findById(10L)).thenReturn(Optional.of(corporateBanking));

        Certificate certA = Certificate.builder().id(1L).name("cert-a").status("ACTIVE")
                .environment(productionEnv).expirationDate(LocalDate.now().plusDays(100)).build();
        Certificate certB = Certificate.builder().id(2L).name("cert-b").status("ACTIVE")
                .environment(productionEnv).expirationDate(LocalDate.now().plusDays(10)).build();
        Secret secretA = Secret.builder().id(3L).name("secret-a")
                .environment(productionEnv).expirationDate(LocalDate.now().plusDays(60)).build();

        ApplicationAsset linkA = ApplicationAsset.builder().application(corporateBanking)
                .assetType(AssetCategory.CERTIFICATE).assetId(1L).build();
        ApplicationAsset linkB = ApplicationAsset.builder().application(corporateBanking)
                .assetType(AssetCategory.CERTIFICATE).assetId(2L).locationType(openShift).build();
        ApplicationAsset linkC = ApplicationAsset.builder().application(corporateBanking)
                .assetType(AssetCategory.SECRET).assetId(3L).build();

        when(applicationAssetRepository.findByApplicationId(10L)).thenReturn(List.of(linkA, linkB, linkC));
        when(certificateRepository.findById(1L)).thenReturn(Optional.of(certA));
        when(certificateRepository.findById(2L)).thenReturn(Optional.of(certB));
        when(secretRepository.findById(3L)).thenReturn(Optional.of(secretA));

        GraphResponse graph = graphService.applicationGraph(10L);

        assertThat(graph.nodes()).filteredOn(n -> n.type().equals("ENVIRONMENT")).hasSize(1);
        assertThat(graph.nodes()).extracting(GraphNode::id)
                .contains("app-10", "env-1", "cert-1", "cert-2", "secret-3");
        assertThat(graph.edges()).filteredOn(e -> e.id().equals("app-10-env-1")).hasSize(1);
        assertThat(graph.edges()).anyMatch(e ->
                e.source().equals("cert-2") && e.target().startsWith("loc-") && e.label().equals("located at"));
    }

    @Test
    void applicationGraphThrowsWhenApplicationNotFound() {
        when(applicationRepository.findById(404L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> graphService.applicationGraph(404L))
                .isInstanceOf(ResourceNotFoundException.class);
    }
}
