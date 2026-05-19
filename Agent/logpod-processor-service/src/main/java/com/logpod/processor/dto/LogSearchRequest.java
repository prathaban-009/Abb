package com.logpod.processor.dto;

import lombok.Data;

import java.util.List;

/**
 * Query parameters for log and metric search.
 * All fields are optional — use any combination.
 */
@Data
public class LogSearchRequest {
    // ── Primary filters ───────────────────────────────────────────────────────
    private String service;
    private List<String> services;      // OR filter across multiple services

    private String level;               // INFO | WARN | ERROR | DEBUG | METRIC
    private List<String> levels;        // OR filter across multiple levels

    private String containerName;
    private String containerId;
    private String namespace;           // Kubernetes namespace (Fluent Bit / Prometheus)
    private String environment;
    private String region;
    private String host;
    private String traceId;
    private String requestId;
    private String logSource;           // "app" | "fluent-bit" | "prometheus"
    private String metricName;          // Prometheus metric name filter

    // ── Full-text ─────────────────────────────────────────────────────────────
    private String q;
    private String keyword;

    // ── Time range ────────────────────────────────────────────────────────────
    private String from;                // ISO-8601
    private String to;                  // ISO-8601

    // ── Sorting ───────────────────────────────────────────────────────────────
    private String sortBy    = "timestamp";
    private String sortOrder = "desc";

    // ── Pagination ────────────────────────────────────────────────────────────
    private int page = 0;
    private int size = 20;

    public String effectiveQuery() {
        if (q != null && !q.isBlank()) return q;
        if (keyword != null && !keyword.isBlank()) return keyword;
        return null;
    }
}
