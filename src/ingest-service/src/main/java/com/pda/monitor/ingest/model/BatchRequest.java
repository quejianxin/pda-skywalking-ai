package com.pda.monitor.ingest.model;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.util.List;

/**
 * 批次上报请求（CTR-INGEST-01 / MOD-INGEST-BATCH）。
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record BatchRequest(
        String batchId,
        String instanceId,
        String exportId,
        List<EventRequest> events,
        Long lostCount,
        String coverageRange) {

    public List<EventRequest> safeEvents() {
        return events == null ? List.of() : List.copyOf(events);
    }
}
