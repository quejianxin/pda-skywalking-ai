package com.pda.monitor.ingest.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 接入服务配置。全部可通过 PDA_INGEST_* 环境变量覆盖，默认值均为规格初值。
 */
@ConfigurationProperties(prefix = "pda.ingest")
public record IngestProperties(
        String objectDir,
        String collectorToken,
        String opsToken,
        long retentionMs,
        long cleanupIntervalMs,
        long stuckScanIntervalMs,
        long receivedTimeoutMs,
        long idempotentWaitMs,
        long maxBatchBytes,
        long maxObjectBytes,
        int maxConcurrentBatches,
        long queryTimeoutMs,
        long maxProcessingMs) {

    private static final long DEFAULT_RETENTION_MS = 7L * 24 * 60 * 60 * 1000;
    private static final long DEFAULT_CLEANUP_INTERVAL_MS = 60L * 60 * 1000;
    private static final long DEFAULT_STUCK_SCAN_INTERVAL_MS = 60L * 1000;
    private static final long DEFAULT_RECEIVED_TIMEOUT_MS = 5L * 60 * 1000;
    private static final long DEFAULT_IDEMPOTENT_WAIT_MS = 5L * 1000;
    private static final long DEFAULT_MAX_BATCH_BYTES = 5L * 1024 * 1024;
    private static final long DEFAULT_MAX_OBJECT_BYTES = 200L * 1024 * 1024;
    private static final int DEFAULT_MAX_CONCURRENT_BATCHES = 4;
    private static final long DEFAULT_QUERY_TIMEOUT_MS = 10L * 1000;
    private static final long DEFAULT_MAX_PROCESSING_MS = 30L * 1000;

    public IngestProperties {
        objectDir = objectDir == null || objectDir.isBlank() ? "data/objects" : objectDir;
        collectorToken = collectorToken == null ? "" : collectorToken;
        opsToken = opsToken == null ? "" : opsToken;
        retentionMs = retentionMs > 0 ? retentionMs : DEFAULT_RETENTION_MS;
        cleanupIntervalMs = cleanupIntervalMs > 0 ? cleanupIntervalMs : DEFAULT_CLEANUP_INTERVAL_MS;
        stuckScanIntervalMs = stuckScanIntervalMs > 0 ? stuckScanIntervalMs : DEFAULT_STUCK_SCAN_INTERVAL_MS;
        receivedTimeoutMs = receivedTimeoutMs > 0 ? receivedTimeoutMs : DEFAULT_RECEIVED_TIMEOUT_MS;
        idempotentWaitMs = idempotentWaitMs >= 0 ? idempotentWaitMs : DEFAULT_IDEMPOTENT_WAIT_MS;
        maxBatchBytes = maxBatchBytes > 0 ? maxBatchBytes : DEFAULT_MAX_BATCH_BYTES;
        maxObjectBytes = maxObjectBytes > 0 ? maxObjectBytes : DEFAULT_MAX_OBJECT_BYTES;
        maxConcurrentBatches = maxConcurrentBatches > 0 ? maxConcurrentBatches : DEFAULT_MAX_CONCURRENT_BATCHES;
        queryTimeoutMs = queryTimeoutMs > 0 ? queryTimeoutMs : DEFAULT_QUERY_TIMEOUT_MS;
        maxProcessingMs = maxProcessingMs > 0 ? maxProcessingMs : DEFAULT_MAX_PROCESSING_MS;
    }
}
