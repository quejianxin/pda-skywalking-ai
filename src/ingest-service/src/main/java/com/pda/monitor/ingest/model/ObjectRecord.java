package com.pda.monitor.ingest.model;

/**
 * 证据包对象记录（元数据）。
 */
public record ObjectRecord(
        String objectKey,
        String checksum,
        long sizeBytes,
        long uploadedAt,
        Long deletedAt,
        String deleteReason) {
}
