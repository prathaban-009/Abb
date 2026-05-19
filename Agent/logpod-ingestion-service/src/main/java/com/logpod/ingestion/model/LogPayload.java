package com.logpod.ingestion.model;

import com.fasterxml.jackson.annotation.JsonAnyGetter;
import com.fasterxml.jackson.annotation.JsonAnySetter;
import com.fasterxml.jackson.annotation.JsonIgnore;
import lombok.Data;

import java.time.Instant;
import java.util.HashMap;
import java.util.Map;

/**
 * Universal log payload.
 *
 * Handles every format we receive:
 *   1. Plain structured JSON from any app / SDK
 *   2. Fluent Bit JSON output (with optional "kubernetes" metadata block)
 *   3. Prometheus remote_write converted to log-style entries (level = METRIC)
 *
 * CONTRACT for Kafka serialisation:
 *   All KNOWN fields are explicit Java properties → they are always top-level
 *   keys in the serialised JSON sent to Kafka.  Unknown / extra fields go into
 *   the "extraFields" map, serialised under the key "extraFields".
 *   The consumer always knows where to find everything.
 */
@Data
public class LogPayload {

    // ── Core ──────────────────────────────────────────────────────────────────
    private String service;
    private String level;      // INFO | WARN | ERROR | DEBUG | METRIC
    private String message;
    private String timestamp;

    // ── Source classification ─────────────────────────────────────────────────
    /** "app" | "fluent-bit" | "prometheus" — set by the ingestion endpoint */
    private String logSource;

    // ── Tracing ───────────────────────────────────────────────────────────────
    private String traceId;
    private String spanId;
    private String requestId;

    // ── Container / Host ──────────────────────────────────────────────────────
    private String containerId;
    private String containerName;
    private String namespace;       // Kubernetes namespace
    private String host;
    private String source;          // log file path / stream name
    private String environment;
    private String region;

    // ── Prometheus metric fields ──────────────────────────────────────────────
    private String  metricName;
    private Double  metricValue;

    // ── Unknown catch-all ─────────────────────────────────────────────────────
    @JsonIgnore
    private final Map<String, Object> extraFields = new HashMap<>();

    // ─────────────────────────────────────────────────────────────────────────
    // JSON deserialization — maps every known alias to a named field
    // ─────────────────────────────────────────────────────────────────────────

    @JsonAnySetter
    public void addExtra(String key, Object value) {
        if (value == null) return;
        switch (key) {
            // ── Level aliases ────────────────────────────────────────────────
            case "severity", "lvl", "log_level", "loglevel" -> {
                if (this.level == null) this.level = String.valueOf(value);
            }
            // ── Service aliases ──────────────────────────────────────────────
            case "app", "application", "service_name", "app_name", "job" -> {
                if (this.service == null) this.service = String.valueOf(value);
            }
            // ── Message aliases ──────────────────────────────────────────────
            case "log", "msg", "error", "err", "exception", "text" -> {
                if (this.message == null) this.message = String.valueOf(value);
            }
            // ── Trace aliases ────────────────────────────────────────────────
            case "trace_id"     -> this.traceId       = String.valueOf(value);
            case "span_id"      -> this.spanId        = String.valueOf(value);
            case "request_id"   -> this.requestId     = String.valueOf(value);
            // ── Container aliases ────────────────────────────────────────────
            case "container_id"   -> this.containerId   = String.valueOf(value);
            case "container_name" -> this.containerName = String.valueOf(value);
            case "namespace", "namespace_name" -> this.namespace = String.valueOf(value);
            // ── Fluent Bit kubernetes metadata block ─────────────────────────
            case "kubernetes"   -> unpackKubernetesBlock(value);
            // ── Prometheus metric-specific ───────────────────────────────────
            case "metric_name"  -> this.metricName  = String.valueOf(value);
            case "metric_value" -> {
                try { this.metricValue = Double.parseDouble(String.valueOf(value)); }
                catch (NumberFormatException ignored) {}
            }
            // ── Everything else ──────────────────────────────────────────────
            default -> this.extraFields.put(key, value);
        }
    }

    /**
     * Fluent Bit Kubernetes metadata block — unpack the fields we care about.
     * Example:
     * {
     *   "pod_name":        "payment-service-abc123",
     *   "namespace_name":  "production",
     *   "container_name":  "payment-service",
     *   "docker_id":       "abcdef...",
     *   "host":            "node-1",
     *   "labels":          { "app": "payment-service" }
     * }
     */
    @SuppressWarnings("unchecked")
    private void unpackKubernetesBlock(Object value) {
        if (!(value instanceof Map)) return;
        Map<String, Object> k8s = (Map<String, Object>) value;

        setIfNull("containerName", containerName,  k8s.get("container_name"));
        setIfNull("containerId",   containerId,    k8s.get("docker_id"));
        setIfNull("host",          host,           k8s.get("host"));
        setIfNull("namespace",     namespace,      coalesceMap(k8s, "namespace_name", "namespace"));

        // Service: prefer pod_name label > container_name > pod_name
        if (this.service == null) {
            Object labels = k8s.get("labels");
            if (labels instanceof Map) {
                Object appLabel = ((Map<?, ?>) labels).get("app");
                if (appLabel != null) this.service = String.valueOf(appLabel);
            }
        }
        if (this.service == null) {
            Object podName = coalesceMap(k8s, "pod_name", "container_name");
            if (podName != null) this.service = stripPodSuffix(String.valueOf(podName));
        }

        // Store remaining k8s fields as extraFields with "k8s_" prefix
        k8s.forEach((k, v) -> {
            String sk = String.valueOf(k);
            if (!sk.equals("container_name") && !sk.equals("docker_id") &&
                !sk.equals("host") && !sk.equals("namespace_name") &&
                !sk.equals("namespace") && !sk.equals("pod_name") &&
                !sk.equals("labels")) {
                this.extraFields.put("k8s_" + sk, v);
            }
        });
    }

