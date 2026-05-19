package com.logpod.processor.controller;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.logpod.processor.document.LogDocument;
import com.logpod.processor.service.KafkaConsumerService.LogReceivedEvent;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.event.EventListener;
import org.springframework.http.MediaType;
import org.springframework.scheduling.annotation.Async;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

@Slf4j
@RestController
@RequestMapping("/api/v1/stream")
@CrossOrigin(origins = "*")
public class LogStreamController {

    private final List<SseEmitter> emitters = new CopyOnWriteArrayList<>();
    private final ObjectMapper objectMapper = new ObjectMapper();

    /**
     * Subscribe to the live log stream.
     * Connect from JS: new EventSource('http://localhost:8086/api/v1/stream/logs')
     *
     * The emitter timeout is set to Long.MAX_VALUE so the connection never times out
     * on the server side. The client is responsible for reconnecting on error.
     */
    @GetMapping(value = "/logs", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter subscribe() {
        SseEmitter emitter = new SseEmitter(Long.MAX_VALUE);
        emitters.add(emitter);
        log.info("[SSE] Client connected. Total listeners: {}", emitters.size());

        emitter.onCompletion(() -> {
            emitters.remove(emitter);
            log.info("[SSE] Client disconnected. Total listeners: {}", emitters.size());
        });
        emitter.onTimeout(() -> {
            emitters.remove(emitter);
            log.warn("[SSE] Client timed out");
        });
        emitter.onError(ex -> {
            emitters.remove(emitter);
            log.debug("[SSE] Client error (likely disconnected): {}", ex.getMessage());
        });

        // Send a heartbeat immediately to confirm the connection is alive
        try {
            emitter.send(SseEmitter.event().name("connected").data("ok"));
        } catch (IOException e) {
            emitters.remove(emitter);
        }

        return emitter;
    }

    /**
     * Listens for Spring events published by KafkaConsumerService.
     * @Async ensures this runs off the Kafka consumer thread so it never
     * blocks message consumption even if an SSE client is slow.
     */
    @Async
    @EventListener
    public void onLogReceived(LogReceivedEvent event) {
        broadcast(event.getDocument());
    }

    /**
     * Broadcast a log document to all connected SSE clients.
     * Dead emitters are collected and removed after the loop.
     */
    public void broadcast(LogDocument doc) {
        if (emitters.isEmpty()) return;

        String json;
        try {
            json = objectMapper.writeValueAsString(doc);
        } catch (IOException e) {
            log.error("[SSE] Failed to serialize log document: {}", e.getMessage());
            return;
        }

        List<SseEmitter> dead = new ArrayList<>();
        for (SseEmitter emitter : emitters) {
            try {
                emitter.send(SseEmitter.event()
                        .name("log")
                        .data(json, MediaType.APPLICATION_JSON));
            } catch (IOException | IllegalStateException e) {
                dead.add(emitter);
            }
        }
        if (!dead.isEmpty()) {
            emitters.removeAll(dead);
            log.debug("[SSE] Removed {} dead emitter(s). Active: {}", dead.size(), emitters.size());
        }
    }
}
