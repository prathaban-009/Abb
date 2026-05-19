package com.logpod.processor.dto;

import com.logpod.processor.document.LogDocument;
import lombok.Builder;
import lombok.Data;

import java.util.List;

@Data
@Builder
public class LogSearchResponse {
    private List<LogDocument> logs;
    private long total;
    private int page;
    private int size;
}
