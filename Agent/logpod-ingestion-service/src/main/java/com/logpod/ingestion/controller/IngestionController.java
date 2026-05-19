package com.logpod.ingestion.controller;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.logpod.ingestion.model.LogPayload;
import com.logpod.ingestion.service.KafkaProducerService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.io.IOException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import prometheus.Remote;
import prometheus.Types;

/**
 * Ingestion controller — accepts logs from three distinct sources:
 *
 *  1. /api/v1/logs          — plain structured JSON (single or batch array)
 *  2. /api/v1/logs/fluent   — Fluent Bit HTTP output (json / json_stream / json_lines / msgpack)
 *  3. /api/v1/metrics       — Prometheus remote_write (Snappy + Protobuf)
 *
 * All sources normalise into LogPayload, get Kafka-published on the same
 * "logs-topic", and are stored as LogDocument in Elasticsearch.
 */
@Slf4j
@RestController
@RequestMapping("/api/v1")
@RequiredArgsConstructor
@CrossOrigin(origins = "*")
public class IngestionController {

    private final KafkaProducerService kafkaProducerService;
    private final ObjectMapper objectMapper;

    // ─────────────────────────────────────────────────────────────────────────
    // 1.  Generic JSON endpoint  (apps, cURL, SDKs)
    // ─────────────────────────────────────────────────────────────────────────

    /**
     * Accepts:
     *   • A single JSON object   {"service":"x","level":"INFO","message":"..."}
     *   • A JSON array           [{"service":"x",...}, ...]
     *   • Fluent Bit default array  [[timestamp, {...}], [timestamp, {...}]]
     */
    @PostMapping("/logs")
    public ResponseEntity<Map<String, Object>> receiveLogs(@RequestBody JsonNode node) {
        List<LogPayload> payloads = parseJsonNode(node, "app");
        kafkaProducerService.sendBatch(payloads);
        log.info("[Ingestion] /logs accepted {} log(s)", payloads.size());
        return ResponseEntity.accepted().body(Map.of("status", "accepted", "count", payloads.size()));
    }

    @PostMapping("/logs/batch")
    public ResponseEntity<Map<String, Object>> receiveLogsBatch(@RequestBody JsonNode node) {
        List<LogPayload> payloads = parseJsonNode(node, "app");
        kafkaProducerService.sendBatch(payloads);
        log.info("[Ingestion] /logs/batch accepted {} log(s)", payloads.size());
        return ResponseEntity.accepted().body(Map.of("status", "accepted", "count", payloads.size()));
    }

    // ─────────────────────────────────────────────────────────────────────────
    // 2.  Fluent Bit dedicated endpoint
    //     Fluent Bit HTTP output sends:
    //       Content-Type: application/json   (json / json_stream output format)
    //       Content-Type: application/msgpack (msgpack format — NOT supported here, use json)
    //
    //     Supported Fluent Bit output formats:
    //       Format json       → single JSON object {"date":..., "log":..., "kubernetes":{...}}
    //       Format json_stream→ newline-delimited JSON objects (each line is one record)
    //       Format json_lines → array of [timestamp, record] pairs
    // ─────────────────────────────────────────────────────────────────────────

    @PostMapping(value = "/logs/fluent", consumes = {"application/json", "application/x-ndjson",
                                                      "application/msgpack", "*/*"})
    public ResponseEntity<Map<String, Object>> receiveFluentBit(
            @RequestBody(required = false) String rawBody) {

        if (rawBody == null || rawBody.isBlank()) {
            return ResponseEntity.accepted().body(Map.of("status", "accepted", "count", 0));
        }

        List<LogPayload> payloads = new ArrayList<>();
        String[] lines = rawBody.split("\n");

        for (String line : lines) {
            line = line.trim();
            if (line.isEmpty()) continue;
            try {
                JsonNode node = objectMapper.readTree(line);
                List<LogPayload> parsed = parseJsonNode(node, "fluent-bit");
                payloads.addAll(parsed);
            } catch (Exception e) {
                log.warn("[Ingestion/FluentBit] Could not parse line: {} — {}", line.substring(0, Math.min(80, line.length())), e.getMessage());
            }
        }

        if (!payloads.isEmpty()) {
            kafkaProducerService.sendBatch(payloads);
        }
        log.info("[Ingestion/FluentBit] Accepted {} log(s) from Fluent Bit", payloads.size());
        return ResponseEntity.accepted().body(Map.of("status", "accepted", "count", payloads.size()));
    }

