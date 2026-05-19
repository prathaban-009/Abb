package com.logpod.processor.ai;

import lombok.Data;

/**
 * Request body for the AI chat endpoint.
 */
@Data
public class AiChatRequest {
    /** Natural language question */
    private String question;
    /** Optional: filter logs by service before analysis */
    private String service;
    /** Optional: filter by log level (ERROR / WARN / INFO) */
    private String level;
    /** Optional: ISO-8601 start time for log window */
    private String from;
    /** Optional: ISO-8601 end time for log window */
    private String to;
}
