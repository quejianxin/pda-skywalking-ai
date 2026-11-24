package com.pda.monitor.ingest.model;

/**
 * 接入五项累计计数（MOD-INGEST-STATS）。
 */
public record StatsResponse(
        long receivedBatchCount,
        long receivedEventCount,
        long failedEventCount,
        long rejectedBatchCount,
        long cleanedObjectCount) {
}
