package com.pda.monitor.ingest.model;

import com.fasterxml.jackson.annotation.JsonInclude;

/**
 * EVENT 视图中的事件项。
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record EvidenceEventView(
        String eventId,
        String nodeId,
        String traceId,
        String spanId,
        String eventType,
        long occurredAt,
        String status,
        String sqlTemplate,
        String payloadRef,
        String checksum) {
}
