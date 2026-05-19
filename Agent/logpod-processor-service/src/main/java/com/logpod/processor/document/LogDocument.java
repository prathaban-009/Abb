package com.logpod.processor.document;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.springframework.data.annotation.Id;
import org.springframework.data.elasticsearch.annotations.*;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import java.util.Map;

/**
 * Elasticsearch document for every log / metric entry.
 *
 * New fields vs v1:
 *   logSource    — "app" | "fluent-bit" | "prometheus"
 *   namespace    — Kubernetes namespace (Fluent Bit / Prometheus)
 *   metricName   — Prometheus metric name  (e.g. container_cpu_usage_seconds_total)
 *   metricValue  — Prometheus sample value (numeric, stored as Double)
 *
 * level values: INFO | WARN | ERROR | DEBUG | METRIC
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@JsonIgnoreProperties(ignoreUnknown = true)
@Document(indexName = "logpod-logs")
@Setting(settingPath = "/es-settings.json")
public class LogDocument {

    @Id
    private String id;

    // ── Core ──────────────────────────────────────────────────────────────────
    @Field(type = FieldType.Keyword)
    private String service;

    /** INFO | WARN | ERROR | DEBUG | METRIC */
    @Field(type = FieldType.Keyword)
    private String level;

    @Field(type = FieldType.Text, analyzer = "standard")
    private String message;

    @Field(type = FieldType.Date, format = DateFormat.date_optional_time)
    private String timestamp;

    // ── Source classification ─────────────────────────────────────────────────
    /** "app" | "fluent-bit" | "prometheus" */
    @Field(type = FieldType.Keyword)
    private String logSource;

    // ── Tracing ───────────────────────────────────────────────────────────────
    @Field(type = FieldType.Keyword)
    private String traceId;

    @Field(type = FieldType.Keyword)
    private String spanId;

    @Field(type = FieldType.Keyword)
    private String requestId;

    // ── Container / Host ──────────────────────────────────────────────────────
    @Field(type = FieldType.Keyword)
    private String containerId;

    @Field(type = FieldType.Keyword)
    private String containerName;

    @Field(type = FieldType.Keyword)
    private String namespace;

    @Field(type = FieldType.Keyword)
    private String host;

    @Field(type = FieldType.Keyword)
    private String source;

    @Field(type = FieldType.Keyword)
    private String environment;

    @Field(type = FieldType.Keyword)
    private String region;

    // ── Prometheus metric fields ──────────────────────────────────────────────
    /** Prometheus __name__ label (e.g. container_cpu_usage_seconds_total) */
    @Field(type = FieldType.Keyword)
    private String metricName;

    /** Prometheus sample value — stored as Double for aggregation queries */
    @Field(type = FieldType.Double)
    private Double metricValue;

    // ── Catch-all ─────────────────────────────────────────────────────────────
    @Field(type = FieldType.Object, enabled = false)
    private Map<String, Object> metadata;
}
