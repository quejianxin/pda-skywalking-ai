package com.pda.monitor.ingest.model;

/**
 * DOWNLOAD_AUDIT 视图项。
 */
public record DownloadAuditView(
        String downloadAuditId,
        String objectKey,
        long downloadTime,
        String downloaderId) {
}
