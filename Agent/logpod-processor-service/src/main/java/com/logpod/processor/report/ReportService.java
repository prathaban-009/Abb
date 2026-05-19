package com.logpod.processor.report;

import com.logpod.processor.ai.AiLogAnalysisService;
import com.logpod.processor.document.LogDocument;
import com.logpod.processor.dto.LogSearchRequest;
import com.logpod.processor.service.LogSearchService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.stream.Collectors;

/**
 * Generates AI-powered reports for a given time window and persists them in MongoDB.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ReportService {

    private final LogSearchService searchService;
    private final AiLogAnalysisService aiService;
    private final ReportRepository reportRepository;

    /**
     * Generate and persist a report for the last N minutes.
     *
     * @param intervalMinutes  e.g. 1, 2, 3, 5, 10, 30, 60
     */
    public ReportDocument generateReport(int intervalMinutes) {
        Instant now = Instant.now();
        Instant windowStart = now.minus(intervalMinutes, ChronoUnit.MINUTES);

        String windowStartStr = windowStart.toString();
        String windowEndStr   = now.toString();
        String intervalLabel  = intervalMinutes + "min";

        log.info("[Report] Generating report for interval={} from={} to={}", intervalLabel, windowStartStr, windowEndStr);

        // 1. Fetch logs from Elasticsearch for this window
        List<LogDocument> logs;
        try {
            LogSearchRequest req = new LogSearchRequest();
            req.setFrom(windowStartStr);
            req.setTo(windowEndStr);
            req.setPage(0);
            req.setSize(200); // fetch up to 200 logs for context
            logs = searchService.search(req).getLogs();
        } catch (IOException e) {
            log.error("[Report] Failed to fetch logs: {}", e.getMessage());
            logs = List.of();
        }

        // 2. Compute stats
        final List<LogDocument> finalLogs = logs;
        long errorCount = finalLogs.stream().filter(l -> "ERROR".equals(l.getLevel())).count();
        long warnCount  = finalLogs.stream().filter(l -> "WARN".equals(l.getLevel())).count();
        List<String> services = finalLogs.stream()
                .map(LogDocument::getService)
                .distinct()
                .collect(Collectors.toList());

        // 3. Generate AI summary
        String reportMarkdown;
        if (logs.isEmpty()) {
            reportMarkdown = "## No logs found for interval: " + intervalLabel + "\n\nSystem appears quiet or no services are sending logs.";
        } else {
            reportMarkdown = aiService.generateReportSummary(logs, intervalLabel);
        }

        // 4. Persist to MongoDB
        ReportDocument doc = new ReportDocument();
        doc.setIntervalLabel(intervalLabel);
        doc.setIntervalMinutes(intervalMinutes);
        doc.setWindowStart(windowStartStr);
        doc.setWindowEnd(windowEndStr);
        doc.setLogCount(logs.size());
        doc.setErrorCount(errorCount);
        doc.setWarnCount(warnCount);
        doc.setReportMarkdown(reportMarkdown);
        doc.setGeneratedAt(now);
        doc.setServicesActive(services);

        ReportDocument saved = reportRepository.save(doc);
        log.info("[Report] Saved report id={} interval={} logs={}", saved.getId(), intervalLabel, logs.size());
        return saved;
    }

    /** Fetch the N most recent reports */
    public List<ReportDocument> getRecentReports(int limit) {
        return reportRepository.findTop10ByOrderByGeneratedAtDesc();
    }

    /** Fetch all reports for a given interval label */
    public List<ReportDocument> getReportsByInterval(String intervalLabel) {
        return reportRepository.findByIntervalLabelOrderByGeneratedAtDesc(intervalLabel);
    }
}
