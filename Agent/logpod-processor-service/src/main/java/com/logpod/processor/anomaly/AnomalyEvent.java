package com.logpod.processor.anomaly;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.Instant;
import java.util.List;

/**
 * Represents a detected anomaly in the log stream.
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class AnomalyEvent {

    public enum AnomalyType {
        ERROR_SPIKE,          // Sudden burst of errors
        HIGH_RESTART_COUNT,   // Container repeatedly crashing
        LATENCY_SPIKE,        // Extracted latency exceeds threshold
        DEPENDENCY_FAILURE,   // Service B fails shortly after Service A fails
        QUIET_SERVICE         // Service suddenly stopped logging (possible crash)
    }

    private AnomalyType type;
    private String service;
    private String description;
    private String aiRootCause;         // AI-generated RCA
    private String recommendation;
    private List<String> affectedServices;
    private Instant detectedAt;
    private long errorCount;
    private double errorRate;
}
