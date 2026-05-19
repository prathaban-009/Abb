package com.logpod.processor.report;

import lombok.Data;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

import java.time.Instant;

/**
 * MongoDB document that stores each generated AI report.
 * Collection: logpod_reports
 */
@Data
@Document(collection = "logpod_reports")
public class ReportDocument {

    @Id
    private String id;

    /** e.g. "1min", "5min", "30min", "manual" */
    private String intervalLabel;

    /** Interval in minutes (1, 2, 3, 5, 10, 30, 60...) — 0 for manual */
    private int intervalMinutes;

    /** ISO-8601 start of the log window this report covers */
    private String windowStart;

    /** ISO-8601 end of the log window this report covers */
    private String windowEnd;

    /** Number of logs analyzed */
    private long logCount;

    /** Error count in this window */
    private long errorCount;

    /** Warn count in this window */
    private long warnCount;

    /** Markdown content of the AI-generated report */
    private String reportMarkdown;

    /** When this report was generated */
    private Instant generatedAt;

    /** Which services were active during this window */
    private java.util.List<String> servicesActive;
}
