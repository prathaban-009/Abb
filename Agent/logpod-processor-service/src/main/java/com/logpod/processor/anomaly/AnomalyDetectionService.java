package com.logpod.processor.anomaly;

import com.logpod.processor.ai.AiLogAnalysisService;
import com.logpod.processor.document.LogDocument;
import com.logpod.processor.dto.LogSearchRequest;
import com.logpod.processor.service.LogSearchService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.*;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.stream.Collectors;

/**
 * Anomaly Detection Engine.
 *
 * Runs every 60 seconds and analyzes the last 5 minutes of logs to detect:
 * - Error spikes (too many errors from one service)
 * - Dependency failure correlations (Service A errors → Service B errors)
 * - Container restart storms (extracted from log messages)
 *
 * Detected anomalies are cached in memory and exposed via REST.
 * Each anomaly is enriched with an AI-generated root-cause analysis.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AnomalyDetectionService {

    private final LogSearchService logSearchService;
    private final AiLogAnalysisService aiService;

    @Value("${logpod.anomaly.error-rate-threshold:10}")
    private int errorRateThreshold;

    /** Last 100 detected anomalies (circular) */
    private final List<AnomalyEvent> recentAnomalies = new CopyOnWriteArrayList<>();

    @Scheduled(fixedDelay = 60_000)
    public void runDetection() {
        try {
            log.debug("[Anomaly] Running detection cycle...");
            List<LogDocument> recentLogs = fetchLast5MinutesLogs();
            if (recentLogs.isEmpty()) return;

            List<AnomalyEvent> detected = new ArrayList<>();
            detected.addAll(detectErrorSpikes(recentLogs));
            detected.addAll(detectDependencyCorrelations(recentLogs));

            for (AnomalyEvent anomaly : detected) {
                // Enrich with AI RCA
                try {
                    String rca = aiService.analyzeAnomaly(
                            anomaly.getService(),
                            anomaly.getDescription(),
                            recentLogs.stream()
                                    .filter(l -> anomaly.getService().equals(l.getService()))
                                    .limit(20)
                                    .collect(Collectors.toList())
                    );
                    anomaly.setAiRootCause(rca);
                } catch (Exception e) {
                    log.warn("[Anomaly] AI enrichment failed: {}", e.getMessage());
                    anomaly.setAiRootCause("AI analysis unavailable: " + e.getMessage());
                }
                log.warn("[Anomaly] DETECTED: type={} service={}", anomaly.getType(), anomaly.getService());
            }

            if (!detected.isEmpty()) {
                recentAnomalies.addAll(0, detected);
                // Keep only last 100
                if (recentAnomalies.size() > 100) {
                    recentAnomalies.subList(100, recentAnomalies.size()).clear();
                }
            }
        } catch (Exception e) {
            log.error("[Anomaly] Detection cycle failed: {}", e.getMessage());
        }
    }

    public List<AnomalyEvent> getRecentAnomalies() {
        return Collections.unmodifiableList(recentAnomalies);
    }

    public List<AnomalyEvent> getAnomaliesForService(String service) {
        return recentAnomalies.stream()
                .filter(a -> service.equals(a.getService()))
                .collect(Collectors.toList());
    }

    // ─────────────────────────────────────────────────────────────────────────
    // Detection algorithms
    // ─────────────────────────────────────────────────────────────────────────

    private List<AnomalyEvent> detectErrorSpikes(List<LogDocument> logs) {
        Map<String, Long> errorsByService = logs.stream()
                .filter(l -> "ERROR".equals(l.getLevel()))
                .collect(Collectors.groupingBy(LogDocument::getService, Collectors.counting()));

        List<AnomalyEvent> anomalies = new ArrayList<>();
        errorsByService.forEach((service, count) -> {
            double ratePerMin = count / 5.0; // over 5 minutes
            if (ratePerMin >= errorRateThreshold) {
                anomalies.add(AnomalyEvent.builder()
                        .type(AnomalyEvent.AnomalyType.ERROR_SPIKE)
                        .service(service)
                        .description(String.format(
                                "%s is generating %.1f errors/min (threshold: %d/min). " +
                                "Total errors in last 5 min: %d",
                                service, ratePerMin, errorRateThreshold, count))
                        .affectedServices(List.of(service))
                        .detectedAt(Instant.now())
                        .errorCount(count)
                        .errorRate(ratePerMin)
                        .build());
            }
        });
        return anomalies;
    }

    /**
     * Simple dependency correlation:
     * If Service A has errors AND Service B (which calls A) also has errors
     * in the same 5-minute window, flag it as a dependency failure.
     */
    private List<AnomalyEvent> detectDependencyCorrelations(List<LogDocument> logs) {
        List<AnomalyEvent> anomalies = new ArrayList<>();

        // Group errors by service
        Map<String, List<LogDocument>> errorsByService = logs.stream()
                .filter(l -> "ERROR".equals(l.getLevel()))
                .collect(Collectors.groupingBy(LogDocument::getService));

        if (errorsByService.size() < 2) return anomalies;

        // Look for messages that mention another service name
        Set<String> errorServices = errorsByService.keySet();
        for (String serviceA : errorServices) {
            List<LogDocument> logsA = errorsByService.get(serviceA);
            for (String serviceB : errorServices) {
                if (serviceA.equals(serviceB)) continue;
                // Check if Service B's error messages mention Service A
                boolean bMentionsA = errorsByService.get(serviceB).stream()
                        .anyMatch(l -> l.getMessage() != null &&
                                l.getMessage().toLowerCase().contains(
                                        serviceA.replace("-service", "").replace("-", "")));
                if (bMentionsA) {
                    anomalies.add(AnomalyEvent.builder()
                            .type(AnomalyEvent.AnomalyType.DEPENDENCY_FAILURE)
                            .service(serviceB)
                            .description(String.format(
                                    "%s errors appear to be caused by failures in %s. " +
                                    "%s has %d errors that reference %s.",
                                    serviceB, serviceA, serviceB,
                                    errorsByService.get(serviceB).size(), serviceA))
                            .affectedServices(List.of(serviceA, serviceB))
                            .detectedAt(Instant.now())
                            .errorCount(errorsByService.get(serviceB).size())
                            .errorRate(errorsByService.get(serviceB).size() / 5.0)
                            .build());
                }
            }
        }
        return anomalies;
    }

    private List<LogDocument> fetchLast5MinutesLogs() throws IOException {
        LogSearchRequest req = new LogSearchRequest();
        req.setFrom(Instant.now().minus(5, ChronoUnit.MINUTES).toString());
        req.setTo(Instant.now().toString());
        req.setPage(0);
        req.setSize(500);
        return logSearchService.search(req).getLogs();
    }
}
