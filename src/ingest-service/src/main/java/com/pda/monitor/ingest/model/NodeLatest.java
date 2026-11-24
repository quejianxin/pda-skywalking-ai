package com.pda.monitor.ingest.model;

/**
 * 节点最新状态。
 */
public record NodeLatest(
        String nodeId,
        String instanceId,
        String status,
        long occurredAt,
        long updatedAt) {
}
