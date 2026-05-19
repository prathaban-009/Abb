package com.logpod.ingestion.service;

import com.logpod.ingestion.model.LogPayload;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.support.SendResult;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.concurrent.CompletableFuture;

@Slf4j
@Service
@RequiredArgsConstructor
public class KafkaProducerService {

    private static final String LOGS_TOPIC = "logs-topic";
    private final KafkaTemplate<String, Object> kafkaTemplate;
    
    // Simple deduplication cache for ERROR logs (hash -> timestamp)
    private final java.util.concurrent.ConcurrentHashMap<Integer, Long> recentErrors = new java.util.concurrent.ConcurrentHashMap<>();
    private static final long DEDUPLICATION_WINDOW_MS = 60000; // 60 seconds

    public void sendLog(LogPayload payload) {
        payload.normalize();

        // Deduplication processing to handle duplicate errors
        if ("ERROR".equalsIgnoreCase(payload.getLevel()) && payload.getMessage() != null) {
            int hash = java.util.Objects.hash(payload.getService(), payload.getMessage());
            long now = System.currentTimeMillis();
            Long lastSeen = recentErrors.get(hash);
            
            if (lastSeen != null && (now - lastSeen) < DEDUPLICATION_WINDOW_MS) {
                log.debug("[Deduplication] Dropped duplicate error from service='{}'", payload.getService());
                return; // Skip sending this duplicate
            }
            recentErrors.put(hash, now);
            
            // Basic cleanup to prevent memory leak if many unique errors occur
            if (recentErrors.size() > 5000) {
                recentErrors.entrySet().removeIf(entry -> (now - entry.getValue()) > DEDUPLICATION_WINDOW_MS);
            }
        }

        CompletableFuture<SendResult<String, Object>> future =
                kafkaTemplate.send(LOGS_TOPIC, payload.getService(), payload);
        future.whenComplete((result, ex) -> {
            if (ex != null) {
                log.error("[Kafka] Failed to send log from service='{}': {}", payload.getService(), ex.getMessage());
            } else {
                log.debug("[Kafka] Log sent  service='{}' offset={}", payload.getService(),
                        result.getRecordMetadata().offset());
            }
        });
    }

    public void sendBatch(List<LogPayload> payloads) {
        payloads.forEach(this::sendLog);
        log.info("[Kafka] Batch of {} logs sent to topic '{}'", payloads.size(), LOGS_TOPIC);
    }
}
