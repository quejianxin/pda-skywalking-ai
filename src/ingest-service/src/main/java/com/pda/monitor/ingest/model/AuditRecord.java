package com.pda.monitor.ingest.model;

/**
 * 下载审计记录。
 */
public record AuditRecord(
        String auditId,
        String objectKey,
        long downloadTime,
        String downloaderId) {
}