    // ─────────────────────────────────────────────────────────────────────────
    // 3.  Prometheus remote_write endpoint
    //     Prometheus sends Snappy-compressed Protobuf (WriteRequest).
    //     Each TimeSeries becomes one METRIC-level LogPayload.
    // ─────────────────────────────────────────────────────────────────────────

    @PostMapping(value = "/metrics", consumes = "*/*")
    public ResponseEntity<String> receiveMetrics(@RequestBody byte[] body) {
        log.info("[Ingestion/Prometheus] Received remote_write payload: {} bytes", body.length);
        try {
            // Decompress Snappy
            byte[] decompressed = org.xerial.snappy.Snappy.uncompress(body);

            // Parse Protobuf WriteRequest
            Remote.WriteRequest writeRequest =
                    Remote.WriteRequest.parseFrom(decompressed);

            List<LogPayload> payloads = convertPrometheusToPayloads(writeRequest);

            if (!payloads.isEmpty()) {
                kafkaProducerService.sendBatch(payloads);
                log.info("[Ingestion/Prometheus] Converted and sent {} metric samples", payloads.size());
            }
            return ResponseEntity.accepted().build();

        } catch (Exception e) {
            log.error("[Ingestion/Prometheus] Failed to process remote_write: {}", e.getMessage(), e);
            // Return 204 anyway — Prometheus will retry on 5xx, which would cause storms
            return ResponseEntity.noContent().build();
        }
    }

    // ─────────────────────────────────────────────────────────────────────────
    // Health check
    // ─────────────────────────────────────────────────────────────────────────

    @GetMapping("/health")
    public ResponseEntity<Map<String, String>> health() {
        return ResponseEntity.ok(Map.of("status", "UP", "service", "logpod-ingestion-service"));
    }

    // ─────────────────────────────────────────────────────────────────────────
    // Helpers
    // ─────────────────────────────────────────────────────────────────────────

    /**
     * Parse a JsonNode (single object OR array) into a list of LogPayloads.
     * Handles:
     *   • Single object  → list of 1
     *   • Array of objects → list of N
     *   • Array of [timestamp, object] pairs (Fluent Bit json_lines) → list of N
     */
    private List<LogPayload> parseJsonNode(JsonNode node, String source) {
        List<LogPayload> out = new ArrayList<>();
        if (node == null || node.isNull()) return out;

        if (node.isArray()) {
            for (JsonNode element : node) {
                if (element.isArray() && element.size() == 2 && element.get(1).isObject()) {
                    // Fluent Bit [timestamp, record] pair
                    LogPayload p = toPayload(element.get(1), source);
                    // If the first element looks like an epoch timestamp, use it
                    JsonNode ts = element.get(0);
                    if (p.getTimestamp() == null && (ts.isNumber() || ts.isTextual())) {
                        p.addExtra("timestamp_from_fb", ts.asText());
                    }
                    out.add(p);
                } else if (element.isObject()) {
                    out.add(toPayload(element, source));
                }
            }
        } else if (node.isObject()) {
            out.add(toPayload(node, source));
        }
        return out;
    }

    private LogPayload toPayload(JsonNode node, String source) {
        LogPayload p = objectMapper.convertValue(node, LogPayload.class);
        p.setLogSource(source);

        // Fluent Bit puts the timestamp under "date" (epoch float) or "@timestamp"
        if (p.getTimestamp() == null) {
            JsonNode dateFld = node.get("date");
            if (dateFld != null && dateFld.isNumber()) {
                long epochMs = (long)(dateFld.doubleValue() * 1000);
                p.setTimestamp(Instant.ofEpochMilli(epochMs).toString());
            }
            JsonNode atTs = node.get("@timestamp");
            if (atTs != null && !atTs.isNull()) {
                p.setTimestamp(atTs.asText());
            }
        }
        return p;
    }

