package com.logpod.processor.anomaly;

import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;

/**
 * REST API for anomaly data.
 *
 * GET /api/v1/anomalies            → all recent anomalies
 * GET /api/v1/anomalies/{service}  → anomalies for a specific service
 */
@RestController
@RequestMapping("/api/v1/anomalies")
@RequiredArgsConstructor
@CrossOrigin(origins = "*")
public class AnomalyController {

    private final AnomalyDetectionService detectionService;

    @GetMapping
    public ResponseEntity<List<AnomalyEvent>> getAll() {
        return ResponseEntity.ok(detectionService.getRecentAnomalies());
    }

    @GetMapping("/{service}")
    public ResponseEntity<List<AnomalyEvent>> getByService(@PathVariable String service) {
        return ResponseEntity.ok(detectionService.getAnomaliesForService(service));
    }
}
