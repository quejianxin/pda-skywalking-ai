package com.pda.monitor.ingest.model;

/**
 * 已落库的事件行。
 */
public record StoredEvent(
        String eventId,
        String batchId,
        String instanceId,
        String nodeId,
        String traceId,
        String spanId,
        String eventType,
        long occurredAt,
        String status,
        String sqlTemplate,
        String payloadRef,
        String checksum,
        long receivedAt,
        int eventSeq) {
}