    /**
     * Convert a Prometheus WriteRequest to LogPayload list.
     * Each TimeSeries + Sample becomes one METRIC entry.
     *
     * Label extraction:
     *   __name__   → metricName  (e.g. "container_cpu_usage_seconds_total")
     *   pod        → service     (stripped of k8s suffix)
     *   container  → containerName
     *   namespace  → namespace
     *   node / instance → host
     *   job        → used as fallback service if pod is absent
     */
    private List<LogPayload> convertPrometheusToPayloads(Remote.WriteRequest req) {
        List<LogPayload> payloads = new ArrayList<>();

        for (Types.TimeSeries ts : req.getTimeseriesList()) {
            // ── Extract labels ────────────────────────────────────────────────
            Map<String, String> labels = new HashMap<>();
            for (Types.Label label : ts.getLabelsList()) {
                labels.put(label.getName(), label.getValue());
            }

            String metricName  = labels.getOrDefault("__name__", "unknown_metric");
            String podName     = labels.get("pod");
            String containerN  = labels.getOrDefault("container", labels.get("container_name"));
            String namespace   = labels.getOrDefault("namespace", labels.get("namespace_name"));
            String instance    = labels.getOrDefault("node", labels.getOrDefault("instance", null));
            String job         = labels.get("job");

            // ── Derive service name ────────────────────────────────────────────
            String service;
            if (podName != null && !podName.isBlank()) {
                service = stripK8sSuffix(podName);
            } else if (containerN != null && !containerN.isBlank()) {
                service = containerN;
            } else if (job != null && !job.isBlank()) {
                service = job;
            } else {
                service = "prometheus-" + metricName.split("_")[0];
            }

            // ── Build one payload per sample ───────────────────────────────────
            for (prometheus.Types.Sample sample : ts.getSamplesList()) {
                double value = sample.getValue();

                // Skip NaN / Inf — not meaningful as log entries
                if (Double.isNaN(value) || Double.isInfinite(value)) continue;

                LogPayload p = new LogPayload();
                p.setLogSource("prometheus");
                p.setService(service);
                p.setLevel("METRIC");
                p.setMetricName(metricName);
                p.setMetricValue(value);
                p.setMessage(buildMetricMessage(metricName, value, labels));
                p.setTimestamp(Instant.ofEpochMilli(sample.getTimestamp()).toString());
                p.setContainerName(containerN);
                p.setNamespace(namespace);
                p.setHost(instance);

                // Store ALL labels as extra fields with "prom_" prefix
                labels.forEach((k, v) -> {
                    if (!k.equals("__name__")) p.addExtra("prom_" + k, v);
                });

                payloads.add(p);
            }
        }
        return payloads;
    }

    /**
     * Build a human-readable metric message.
     * e.g. "container_cpu_usage_seconds_total = 0.452 {pod=payment-service-xxx, namespace=prod}"
     */
    private String buildMetricMessage(String name, double value, Map<String, String> labels) {
        StringBuilder sb = new StringBuilder();
        sb.append(name).append(" = ").append(formatMetricValue(value));

        // Append the most useful labels
        List<String> interesting = List.of("pod", "container", "namespace", "node", "job", "instance");
        StringJoiner sj = new StringJoiner(", ", " {", "}");
        boolean any = false;
        for (String k : interesting) {
            String v = labels.get(k);
            if (v != null && !v.isBlank()) { sj.add(k + "=" + v); any = true; }
        }
        if (any) sb.append(sj);
        return sb.toString();
    }

    private String formatMetricValue(double v) {
        if (v == Math.floor(v) && !Double.isInfinite(v)) return String.valueOf((long)v);
        return String.format("%.6f", v);
    }

    /** Remove Kubernetes random pod suffixes: "payment-svc-7d9f8b6c5-xk2pq" → "payment-svc" */
    private String stripK8sSuffix(String name) {
        return name.replaceAll("-[a-f0-9]{8,10}-[a-z0-9]{4,5}$", "")
                   .replaceAll("-[a-z0-9]{4,5}$", "");
    }
}

/** Tiny helper for joining strings — avoids an extra import. */
class StringJoiner {
    private final String delimiter, prefix, suffix;
    private final StringBuilder sb = new StringBuilder();
    private boolean first = true;
    StringJoiner(String delimiter, String prefix, String suffix) {
        this.delimiter = delimiter; this.prefix = prefix; this.suffix = suffix;
    }
    void add(String s) { if (!first) sb.append(delimiter); sb.append(s); first = false; }
    public String toString() { return sb.isEmpty() ? "" : prefix + sb + suffix; }
}
