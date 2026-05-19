package com.logpod.processor.service;

import co.elastic.clients.elasticsearch.ElasticsearchClient;
import co.elastic.clients.elasticsearch._types.FieldSort;
import co.elastic.clients.elasticsearch._types.FieldValue;
import co.elastic.clients.elasticsearch._types.SortOrder;
import co.elastic.clients.elasticsearch._types.aggregations.CalendarInterval;
import co.elastic.clients.elasticsearch._types.query_dsl.BoolQuery;
import co.elastic.clients.elasticsearch._types.query_dsl.Query;
import co.elastic.clients.elasticsearch.core.SearchResponse;
import com.logpod.processor.document.LogDocument;
import com.logpod.processor.dto.LogSearchRequest;
import com.logpod.processor.dto.LogSearchResponse;
import com.logpod.processor.dto.ServiceStats;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.util.*;
import java.util.stream.Collectors;

@Slf4j
@Service
@RequiredArgsConstructor
public class LogSearchService {

    private final ElasticsearchClient esClient;
    private static final String INDEX = "logpod-logs";

    private static final Set<String> ALLOWED_FIELD_VALUES = Set.of(
            "level", "environment", "region", "host",
            "containerName", "service", "namespace", "logSource", "metricName"
    );

    // ─────────────────────────────────────────────────────────────────────────
    // Main search
    // ─────────────────────────────────────────────────────────────────────────

    public LogSearchResponse search(LogSearchRequest req) throws IOException {
        List<Query> filters = buildFilters(req);

        BoolQuery.Builder boolQ = new BoolQuery.Builder();
        if (!filters.isEmpty()) boolQ.filter(filters);

        String sortField = notBlank(req.getSortBy()) ? req.getSortBy() : "timestamp";
        SortOrder sortOrder = "asc".equalsIgnoreCase(req.getSortOrder()) ? SortOrder.Asc : SortOrder.Desc;
        int from = req.getPage() * req.getSize();

        try {
            SearchResponse<LogDocument> resp = esClient.search(s -> s
                    .index(INDEX)
                    .query(q -> q.bool(boolQ.build()))
                    .from(from)
                    .size(req.getSize())
                    .sort(so -> so.field(FieldSort.of(f -> f.field(sortField).order(sortOrder)))),
                    LogDocument.class);

            List<LogDocument> hits = resp.hits().hits().stream()
                    .map(h -> { LogDocument d = h.source(); if (d != null && d.getId() == null) d.setId(h.id()); return d; })
                    .filter(Objects::nonNull)
                    .collect(Collectors.toList());

            long total = resp.hits().total() != null ? resp.hits().total().value() : 0;

            return LogSearchResponse.builder()
                    .logs(hits).total(total).page(req.getPage()).size(req.getSize())
                    .build();
        } catch (IOException e) {
            log.error("[Search] ES query failed: {}", e.getMessage(), e);
            throw e;
        }
    }

    // ─────────────────────────────────────────────────────────────────────────
    // Filter builder  (shared by search + volume + stats)
    // ─────────────────────────────────────────────────────────────────────────

    private List<Query> buildFilters(LogSearchRequest req) {
        List<Query> f = new ArrayList<>();

        // Multi-service / single-service
        if (req.getServices() != null && !req.getServices().isEmpty()) {
            List<FieldValue> vals = req.getServices().stream()
                    .filter(s -> s != null && !s.isBlank())
                    .map(FieldValue::of).collect(Collectors.toList());
            if (!vals.isEmpty()) f.add(Query.of(q -> q.terms(t -> t.field("service").terms(tv -> tv.value(vals)))));
        } else if (notBlank(req.getService())) {
            f.add(termQ("service", req.getService()));
        }

        // Multi-level / single-level
        if (req.getLevels() != null && !req.getLevels().isEmpty()) {
            List<FieldValue> vals = req.getLevels().stream()
                    .filter(l -> l != null && !l.isBlank())
                    .map(l -> FieldValue.of(l.toUpperCase())).collect(Collectors.toList());
            if (!vals.isEmpty()) f.add(Query.of(q -> q.terms(t -> t.field("level").terms(tv -> tv.value(vals)))));
        } else if (notBlank(req.getLevel())) {
            f.add(termQ("level", req.getLevel().toUpperCase()));
        }

        // Keyword filters
        addTermIfPresent(f, "containerName", req.getContainerName());
        addTermIfPresent(f, "containerId",   req.getContainerId());
        addTermIfPresent(f, "namespace",     req.getNamespace());
        addTermIfPresent(f, "environment",   req.getEnvironment());
        addTermIfPresent(f, "region",        req.getRegion());
        addTermIfPresent(f, "host",          req.getHost());
        addTermIfPresent(f, "traceId",       req.getTraceId());
        addTermIfPresent(f, "requestId",     req.getRequestId());
        addTermIfPresent(f, "logSource",     req.getLogSource());
        addTermIfPresent(f, "metricName",    req.getMetricName());

        // Full-text on message
        String fts = req.effectiveQuery();
        if (notBlank(fts)) {
            f.add(Query.of(q -> q.match(m -> m.field("message").query(fts))));
        }

        // Time range
        if (notBlank(req.getFrom()) || notBlank(req.getTo())) {
            f.add(buildRangeFilter(req.getFrom(), req.getTo()));
        }

        return f;
    }

