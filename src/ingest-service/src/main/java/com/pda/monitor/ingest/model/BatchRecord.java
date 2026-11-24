package com.pda.monitor.ingest.model;

/**
 * 批次记录（元数据库行）。
 */
public record BatchRecord(
        String batchId,
        String instanceId,
        String exportId,
        long lostCount,
        String coverageRange,
        String status,
        long acceptedCount,
        long skippedCount,
        long failedCount,
        String rejectedEventsJson,
        String rejectReason,
        long receivedAt,
        Long finishedAt,
        long retainUntil) {
}
