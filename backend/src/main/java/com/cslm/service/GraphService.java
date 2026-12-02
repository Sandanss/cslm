package com.cslm.service;

import com.cslm.domain.*;
import com.cslm.dto.GraphDtos.GraphEdge;
import com.cslm.dto.GraphDtos.GraphNode;
import com.cslm.dto.GraphDtos.GraphResponse;
import com.cslm.exception.ResourceNotFoundException;
import com.cslm.repository.*;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class GraphService {

    private final CertificateRepository certificateRepository;
    private final SecretRepository secretRepository;
    private final ApplicationRepository applicationRepository;
    private final ApplicationAssetRepository applicationAssetRepository;
    private final SemaphoreService semaphoreService;

    public GraphResponse certificateDependencies(Long certificateId) {
        Certificate cert = certificateRepository.findById(certificateId)
                .orElseThrow(() -> ResourceNotFoundException.of("Certificate", certificateId));
        GraphResponse base = assetDependencies(AssetCategory.CERTIFICATE, cert.getId(), "cert-" + cert.getId(), cert.getName(),
                cert.getEnvironment(), cert.getStatus(), semaphoreService.statusFor(cert.getExpirationDate()).name(),
                semaphoreService.daysRemaining(cert.getExpirationDate()), cert.getExpirationDate() == null ? null : cert.getExpirationDate().toString());

        List<GraphNode> nodes = new ArrayList<>(base.nodes());
        List<GraphEdge> edges = new ArrayList<>(base.edges());
        addCertificateChain(nodes, edges, cert);
        return new GraphResponse(dedupeNodes(nodes), edges);
    }

    // Walks the issuer chain upward (this certificate -> its CA -> its CA's CA...) and adds the
    // certificates issued directly by this one, if any, so an about-to-expire intermediate is
    // visible on the graph even when the certificate being viewed is perfectly healthy.
    private void addCertificateChain(List<GraphNode> nodes, List<GraphEdge> edges, Certificate cert) {
        String childNodeId = "cert-" + cert.getId();
        Long issuerId = cert.getIssuerCertificateId();
        Set<Long> seen = new HashSet<>();
        seen.add(cert.getId());
        while (issuerId != null && seen.add(issuerId)) {
            Certificate issuer = certificateRepository.findById(issuerId).orElse(null);
            if (issuer == null) {
                break;
            }
            String issuerNodeId = "cert-" + issuer.getId();
            nodes.add(certificateNode(issuerNodeId, issuer));
            edges.add(new GraphEdge(childNodeId + "-" + issuerNodeId, childNodeId, issuerNodeId, "issued by"));
            childNodeId = issuerNodeId;
            issuerId = issuer.getIssuerCertificateId();
        }

        String rootNodeId = "cert-" + cert.getId();
        for (Certificate issued : certificateRepository.findByIssuerCertificateId(cert.getId())) {
            String issuedNodeId = "cert-" + issued.getId();
            nodes.add(certificateNode(issuedNodeId, issued));
            edges.add(new GraphEdge(rootNodeId + "-" + issuedNodeId, rootNodeId, issuedNodeId, "issues"));
        }
    }

    private GraphNode certificateNode(String nodeId, Certificate c) {
        return new GraphNode(nodeId, c.getName(), "CERTIFICATE", Map.of(
                "status", c.getStatus() == null ? "" : c.getStatus(),
                "semaphore", semaphoreService.statusFor(c.getExpirationDate()).name(),
                "daysRemaining", semaphoreService.daysRemaining(c.getExpirationDate()),
                "expirationDate", c.getExpirationDate() == null ? "" : c.getExpirationDate().toString()
        ));
    }

    public GraphResponse secretDependencies(Long secretId) {
        Secret secret = secretRepository.findById(secretId)
                .orElseThrow(() -> ResourceNotFoundException.of("Secret", secretId));
        String semaphore = semaphoreService.statusFor(secret.getExpirationDate()).name();
        return assetDependencies(AssetCategory.SECRET, secret.getId(), "secret-" + secret.getId(), secret.getName(),
                secret.getEnvironment(), semaphore, semaphore,
                semaphoreService.daysRemaining(secret.getExpirationDate()),
                secret.getExpirationDate() == null ? null : secret.getExpirationDate().toString());
    }

    private GraphResponse assetDependencies(AssetCategory category, Long assetId, String rootNodeId, String rootLabel,
                                             Environment environment, String status, String semaphore, long daysRemaining,
                                             String expirationDate) {
        List<GraphNode> nodes = new ArrayList<>();
        List<GraphEdge> edges = new ArrayList<>();

        String assetType = category.name();
        nodes.add(new GraphNode(rootNodeId, rootLabel, assetType, Map.of(
                "status", status == null ? "" : status,
                "semaphore", semaphore,
                "daysRemaining", daysRemaining,
                "expirationDate", expirationDate == null ? "" : expirationDate
        )));

        for (ApplicationAsset link : applicationAssetRepository.findByAssetTypeAndAssetId(category, assetId)) {
            Application app = link.getApplication();
            String appNodeId = "app-" + app.getId();
            nodes.add(new GraphNode(appNodeId, app.getName(), "APPLICATION", Map.of(
                    "code", app.getCode(), "criticality", app.getCriticality()
            )));
            edges.add(new GraphEdge(rootNodeId + "-" + appNodeId, rootNodeId, appNodeId, "used by"));

            LocationType locationType = link.getLocationType();
            if (locationType != null) {
                String locNodeId = "loc-" + appNodeId + "-" + locationType.getId();
                nodes.add(new GraphNode(locNodeId, locationType.getName(), "LOCATION", Map.of("code", locationType.getCode())));
                edges.add(new GraphEdge(appNodeId + "-" + locNodeId, appNodeId, locNodeId, "located at"));
            }
        }

        String envNodeId = "env-" + environment.getId();
        nodes.add(new GraphNode(envNodeId, environment.getName(), "ENVIRONMENT", Map.of("code", environment.getCode())));
        edges.add(new GraphEdge(rootNodeId + "-" + envNodeId, rootNodeId, envNodeId, "in"));

        return new GraphResponse(dedupeNodes(nodes), edges);
    }

    public GraphResponse applicationGraph(Long applicationId) {
        Application app = applicationRepository.findById(applicationId)
                .orElseThrow(() -> ResourceNotFoundException.of("Application", applicationId));

        List<GraphNode> nodes = new ArrayList<>();
        List<GraphEdge> edges = new ArrayList<>();

        String appNodeId = "app-" + app.getId();
        nodes.add(new GraphNode(appNodeId, app.getName(), "APPLICATION", Map.of(
                "code", app.getCode(), "criticality", app.getCriticality()
        )));

        for (ApplicationAsset link : applicationAssetRepository.findByApplicationId(applicationId)) {
            if (link.getAssetType() == AssetCategory.CERTIFICATE) {
                certificateRepository.findById(link.getAssetId()).ifPresent(cert -> {
                    String envNodeId = "env-" + cert.getEnvironment().getId();
                    addEnvironmentNodeOnce(nodes, envNodeId, cert.getEnvironment());
                    addEdgeOnce(edges, appNodeId + "-" + envNodeId, appNodeId, envNodeId, "has environment");

                    String certNodeId = "cert-" + cert.getId();
                    nodes.add(new GraphNode(certNodeId, cert.getName(), "CERTIFICATE", Map.of(
                            "status", cert.getStatus(),
                            "semaphore", semaphoreService.statusFor(cert.getExpirationDate()).name(),
                            "daysRemaining", semaphoreService.daysRemaining(cert.getExpirationDate()),
                            "expirationDate", cert.getExpirationDate().toString()
                    )));
                    edges.add(new GraphEdge(envNodeId + "-" + certNodeId, envNodeId, certNodeId, "certificate"));
                    addLocationNodeOnce(nodes, edges, certNodeId, link.getLocationType());
                });
            } else {
                secretRepository.findById(link.getAssetId()).ifPresent(secret -> {
                    String envNodeId = "env-" + secret.getEnvironment().getId();
                    addEnvironmentNodeOnce(nodes, envNodeId, secret.getEnvironment());
                    addEdgeOnce(edges, appNodeId + "-" + envNodeId, appNodeId, envNodeId, "has environment");

                    String secretNodeId = "secret-" + secret.getId();
                    String semaphore = semaphoreService.statusFor(secret.getExpirationDate()).name();
                    nodes.add(new GraphNode(secretNodeId, secret.getName(), "SECRET", Map.of(
                            "status", semaphore,
                            "semaphore", semaphore,
                            "daysRemaining", semaphoreService.daysRemaining(secret.getExpirationDate()),
                            "expirationDate", secret.getExpirationDate() == null ? "" : secret.getExpirationDate().toString()
                    )));
                    edges.add(new GraphEdge(envNodeId + "-" + secretNodeId, envNodeId, secretNodeId, "secret"));
                    addLocationNodeOnce(nodes, edges, secretNodeId, link.getLocationType());
                });
            }
        }

        return new GraphResponse(dedupeNodes(nodes), edges);
    }

    private void addLocationNodeOnce(List<GraphNode> nodes, List<GraphEdge> edges, String assetNodeId, LocationType locationType) {
        if (locationType == null) {
            return;
        }
        String locNodeId = "loc-" + assetNodeId + "-" + locationType.getId();
        nodes.add(new GraphNode(locNodeId, locationType.getName(), "LOCATION", Map.of("code", locationType.getCode())));
        edges.add(new GraphEdge(assetNodeId + "-" + locNodeId, assetNodeId, locNodeId, "located at"));
    }

    private void addEnvironmentNodeOnce(List<GraphNode> nodes, String envNodeId, Environment environment) {
        if (nodes.stream().noneMatch(n -> n.id().equals(envNodeId))) {
            nodes.add(new GraphNode(envNodeId, environment.getName(), "ENVIRONMENT", Map.of("code", environment.getCode())));
        }
    }

    private void addEdgeOnce(List<GraphEdge> edges, String id, String source, String target, String label) {
        if (edges.stream().noneMatch(e -> e.id().equals(id))) {
            edges.add(new GraphEdge(id, source, target, label));
        }
    }

    private List<GraphNode> dedupeNodes(List<GraphNode> nodes) {
        return nodes.stream().filter(distinctByKey(GraphNode::id)).toList();
    }

    private static <T> java.util.function.Predicate<T> distinctByKey(java.util.function.Function<? super T, ?> keyExtractor) {
        var seen = java.util.concurrent.ConcurrentHashMap.newKeySet();
        return t -> seen.add(keyExtractor.apply(t));
    }
}
