package com.logpod.processor.kubernetes;

import com.logpod.processor.ai.AiLogAnalysisService;
import com.logpod.processor.document.LogDocument;
import com.logpod.processor.dto.LogSearchRequest;
import com.logpod.processor.service.LogSearchService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.io.IOException;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;

/**
 * Kubernetes cluster REST API.
 *
 * GET /api/v1/cluster/snapshot     → full cluster state
 * GET /api/v1/cluster/pods         → list all pods
 * GET /api/v1/cluster/refresh      → force refresh
 * GET /api/v1/cluster/status       → availability check
 * POST /api/v1/cluster/ask         → AI Q&A about the cluster
 */
@Slf4j
@RestController
@RequestMapping("/api/v1/cluster")
@RequiredArgsConstructor
@CrossOrigin(origins = "*")
public class KubernetesController {

    private final KubernetesDiscoveryService discoveryService;
    private final AiLogAnalysisService aiService;
    private final LogSearchService logSearchService;

    @GetMapping("/snapshot")
    public ResponseEntity<ClusterSnapshot> getSnapshot() {
        return ResponseEntity.ok(discoveryService.getSnapshot());
    }

    @GetMapping("/pods")
    public ResponseEntity<List<ClusterSnapshot.PodInfo>> getPods() {
        return ResponseEntity.ok(discoveryService.getSnapshot().getPods());
    }

    @GetMapping("/refresh")
    public ResponseEntity<ClusterSnapshot> refresh() {
        return ResponseEntity.ok(discoveryService.refresh());
    }

    @GetMapping("/status")
    public ResponseEntity<Map<String, Object>> status() {
        ClusterSnapshot snap = discoveryService.getSnapshot();
        return ResponseEntity.ok(Map.of(
                "k8sAvailable", discoveryService.isK8sAvailable(),
                "totalPods", snap.getTotalPods(),
                "runningPods", snap.getRunningPods(),
                "failedPods", snap.getFailedPods(),
                "pendingPods", snap.getPendingPods(),
                "capturedAt", snap.getCapturedAt()
        ));
    }

    /**
     * Ask the AI a question about the cluster + its recent logs.
     * e.g. "Why is payment-service pod crashing?"
     */
    @PostMapping("/ask")
    public ResponseEntity<Map<String, String>> askAboutCluster(@RequestBody Map<String, String> body) {
        String question = body.getOrDefault("question", "");
        String service  = body.get("service");

        // Enrich question with cluster snapshot context
        ClusterSnapshot snap = discoveryService.getSnapshot();
        String enriched = buildEnrichedQuestion(question, snap, service);

        // Also fetch recent logs (last 10 min) for the service if specified
        String answer = aiService.answerQuestion(
                enriched, service, null,
                Instant.now().minus(10, ChronoUnit.MINUTES).toString(),
                Instant.now().toString()
        );
        return ResponseEntity.ok(Map.of("answer", answer));
    }

    // ─────────────────────────────────────────────────────────────────────────

    private String buildEnrichedQuestion(String question, ClusterSnapshot snap, String service) {
        StringBuilder sb = new StringBuilder();
        sb.append(question).append("\n\n");
        sb.append("## Current Cluster State\n");
        sb.append("- Total pods: ").append(snap.getTotalPods()).append("\n");
        sb.append("- Running: ").append(snap.getRunningPods()).append("\n");
        sb.append("- Failed: ").append(snap.getFailedPods()).append("\n");
        sb.append("- Pending: ").append(snap.getPendingPods()).append("\n\n");
        sb.append("### Pod List\n");
        for (ClusterSnapshot.PodInfo pod : snap.getPods()) {
            if (service == null || pod.getName().contains(service) ||
                (pod.getLabels() != null && pod.getLabels().values().stream().anyMatch(v -> v.contains(service)))) {
                sb.append("- ").append(pod.getName())
                  .append(" [").append(pod.getStatus()).append("]")
                  .append(" ns=").append(pod.getNamespace());
                for (ClusterSnapshot.ContainerInfo c : pod.getContainers()) {
                    sb.append(" container=").append(c.getName())
                      .append(" restarts=").append(c.getRestartCount());
                }
                sb.append("\n");
            }
        }
        return sb.toString();
    }
}
