package com.pda.monitor.ingest.model;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.util.List;

/**
 * 批次处理结果（MOD-INGEST-RESULT）。
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record BatchResult(
        String batchId,
        String batchStatus,
        long acceptedCount,
        long skippedCount,
        List<RejectedEvent> rejectedEvents) {

    public BatchResult {
        rejectedEvents = rejectedEvents == null ? List.of() : List.copyOf(rejectedEvents);
    }
}
