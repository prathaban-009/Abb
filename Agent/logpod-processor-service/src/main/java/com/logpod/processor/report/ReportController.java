package com.logpod.processor.report;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * REST API for report management.
 *
 * POST  /api/v1/reports/generate?intervalMinutes=5     → generate now
 * POST  /api/v1/reports/schedule?intervalMinutes=5     → start auto-schedule
 * DELETE /api/v1/reports/schedule?intervalMinutes=5    → stop auto-schedule
 * GET   /api/v1/reports/schedules                      → active schedules
 * GET   /api/v1/reports                                → recent 10 reports
 * GET   /api/v1/reports?interval=5min                  → reports by interval
 * GET   /api/v1/reports/{id}                           → single report
 */
@Slf4j
@RestController
@RequestMapping("/api/v1/reports")
@RequiredArgsConstructor
@CrossOrigin(origins = "*")
public class ReportController {

    private final ReportService reportService;
    private final ReportScheduler reportScheduler;
    private final ReportRepository reportRepository;

    /** Generate a one-off report immediately */
    @PostMapping("/generate")
    public ResponseEntity<ReportDocument> generateNow(
            @RequestParam(defaultValue = "5") int intervalMinutes) {
        ReportDocument report = reportService.generateReport(intervalMinutes);
        return ResponseEntity.ok(report);
    }

    /** Start an auto-scheduled report for the given interval */
    @PostMapping("/schedule")
    public ResponseEntity<Map<String, Object>> startSchedule(
            @RequestParam int intervalMinutes) {
        if (!isValidInterval(intervalMinutes)) {
            return ResponseEntity.badRequest().body(
                    Map.of("error", "Invalid interval. Allowed: 1, 2, 3, 5, 10, 30, 60"));
        }
        reportScheduler.startSchedule(intervalMinutes);
        return ResponseEntity.ok(Map.of(
                "status", "scheduled",
                "intervalMinutes", intervalMinutes,
                "message", "Reports will be generated every " + intervalMinutes + " minute(s)"
        ));
    }

    /** Stop an auto-scheduled report */
    @DeleteMapping("/schedule")
    public ResponseEntity<Map<String, Object>> stopSchedule(
            @RequestParam int intervalMinutes) {
        reportScheduler.stopSchedule(intervalMinutes);
        return ResponseEntity.ok(Map.of(
                "status", "stopped",
                "intervalMinutes", intervalMinutes
        ));
    }

    /** Get all currently active schedule intervals */
    @GetMapping("/schedules")
    public ResponseEntity<Set<Integer>> getActiveSchedules() {
        return ResponseEntity.ok(reportScheduler.getActiveSchedules());
    }

    /** Get recent reports (latest 10) or filter by interval */
    @GetMapping
    public ResponseEntity<List<ReportDocument>> getReports(
            @RequestParam(required = false) String interval) {
        if (interval != null) {
            return ResponseEntity.ok(reportService.getReportsByInterval(interval));
        }
        return ResponseEntity.ok(reportService.getRecentReports(10));
    }

    /** Get single report by ID */
    @GetMapping("/{id}")
    public ResponseEntity<ReportDocument> getById(@PathVariable String id) {
        return reportRepository.findById(id)
                .map(ResponseEntity::ok)
                .orElse(ResponseEntity.notFound().build());
    }

    private boolean isValidInterval(int minutes) {
        return Set.of(1, 2, 3, 5, 10, 30, 60).contains(minutes);
    }
}