    /** Remove Kubernetes-generated random suffix from pod name to get the deployment name. */
    private String stripPodSuffix(String podName) {
        // "payment-service-7d9f8b6c5-xk2pq" → "payment-service"
        return podName.replaceAll("-[a-f0-9]{8,10}-[a-z0-9]{5}$", "")
                      .replaceAll("-[a-z0-9]{5}$", "");
    }

    private void setIfNull(String fieldName, String current, Object newVal) {
        if (current != null || newVal == null) return;
        String v = String.valueOf(newVal).trim();
        if (v.isEmpty() || v.equals("null")) return;
        switch (fieldName) {
            case "containerName" -> this.containerName = v;
            case "containerId"   -> this.containerId   = v;
            case "host"          -> this.host          = v;
            case "namespace"     -> this.namespace     = v;
        }
    }

    private Object coalesceMap(Map<String, Object> map, String... keys) {
        for (String k : keys) {
            Object v = map.get(k);
            if (v != null) return v;
        }
        return null;
    }

    /** Expose extraFields under the "extraFields" key — never merged into top level. */
    @JsonAnyGetter
    public Map<String, Object> getExtraFields() {
        return extraFields.isEmpty() ? null : extraFields;
    }

    // ─────────────────────────────────────────────────────────────────────────
    // Normalization — called by KafkaProducerService before sending
    // ─────────────────────────────────────────────────────────────────────────

    public void normalize() {
        // ── service ──────────────────────────────────────────────────────────
        if (blank(this.service)) {
            this.service = (notBlank(this.containerName)) ? this.containerName
                         : (notBlank(this.namespace))     ? this.namespace + "-app"
                         : "unknown-service";
        } else {
            this.service = this.service.trim();
        }

        // ── level ─────────────────────────────────────────────────────────────
        if (blank(this.level)) {
            // For Prometheus metrics we set level=METRIC before normalize()
            // For app logs, infer from message text
            this.level = inferLevelFromMessage(this.message);
        } else {
            this.level = normalizeLevel(this.level);
        }

        // ── message ───────────────────────────────────────────────────────────
        if (this.message == null) this.message = "(no message)";

        // ── timestamp ─────────────────────────────────────────────────────────
        if (blank(this.timestamp)) this.timestamp = Instant.now().toString();
        else this.timestamp = normalizeTimestamp(this.timestamp);

        // ── environment ───────────────────────────────────────────────────────
        if (blank(this.environment)) {
            // Try to infer from namespace
            if (notBlank(this.namespace)) {
                String ns = this.namespace.toLowerCase();
                if (ns.contains("prod"))    this.environment = "production";
                else if (ns.contains("stag") || ns.contains("uat")) this.environment = "staging";
                else if (ns.contains("dev"))  this.environment = "dev";
                else                          this.environment = this.namespace;
            } else {
                this.environment = "unknown";
            }
        }
    }

    /** Infer log level from message text when the source doesn't supply one. */
    private String inferLevelFromMessage(String msg) {
        if (msg == null) return "INFO";
        String m = msg.toLowerCase();
        if (m.contains("fatal") || m.contains("critical") || m.contains("exception") ||
            m.contains("stacktrace") || m.contains(" error") || m.startsWith("error")) return "ERROR";
        if (m.contains("warn") || m.contains("deprecated") || m.contains("slow")) return "WARN";
        if (m.contains("debug") || m.contains("trace")) return "DEBUG";
        return "INFO";
    }

    public static String normalizeLevel(String raw) {
        if (raw == null || raw.isBlank()) return "INFO";
        return switch (raw.trim().toUpperCase()) {
            case "ERROR", "ERR", "FATAL", "CRITICAL", "SEVERE", "EMERG", "ALERT" -> "ERROR";
            case "WARN", "WARNING"                                                 -> "WARN";
            case "INFO", "INFORMATION", "NOTICE", "LOG"                           -> "INFO";
            case "DEBUG", "TRACE", "VERBOSE", "FINE", "FINER", "FINEST"           -> "DEBUG";
            case "METRIC", "METRICS"                                               -> "METRIC";
            default -> "INFO";
        };
    }

    /**
     * Prometheus timestamps are epoch milliseconds as a string integer.
     * Convert to ISO-8601 if that's what we got.
     */
    private String normalizeTimestamp(String ts) {
        if (ts == null) return Instant.now().toString();
        ts = ts.trim();
        // Pure epoch milliseconds (13-digit number)
        if (ts.matches("\\d{13}")) {
            try { return Instant.ofEpochMilli(Long.parseLong(ts)).toString(); }
            catch (Exception ignored) {}
        }
        // Pure epoch seconds (10-digit number)
        if (ts.matches("\\d{10}")) {
            try { return Instant.ofEpochSecond(Long.parseLong(ts)).toString(); }
            catch (Exception ignored) {}
        }
        return ts; // assume already ISO-8601
    }

    private boolean blank(String s) { return s == null || s.isBlank(); }
    private boolean notBlank(String s) { return s != null && !s.isBlank(); }
}
