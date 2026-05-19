package com.logpod.processor.controller;

import com.logpod.processor.document.LogDocument;
import com.logpod.processor.dto.LogSearchRequest;
import com.logpod.processor.dto.LogSearchResponse;
import com.logpod.processor.dto.ServiceStats;
import com.logpod.processor.repository.LogRepository;
import com.logpod.processor.service.LogSearchService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.io.IOException;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;

/**
 * REST controller for log and metric search.
 *
 * New endpoints vs v1:
 *   GET /api/v1/logs/values?field=namespace  → unique values for any keyword field
 *   GET /api/v1/logs/volume                  → log count per minute (timeline)
 *   GET /api/v1/logs/metrics/stats           → Prometheus metric aggregations
 *   GET /api/v1/logs/namespaces/stats        → Fluent Bit namespace breakdown
 *
 * Extended filter params on GET /api/v1/logs:
 *   levels=ERROR,WARN          multi-level OR
 *   services=svc-a,svc-b       multi-service OR
 *   namespace=production        Kubernetes namespace
 *   logSource=fluent-bit        "app" | "fluent-bit" | "prometheus"
 *   metricName=container_cpu_*  exact metric name
 *   sortBy=level&sortOrder=asc
 */
@Slf4j
@RestController
@RequestMapping("/api/v1/logs")
@RequiredArgsConstructor
@CrossOrigin(origins = "*")
public class SearchController {

    private final LogSearchService searchService;
    private final LogRepository logRepository;

    // ─────────────────────────────────────────────────────────────────────────
    // Main search
    // ─────────────────────────────────────────────────────────────────────────

    @GetMapping
    public ResponseEntity<?> search(
            @RequestParam(required = false) String service,
            @RequestParam(required = false) String services,
            @RequestParam(required = false) String level,
            @RequestParam(required = false) String levels,
            @RequestParam(required = false) String containerName,
            @RequestParam(required = false) String containerId,
            @RequestParam(required = false) String namespace,
            @RequestParam(required = false) String environment,
            @RequestParam(required = false) String region,
            @RequestParam(required = false) String host,
            @RequestParam(required = false) String traceId,
            @RequestParam(required = false) String requestId,
            @RequestParam(required = false) String logSource,
            @RequestParam(required = false) String metricName,
            @RequestParam(required = false) String q,
            @RequestParam(required = false) String keyword,
            @RequestParam(required = false) String from,
            @RequestParam(required = false) String to,
            @RequestParam(defaultValue = "timestamp") String sortBy,
            @RequestParam(defaultValue = "desc")      String sortOrder,
            @RequestParam(defaultValue = "0")  int page,
            @RequestParam(defaultValue = "20") int size
    ) {
        LogSearchRequest req = new LogSearchRequest();
        req.setService(service);
        req.setLevel(level);
        req.setContainerName(containerName);
        req.setContainerId(containerId);
        req.setNamespace(namespace);
        req.setEnvironment(environment);
        req.setRegion(region);
        req.setHost(host);
        req.setTraceId(traceId);
        req.setRequestId(requestId);
        req.setLogSource(logSource);
        req.setMetricName(metricName);
        req.setQ(q);
        req.setKeyword(keyword);
        req.setFrom(from);
        req.setTo(to);
        req.setSortBy(sortBy);
        req.setSortOrder(sortOrder);
        req.setPage(page);
        req.setSize(size);

        if (services != null && !services.isBlank()) {
            req.setServices(Arrays.stream(services.split(","))
                    .map(String::trim).filter(s -> !s.isEmpty()).collect(Collectors.toList()));
        }
        if (levels != null && !levels.isBlank()) {
            req.setLevels(Arrays.stream(levels.split(","))
                    .map(String::trim).map(String::toUpperCase).filter(s -> !s.isEmpty()).collect(Collectors.toList()));
        }

        try {
            return ResponseEntity.ok(searchService.search(req));
        } catch (Exception e) {
            log.error("[Search] Failed: {}", e.getMessage(), e);
            return ResponseEntity.status(500).body(Map.of("error", e.getMessage()));
        }
    }

    // ─────────────────────────────────────────────────────────────────────────
    // Single document
    // ─────────────────────────────────────────────────────────────────────────

    @GetMapping("/{id}")
    public ResponseEntity<LogDocument> getById(@PathVariable String id) {
        Optional<LogDocument> doc = logRepository.findById(id);
        return doc.map(ResponseEntity::ok).orElse(ResponseEntity.notFound().build());
    }

    // ─────────────────────────────────────────────────────────────────────────
    // Aggregation endpoints
    // ─────────────────────────────────────────────────────────────────────────

    /** All unique service names. */
    @GetMapping("/services")
    public ResponseEntity<List<String>> listServices() throws IOException {
        return ResponseEntity.ok(searchService.listServices());
    }

    /** Per-service ERROR count. */
    @GetMapping("/stats")
    public ResponseEntity<List<ServiceStats>> stats() throws IOException {
        return ResponseEntity.ok(searchService.stats());
    }

    /**
     * Unique values for any keyword field — populates filter dropdowns.
     * Supported: level, environment, region, host, containerName,
     *            service, namespace, logSource, metricName
     */
    @GetMapping("/values")
    public ResponseEntity<?> fieldValues(@RequestParam String field) throws IOException {
        return ResponseEntity.ok(searchService.listFieldValues(field));
    }

    /**
     * Log volume per minute (timeline chart data).
     * Excludes METRIC-level docs by default.
     *
     * GET /api/v1/logs/volume?from=...&to=...&service=payment-service&level=ERROR
     */
    @GetMapping("/volume")
    public ResponseEntity<?> volume(
            @RequestParam(required = false) String from,
            @RequestParam(required = false) String to,
            @RequestParam(required = false) String service,
            @RequestParam(required = false) String level
    ) throws IOException {
        return ResponseEntity.ok(searchService.volumeOverTime(from, to, service, level));
    }

    /**
     * Prometheus metric aggregations (avg/min/max per metric name).
     *
     * GET /api/v1/logs/metrics/stats?from=...&to=...&service=payment-service
     */
    @GetMapping("/metrics/stats")
    public ResponseEntity<?> metricStats(
            @RequestParam(required = false) String from,
            @RequestParam(required = false) String to,
            @RequestParam(required = false) String service
    ) throws IOException {
        return ResponseEntity.ok(searchService.metricStats(from, to, service));
    }

    /**
     * Fluent Bit namespace breakdown (total + error count per namespace).
     *
     * GET /api/v1/logs/namespaces/stats?from=...&to=...
     */
    @GetMapping("/namespaces/stats")
    public ResponseEntity<?> namespaceStats(
            @RequestParam(required = false) String from,
            @RequestParam(required = false) String to
    ) throws IOException {
        return ResponseEntity.ok(searchService.namespaceStats(from, to));
    }
}
