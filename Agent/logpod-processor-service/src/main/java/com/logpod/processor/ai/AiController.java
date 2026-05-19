package com.logpod.processor.ai;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

/**
 * REST endpoint for AI-powered log analysis chat.
 *
 * POST /api/v1/ai/chat
 *   { "question": "Why is payment-service throwing errors?", "service": "payment-service" }
 */
@Slf4j
@RestController
@RequestMapping("/api/v1/ai")
@RequiredArgsConstructor
@CrossOrigin(origins = "*")
public class AiController {

    private final AiLogAnalysisService aiService;

    /**
     * Natural language Q&A over your logs.
     */
    @PostMapping("/chat")
    public ResponseEntity<Map<String, String>> chat(@RequestBody AiChatRequest req) {
        log.info("[AI Chat] Question: '{}'", req.getQuestion());
        String answer = aiService.answerQuestion(
                req.getQuestion(),
                req.getService(),
                req.getLevel(),
                req.getFrom(),
                req.getTo()
        );
        return ResponseEntity.ok(Map.of("answer", answer));
    }

    /**
     * Health check for the AI integration.
     */
    @GetMapping("/health")
    public ResponseEntity<Map<String, String>> health() {
        return ResponseEntity.ok(Map.of("status", "UP", "service", "logpod-ai"));
    }
}
