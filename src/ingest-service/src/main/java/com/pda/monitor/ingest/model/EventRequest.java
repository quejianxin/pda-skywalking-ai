package com.pda.monitor.ingest.model;

import com.fasterxml.jackson.annotation.JsonInclude;

/**
 * 单条证据事件上报字段（CTR-INGEST-01 events[]）。
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record EventRequest(
        String eventId,
        String nodeId,
        String traceId,
        String spanId,
        String eventType,
        Long occurredAt,
        String status,
        String payloadRef,
        String checksum,
        String sqlTemplate) {
}
