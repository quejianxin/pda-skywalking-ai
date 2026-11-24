package com.pda.monitor.ingest.model;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.util.List;

/**
 * EVENT 视图的批次项：批次字段与嵌套事件列表。
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record EvidenceBatchView(
        String batchId,
        String batchStatus,
        String instanceId,
        long receivedAt,
        String exportId,
        String gap,
        List<EvidenceEventView> events) {

    public EvidenceBatchView {
        events = events == null ? List.of() : List.copyOf(events);
    }
}
