package com.logpod.processor.service;

import com.logpod.processor.document.LogDocument;
import com.logpod.processor.repository.LogRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Kafka consumer — converts the raw Map from Kafka into a typed LogDocument
 * and persists it to Elasticsearch.
 *
 * Handles three source types produced by IngestionController:
 *   "app"        — plain structured JSON logs
 *   "fluent-bit" — Fluent Bit HTTP output (kubernetes metadata already unpacked)
 *   "prometheus" — Prometheus remote_write samples (level = METRIC)
 *
 * All known fields are read directly from the top-level map keys.
 * Any remaining keys land in the metadata object.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class KafkaConsumerService {

    private final LogRepository logRepository;
    private final ApplicationEventPublisher eventPublisher;

    /** All top-level keys that map to named LogDocument fields. */
    private static final Set<String> KNOWN_KEYS = Set.of(
        "service", "level", "message", "timestamp", "logSource",
        "traceId", "trace_id", "spanId", "span_id",
        "requestId", "request_id",
        "containerId", "container_id",
        "containerName", "container_name",
        "namespace", "namespace_name",
        "host", "source", "environment", "region",
        "metricName", "metric_name",
        "metricValue", "metric_value",
        "extraFields"
    );

    @KafkaListener(topics = "logs-topic", groupId = "logpod-processor-v2")
    public void consumeLog(Map<String, Object> raw) {
        if (raw == null || raw.isEmpty()) {
            log.warn("[Consumer] Received null/empty message — skipping");
            return;
        }
        try {
            LogDocument doc = buildDocument(raw);
            logRepository.save(doc);
            eventPublisher.publishEvent(new LogReceivedEvent(this, doc));
            log.info("[Consumer] Stored id={} source='{}' service='{}' level='{}'",
                    doc.getId(), doc.getLogSource(), doc.getService(), doc.getLevel());
        } catch (Exception e) {
            log.error("[Consumer] Failed to process message: {} | raw={}", e.getMessage(), raw, e);
        }
    }

    // ─────────────────────────────────────────────────────────────────────────

    private LogDocument buildDocument(Map<String, Object> raw) {
        // ── 1. Collect extra (unknown) fields into metadata ───────────────────
        Map<String, Object> metadata = new LinkedHashMap<>();

        // Merge "extraFields" sub-map (serialised by LogPayload)
        Object extras = raw.get("extraFields");
        if (extras instanceof Map<?, ?> extraMap) {
            extraMap.forEach((k, v) -> {
                if (v != null) metadata.put(String.valueOf(k), v);
            });
        }

        // Any unknown top-level key also goes to metadata
        raw.forEach((k, v) -> {
            if (!KNOWN_KEYS.contains(k) && v != null) {
                metadata.put(k, v);
            }
        });
        metadata.keySet().removeAll(KNOWN_KEYS); // safety de-dup

        // ── 2. Build LogDocument ──────────────────────────────────────────────
        String service  = normalizeService(coalesce(raw, "service"));
        String rawLevel = coalesce(raw, "level");
        String level    = normalizeLevel(rawLevel);
        String message  = strOrDefault(raw, "message", "(no message)");
        String ts       = strOrDefault(raw, "timestamp", Instant.now().toString());

        // For Prometheus metrics, make the message more informative if it's missing
        if ("METRIC".equals(level) && "(no message)".equals(message)) {
            String mn = str(raw, "metricName");
            Object mv = raw.get("metricValue");
            if (mn != null) {
                message = mv != null ? mn + " = " + mv : mn;
            }
        }

        return LogDocument.builder()
                .id(UUID.randomUUID().toString())
                .service(service)
                .level(level)
                .message(message)
                .timestamp(ts)
                .logSource(str(raw, "logSource"))
                .traceId(coalesce(raw, "traceId", "trace_id"))
                .spanId(coalesce(raw, "spanId", "span_id"))
                .requestId(coalesce(raw, "requestId", "request_id"))
                .containerId(coalesce(raw, "containerId", "container_id"))
                .containerName(coalesce(raw, "containerName", "container_name"))
                .namespace(coalesce(raw, "namespace", "namespace_name"))
                .host(str(raw, "host"))
                .source(str(raw, "source"))
                .environment(strOrDefault(raw, "environment", "unknown"))
                .region(str(raw, "region"))
                .metricName(coalesce(raw, "metricName", "metric_name"))
                .metricValue(toDouble(raw.get("metricValue")))
                .metadata(metadata.isEmpty() ? null : metadata)
                .build();
    }

    // ─────────────────────────────────────────────────────────────────────────
    // Field helpers
    // ─────────────────────────────────────────────────────────────────────────

    private String str(Map<String, Object> raw, String key) {
        Object v = raw.get(key);
        if (v == null) return null;
        String s = String.valueOf(v).trim();
        return (s.isEmpty() || s.equalsIgnoreCase("null")) ? null : s;
    }

    private String strOrDefault(Map<String, Object> raw, String key, String fallback) {
        String v = str(raw, key);
        return (v != null) ? v : fallback;
    }

    private String coalesce(Map<String, Object> raw, String... keys) {
        for (String k : keys) {
            String v = str(raw, k);
            if (v != null) return v;
        }
        return null;
    }

    private Double toDouble(Object v) {
        if (v == null) return null;
        if (v instanceof Number n) return n.doubleValue();
        try { return Double.parseDouble(String.valueOf(v)); }
        catch (NumberFormatException e) { return null; }
    }

    /**
     * Normalise service name.
     * Rejects null, blank, "null", "unknown" → "unknown-service".
     */
    private String normalizeService(String raw) {
        if (raw == null || raw.isBlank() ||
            raw.equalsIgnoreCase("null") || raw.equalsIgnoreCase("unknown")) {
            return "unknown-service";
        }
        return raw.trim();
    }

    /**
     * Normalise log level.
     * Handles Fluent Bit severity numbers, Java/Python/Go text levels,
     * and the special "METRIC" level from Prometheus.
     */
    private String normalizeLevel(String raw) {
        if (raw == null || raw.isBlank()) return "INFO";
        String upper = raw.trim().toUpperCase();
        return switch (upper) {
            case "ERROR", "ERR", "FATAL", "CRITICAL", "SEVERE", "EMERG", "ALERT",
                 "5", "6"          -> "ERROR";
            case "WARN", "WARNING",
                 "4"               -> "WARN";
            case "INFO", "INFORMATION", "NOTICE", "LOG",
                 "2", "3"         -> "INFO";
            case "DEBUG", "TRACE", "VERBOSE", "FINE", "FINER", "FINEST",
                 "0", "1"         -> "DEBUG";
            case "METRIC", "METRICS" -> "METRIC";
            default                  -> "INFO";
        };
    }

    // ── Spring event for SSE broadcasting ─────────────────────────────────────
    public static class LogReceivedEvent extends org.springframework.context.ApplicationEvent {
        private final LogDocument document;
        public LogReceivedEvent(Object source, LogDocument document) {
            super(source);
            this.document = document;
        }
        public LogDocument getDocument() { return document; }
    }
}
