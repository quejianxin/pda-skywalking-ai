package com.pda.monitor.ingest.model;

/**
 * EVENT 视图过滤条件。
 */
public record EventQueryFilter(
        String instanceId,
        String traceId,
        String nodeId,
        String batchStatus,
        Long from,
        Long to) {
}