    private void addTermIfPresent(List<Query> filters, String field, String value) {
        if (notBlank(value)) filters.add(termQ(field, value));
    }

    private Query termQ(String field, String value) {
        return Query.of(q -> q.term(t -> t.field(field).value(value)));
    }

    // ─────────────────────────────────────────────────────────────────────────
    // Aggregation helpers
    // ─────────────────────────────────────────────────────────────────────────

    /** All unique values for a given keyword field (for dropdown population). */
    public List<String> listFieldValues(String field) throws IOException {
        if (!ALLOWED_FIELD_VALUES.contains(field)) return List.of();
        SearchResponse<Void> resp = esClient.search(s -> s
                .index(INDEX).size(0)
                .aggregations("vals", a -> a.terms(t -> t.field(field).size(500))),
                Void.class);
        return resp.aggregations().get("vals").sterms().buckets().array()
                .stream()
                .map(b -> b.key().stringValue())
                .filter(s -> s != null && !s.isBlank())
                .sorted().collect(Collectors.toList());
    }

    /** Convenience: all unique service names. */
    public List<String> listServices() throws IOException {
        return listFieldValues("service");
    }

    /** Per-service ERROR count stats (used by charts). */
    public List<ServiceStats> stats() throws IOException {
        SearchResponse<Void> resp = esClient.search(s -> s
                .index(INDEX).size(0)
                .query(q -> q.term(t -> t.field("level").value("ERROR")))
                .aggregations("by_service", a -> a.terms(t -> t.field("service").size(100))),
                Void.class);
        return resp.aggregations().get("by_service").sterms().buckets().array()
                .stream()
                .map(b -> ServiceStats.builder().service(b.key().stringValue()).errorCount(b.docCount()).build())
                .sorted((a, b) -> Long.compare(b.getErrorCount(), a.getErrorCount()))
                .collect(Collectors.toList());
    }

    /**
     * Log volume over time (count per calendar-minute bucket).
     * Excludes METRIC-level documents by default so charts show real log activity.
     */
    public List<Map<String, Object>> volumeOverTime(
            String from, String to, String service, String level) throws IOException {

        List<Query> filters = new ArrayList<>();
        if (notBlank(from) || notBlank(to)) filters.add(buildRangeFilter(from, to));
        if (notBlank(service)) filters.add(termQ("service", service));
        if (notBlank(level))   filters.add(termQ("level", level.toUpperCase()));
        else {
            // Exclude raw Prometheus metrics from the log-volume chart by default
            filters.add(Query.of(q -> q.bool(b -> b.mustNot(termQ("level", "METRIC")))));
        }

        BoolQuery.Builder boolQ = new BoolQuery.Builder();
        if (!filters.isEmpty()) boolQ.filter(filters);

        SearchResponse<Void> resp = esClient.search(s -> s
                .index(INDEX).size(0)
                .query(q -> q.bool(boolQ.build()))
                .aggregations("over_time", a -> a.dateHistogram(dh -> dh
                        .field("timestamp")
                        .calendarInterval(CalendarInterval.Minute)
                        .minDocCount(0))),
                Void.class);

        return resp.aggregations().get("over_time").dateHistogram().buckets().array()
                .stream()
                .map(b -> {
                    Map<String, Object> m = new HashMap<>();
                    m.put("time", b.keyAsString());
                    m.put("count", b.docCount());
                    return m;
                })
                .collect(Collectors.toList());
    }

