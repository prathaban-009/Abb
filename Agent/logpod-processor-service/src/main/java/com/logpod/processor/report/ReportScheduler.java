package com.logpod.processor.report;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

/**
 * Manages scheduled report generation.
 * Users can configure intervals from the dashboard.
 * Supported intervals: 1, 2, 3, 5, 10, 30, 60 minutes.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ReportScheduler {

    private final ReportService reportService;

    /** Active scheduled tasks: intervalMinutes -> future */
    private final Map<Integer, ScheduledFuture<?>> activeTasks = new ConcurrentHashMap<>();

    private final ScheduledExecutorService scheduler = Executors.newScheduledThreadPool(4);

    /**
     * Start a scheduled report at the given interval.
     * If a task for this interval already exists, it is replaced.
     */
    public void startSchedule(int intervalMinutes) {
        if (activeTasks.containsKey(intervalMinutes)) {
            log.info("[Scheduler] Interval {}min already active — skipping", intervalMinutes);
            return;
        }
        ScheduledFuture<?> future = scheduler.scheduleAtFixedRate(
                () -> {
                    try {
                        reportService.generateReport(intervalMinutes);
                    } catch (Exception e) {
                        log.error("[Scheduler] Report generation failed for {}min: {}", intervalMinutes, e.getMessage());
                    }
                },
                intervalMinutes,  // initial delay = 1 interval
                intervalMinutes,
                TimeUnit.MINUTES
        );
        activeTasks.put(intervalMinutes, future);
        log.info("[Scheduler] Started scheduled report every {}min", intervalMinutes);
    }

    /**
     * Stop the scheduled report for the given interval.
     */
    public void stopSchedule(int intervalMinutes) {
        ScheduledFuture<?> future = activeTasks.remove(intervalMinutes);
        if (future != null) {
            future.cancel(false);
            log.info("[Scheduler] Stopped scheduled report for {}min", intervalMinutes);
        }
    }

    /**
     * Get all currently active schedules.
     */
    public java.util.Set<Integer> getActiveSchedules() {
        return activeTasks.keySet();
    }
}
