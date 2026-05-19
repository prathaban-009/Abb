package com.logpod.processor.ai;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.logpod.processor.document.LogDocument;
import com.logpod.processor.dto.LogSearchRequest;
import com.logpod.processor.service.LogSearchService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.web.reactive.function.client.WebClient;

import java.io.IOException;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * AI analysis service — wraps Anthropic Claude.
 *
 * Fixed for v2:
 *  - Prompt builder now separates logs vs metrics for better AI reasoning
 *  - Fluent Bit logs include namespace/container context in the prompt
 *  - Prometheus metrics formatted as a readable table, not raw JSON
 *  - System prompt updated to know about all three source types
 *  - answerQuestion now fetches both logs AND metrics when the question
 *    is about performance / resource usage (heuristic keyword detection)
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AiLogAnalysisService {

    private final LogSearchService searchService;
    private final WebClient.Builder webClientBuilder;
    private final ObjectMapper objectMapper;

    @Value("${logpod.ai.anthropic-api-key}")
    private String anthropicApiKey;

    @Value("${logpod.ai.model:claude-sonnet-4-20250514}")
    private String model;

    @Value("${logpod.ai.max-tokens:2000}")
    private int maxTokens;

    private static final String ANTHROPIC_URL = "https://api.anthropic.com";

    // ─────────────────────────────────────────────────────────────────────────
    // Public API
    // ─────────────────────────────────────────────────────────────────────────

    /**
     * Answer a free-form question using logs + (optionally) metrics as context.
     */
    public String answerQuestion(String question, String service, String level, String from, String to) {
        try {
            // 1. Fetch app/fluent-bit logs
            LogSearchRequest logReq = new LogSearchRequest();
            logReq.setService(service);
            if (!"METRIC".equals(level)) logReq.setLevel(level);
            logReq.setFrom(from);
            logReq.setTo(to);
            logReq.setQ(extractKeywords(question));
            logReq.setPage(0);
            logReq.setSize(60);
            List<LogDocument> logs = searchService.search(logReq).getLogs();

            // 2. If the question is performance/resource oriented, also fetch metrics
            List<Map<String, Object>> metricStats = List.of();
            if (isMetricQuestion(question)) {
                metricStats = fetchRecentMetricStats(service, from, to);
            }

            // 3. Build and call
            String prompt = buildAnalysisPrompt(question, logs, metricStats, service, level);
            return callClaude(prompt);

        } catch (IOException e) {
            log.error("[AI] Log fetch failed: {}", e.getMessage());
            return "Error fetching logs: " + e.getMessage();
        } catch (Exception e) {
            log.error("[AI] Analysis failed: {}", e.getMessage());
            return "AI analysis failed: " + e.getMessage();
        }
    }

    /**
     * Generate a summary report for a time window.
     * Includes both log stats and available metric stats.
     */
    public String generateReportSummary(List<LogDocument> logs, String intervalLabel) {
        String prompt = buildReportPrompt(logs, intervalLabel);
        try { return callClaude(prompt); }
        catch (Exception e) {
            log.error("[AI] Report generation failed: {}", e.getMessage());
            return "Report generation failed: " + e.getMessage();
        }
    }

    /**
     * Root-cause analysis for a detected anomaly.
     */
    public String analyzeAnomaly(String service, String anomalyDescription, List<LogDocument> contextLogs) {
        // Also pull metrics for this service to enrich the RCA
        List<Map<String, Object>> metricStats = List.of();
        try {
            String from = Instant.now().minus(15, ChronoUnit.MINUTES).toString();
            metricStats = fetchRecentMetricStats(service, from, null);
        } catch (Exception ignored) {}

        String prompt = buildRcaPrompt(service, anomalyDescription, contextLogs, metricStats);
        try { return callClaude(prompt); }
        catch (Exception e) {
            log.error("[AI] RCA failed: {}", e.getMessage());
            return "RCA failed: " + e.getMessage();
        }
    }

    // ─────────────────────────────────────────────────────────────────────────
    // Prompt builders
    // ─────────────────────────────────────────────────────────────────────────

    private String buildSystemPrompt() {
        return """
                You are LogPod AI — an expert observability assistant embedded in LogPod, \
                a real-time platform for microservices and Kubernetes clusters.
                
                You have access to three types of data:
                
                1. APPLICATION LOGS — structured logs from app services (level: INFO/WARN/ERROR/DEBUG)
                2. FLUENT BIT LOGS  — container/pod logs collected by Fluent Bit from Kubernetes.
                   These include Kubernetes metadata: namespace, pod name, container name.
                3. PROMETHEUS METRICS — numeric time-series samples (level: METRIC).
                   Fields: metricName (e.g. container_cpu_usage_seconds_total), metricValue (numeric).
                
                Your responsibilities:
                - Detect error patterns, root causes, and resource anomalies
                - Correlate log errors with metric spikes (CPU/memory/restarts)
                - Use namespace and container context from Fluent Bit to pinpoint issues
                - Explain Prometheus metrics in plain language (not just raw numbers)
                - Recommend concrete remediation steps
                - Format responses in Markdown with clear sections
                
                Rules:
                - Never confuse a METRIC entry with a log message
                - Always name the service, namespace, or pod when you identify an issue
                - For metrics, explain what a high/low value means in practice
                """;
    }

    private String buildAnalysisPrompt(String question, List<LogDocument> logs,
                                        List<Map<String, Object>> metricStats,
                                        String service, String level) {
        StringBuilder sb = new StringBuilder();
        sb.append("## Question\n").append(question).append("\n\n");

        if (service != null) sb.append("**Service filter:** ").append(service).append("\n");
        if (level   != null) sb.append("**Level filter:** ").append(level).append("\n");
        sb.append("\n");

        // Split logs by source
        List<LogDocument> appLogs = logs.stream()
                .filter(l -> !"METRIC".equals(l.getLevel()) && !"fluent-bit".equals(l.getLogSource()))
                .limit(30).collect(Collectors.toList());
        List<LogDocument> fbLogs = logs.stream()
                .filter(l -> "fluent-bit".equals(l.getLogSource()))
                .limit(20).collect(Collectors.toList());

        if (!appLogs.isEmpty()) {
            sb.append("## Application Logs (").append(appLogs.size()).append(")\n```\n");
            appLogs.forEach(l -> sb.append(formatLogLine(l)));
            sb.append("```\n\n");
        }

        if (!fbLogs.isEmpty()) {
            sb.append("## Fluent Bit / Container Logs (").append(fbLogs.size()).append(")\n```\n");
            fbLogs.forEach(l -> sb.append(formatFluentBitLine(l)));
            sb.append("```\n\n");
        }

        if (!metricStats.isEmpty()) {
            sb.append("## Prometheus Metrics (recent avg/min/max)\n");
            sb.append("| Metric | Count | Avg | Min | Max |\n");
            sb.append("|--------|-------|-----|-----|-----|\n");
            metricStats.stream().limit(20).forEach(m ->
                sb.append(String.format("| %s | %s | %.4f | %.4f | %.4f |\n",
                    m.get("metricName"), m.get("count"),
                    toDouble(m.get("avg")), toDouble(m.get("min")), toDouble(m.get("max"))))
            );
            sb.append("\n");
        }

        if (appLogs.isEmpty() && fbLogs.isEmpty() && metricStats.isEmpty()) {
            sb.append("_No data found for the given filters._\n\n");
        }

        sb.append("Please analyse the above data and answer the question thoroughly.");
        return sb.toString();
    }

    private String buildReportPrompt(List<LogDocument> logs, String intervalLabel) {
        long errors  = logs.stream().filter(l -> "ERROR".equals(l.getLevel())).count();
        long warns   = logs.stream().filter(l -> "WARN".equals(l.getLevel())).count();
        long infos   = logs.stream().filter(l -> "INFO".equals(l.getLevel())).count();
        long metrics = logs.stream().filter(l -> "METRIC".equals(l.getLevel())).count();
        long fbLogs  = logs.stream().filter(l -> "fluent-bit".equals(l.getLogSource())).count();
        long services = logs.stream().map(LogDocument::getService).distinct().count();
        long namespaces = logs.stream().map(LogDocument::getNamespace).filter(ns -> ns != null)
                              .distinct().count();

        StringBuilder sb = new StringBuilder();
        sb.append("## Report for interval: **").append(intervalLabel).append("**\n\n");
        sb.append("### Statistics\n");
        sb.append("- Total entries: ").append(logs.size())
          .append(" (").append(errors).append(" ERROR, ")
          .append(warns).append(" WARN, ")
          .append(infos).append(" INFO, ")
          .append(metrics).append(" METRIC, ")
          .append(fbLogs).append(" Fluent Bit)\n");
        sb.append("- Unique services: ").append(services).append("\n");
        sb.append("- Kubernetes namespaces: ").append(namespaces).append("\n\n");

        // Sample app logs
        List<LogDocument> appSample = logs.stream()
                .filter(l -> !"METRIC".equals(l.getLevel())).limit(35)
                .collect(Collectors.toList());
        if (!appSample.isEmpty()) {
            sb.append("### Sample Log Entries\n```\n");
            appSample.forEach(l -> sb.append(formatLogLine(l)));
            sb.append("```\n\n");
        }

        // Sample metrics
        List<LogDocument> metricSample = logs.stream()
                .filter(l -> "METRIC".equals(l.getLevel())).limit(10)
                .collect(Collectors.toList());
        if (!metricSample.isEmpty()) {
            sb.append("### Sample Prometheus Metrics\n");
            sb.append("| Metric | Value | Service | Timestamp |\n|--------|-------|---------|----------|\n");
            metricSample.forEach(l -> sb.append(String.format("| %s | %s | %s | %s |\n",
                    nvl(l.getMetricName()), nvl(l.getMetricValue()), nvl(l.getService()), nvl(l.getTimestamp()))));
            sb.append("\n");
        }

        sb.append("Generate a structured report: Executive Summary, Error Analysis, ");
        sb.append("Kubernetes/Fluent Bit Insights, Prometheus Metric Observations, Recommendations.");
        return sb.toString();
    }

    private String buildRcaPrompt(String service, String anomalyDescription,
                                   List<LogDocument> contextLogs,
                                   List<Map<String, Object>> metricStats) {
        StringBuilder sb = new StringBuilder();
        sb.append("## Root Cause Analysis\n");
        sb.append("**Service:** ").append(service).append("\n");
        sb.append("**Anomaly:** ").append(anomalyDescription).append("\n\n");

        if (!contextLogs.isEmpty()) {
            sb.append("### Log Context\n```\n");
            contextLogs.stream().limit(30).forEach(l -> sb.append(
                    "fluent-bit".equals(l.getLogSource()) ? formatFluentBitLine(l) : formatLogLine(l)));
            sb.append("```\n\n");
        }

        if (!metricStats.isEmpty()) {
            sb.append("### Recent Prometheus Metrics for ").append(service).append("\n");
            sb.append("| Metric | Avg | Max |\n|--------|-----|-----|\n");
            metricStats.stream().limit(10).forEach(m ->
                sb.append(String.format("| %s | %.4f | %.4f |\n",
                    m.get("metricName"), toDouble(m.get("avg")), toDouble(m.get("max")))));
            sb.append("\n");
        }

        sb.append("Perform RCA. Identify:\n");
        sb.append("1. Most likely root cause (reference specific log messages or metric values)\n");
        sb.append("2. Affected downstream services or namespaces\n");
        sb.append("3. Immediate remediation steps\n");
        sb.append("4. Long-term prevention recommendations\n");
        return sb.toString();
    }

    // ─────────────────────────────────────────────────────────────────────────
    // Formatting helpers
    // ─────────────────────────────────────────────────────────────────────────

    private String formatLogLine(LogDocument l) {
        return String.format("[%s] [%s] [%s] %s\n",
                nvl(l.getTimestamp()), nvl(l.getLevel()), nvl(l.getService()), nvl(l.getMessage()));
    }

    private String formatFluentBitLine(LogDocument l) {
        return String.format("[%s] [%s] [%s/%s/%s] %s\n",
                nvl(l.getTimestamp()), nvl(l.getLevel()),
                nvl(l.getNamespace()), nvl(l.getService()), nvl(l.getContainerName()),
                nvl(l.getMessage()));
    }

    private String nvl(Object o) { return o != null ? String.valueOf(o) : "—"; }

    private double toDouble(Object o) {
        if (o == null) return 0.0;
        if (o instanceof Number n) return n.doubleValue();
        try { return Double.parseDouble(String.valueOf(o)); } catch (Exception e) { return 0.0; }
    }

    // ─────────────────────────────────────────────────────────────────────────
    // Helpers
    // ─────────────────────────────────────────────────────────────────────────

    private List<Map<String, Object>> fetchRecentMetricStats(String service, String from, String to) throws IOException {
        if (from == null) from = Instant.now().minus(15, ChronoUnit.MINUTES).toString();
        return searchService.metricStats(from, to, service);
    }

    private boolean isMetricQuestion(String q) {
        if (q == null) return false;
        String lower = q.toLowerCase();
        return lower.contains("cpu") || lower.contains("memory") || lower.contains("mem")
            || lower.contains("metric") || lower.contains("resource") || lower.contains("usage")
            || lower.contains("performance") || lower.contains("latency") || lower.contains("throughput")
            || lower.contains("disk") || lower.contains("network") || lower.contains("bandwidth")
            || lower.contains("prometheus") || lower.contains("overload") || lower.contains("slow");
    }

    private String extractKeywords(String question) {
        return question
            .replaceAll("(?i)\\b(why|what|when|how|is|are|the|a|an|does|do|did|can|could|show|me|tell|about|my|our|its|there|any|all|this|that|these|those|which|who|where|by|for|on|at|to|of|in|and|or|with|was|were|has|have|had|be|been|being)\\b", " ")
            .replaceAll("\\s+", " ").trim();
    }

    // ─────────────────────────────────────────────────────────────────────────
    // Claude API call
    // ─────────────────────────────────────────────────────────────────────────

    private String callClaude(String userPrompt) {
        WebClient client = webClientBuilder
                .baseUrl(ANTHROPIC_URL)
                .defaultHeader("x-api-key", anthropicApiKey)
                .defaultHeader("anthropic-version", "2023-06-01")
                .defaultHeader("Content-Type", "application/json")
                .build();

        Map<String, Object> body = Map.of(
                "model", model,
                "max_tokens", maxTokens,
                "system", buildSystemPrompt(),
                "messages", List.of(Map.of("role", "user", "content", userPrompt))
        );

        try {
            String responseJson = client.post().uri("/v1/messages")
                    .bodyValue(body).retrieve().bodyToMono(String.class).block();
            JsonNode root = objectMapper.readTree(responseJson);
            JsonNode content = root.path("content");
            if (content.isArray() && content.size() > 0) {
                return content.get(0).path("text").asText("(no response)");
            }
            return "(empty response from AI)";
        } catch (Exception e) {
            log.error("[AI] Claude API call failed: {}", e.getMessage());
            throw new RuntimeException("Claude API error: " + e.getMessage(), e);
        }
    }
}
