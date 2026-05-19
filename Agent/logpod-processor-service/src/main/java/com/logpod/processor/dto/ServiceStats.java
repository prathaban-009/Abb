package com.logpod.processor.dto;

import lombok.Builder;
import lombok.Data;

@Data
@Builder
public class ServiceStats {
    private String service;
    private long errorCount;
}