    /**
     * Prometheus metric stats — returns min/max/avg/last value per metric name
     * for the given time range and optional service filter.
     * Used by the new Metrics panel in the dashboard.
     */
    public List<Map<String, Object>> metricStats(
            String from, String to, String service) throws IOException {

        List<Query> filters = new ArrayList<>();
        filters.add(termQ("level", "METRIC"));
        if (notBlank(from) || notBlank(to)) filters.add(buildRangeFilter(from, to));
        if (notBlank(service)) filters.add(termQ("service", service));

        BoolQuery.Builder boolQ = new BoolQuery.Builder();
        boolQ.filter(filters);

        SearchResponse<Void> resp = esClient.search(s -> s
                .index(INDEX).size(0)
                .query(q -> q.bool(boolQ.build()))
                .aggregations("by_metric", a -> a
                        .terms(t -> t.field("metricName").size(200))
                        .aggregations(Map.of(
                            "avg_val", co.elastic.clients.elasticsearch._types.aggregations.Aggregation.of(
                                    agg -> agg.avg(avg -> avg.field("metricValue"))),
                            "max_val", co.elastic.clients.elasticsearch._types.aggregations.Aggregation.of(
                                    agg -> agg.max(mx -> mx.field("metricValue"))),
                            "min_val", co.elastic.clients.elasticsearch._types.aggregations.Aggregation.of(
                                    agg -> agg.min(mn -> mn.field("metricValue")))
                        ))
                ),
                Void.class);

        return resp.aggregations().get("by_metric").sterms().buckets().array()
                .stream()
                .map(b -> {
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("metricName", b.key().stringValue());
                    m.put("count",      b.docCount());
                    m.put("avg",        b.aggregations().get("avg_val").avg().value());
                    m.put("max",        b.aggregations().get("max_val").max().value());
                    m.put("min",        b.aggregations().get("min_val").min().value());
                    return m;
                })
                .collect(Collectors.toList());
    }

    /**
     * Fluent Bit namespace stats — count per namespace.
     * Excludes Prometheus metrics.
     */
    public List<Map<String, Object>> namespaceStats(String from, String to) throws IOException {
        List<Query> filters = new ArrayList<>();
        if (notBlank(from) || notBlank(to)) filters.add(buildRangeFilter(from, to));
        // Only Fluent Bit logs have namespace
        filters.add(termQ("logSource", "fluent-bit"));

        BoolQuery.Builder boolQ = new BoolQuery.Builder();
        boolQ.filter(filters);

        SearchResponse<Void> resp = esClient.search(s -> s
                .index(INDEX).size(0)
                .query(q -> q.bool(boolQ.build()))
                .aggregations("by_namespace", a -> a
                        .terms(t -> t.field("namespace").size(100))
                        .aggregations(Map.of(
                            "error_count", co.elastic.clients.elasticsearch._types.aggregations.Aggregation.of(
                                    agg -> agg.filter(f -> f.term(tm -> tm.field("level").value("ERROR"))))
                        ))
                ),
                Void.class);

        return resp.aggregations().get("by_namespace").sterms().buckets().array()
                .stream()
                .map(b -> {
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("namespace",  b.key().stringValue());
                    m.put("totalLogs",  b.docCount());
                    m.put("errors",     b.aggregations().get("error_count").filter().docCount());
                    return m;
                })
                .collect(Collectors.toList());
    }

    // ─────────────────────────────────────────────────────────────────────────
    // Private utilities
    // ─────────────────────────────────────────────────────────────────────────

    private Query buildRangeFilter(String from, String to) {
        return Query.of(q -> q.range(r -> {
            r.field("timestamp");
            if (notBlank(from)) r.gte(co.elastic.clients.json.JsonData.of(from));
            if (notBlank(to))   r.lte(co.elastic.clients.json.JsonData.of(to));
            return r;
        }));
    }

    private boolean notBlank(String s) { return s != null && !s.isBlank(); }
}
