package com.pda.monitor.ingest.service;

import com.pda.monitor.ingest.error.ApiException;
import com.pda.monitor.ingest.error.ErrorCode;

import java.util.Set;

/**
 * 查询参数公共校验。
 */
public final class QueryRules {

    private static final Set<String> BATCH_STATUSES =
            Set.of("RECEIVED", "PERSISTED", "PARTIAL", "REJECTED", "EXPIRED");

    private QueryRules() {
    }

    public static void validateStatus(String batchStatus) {
        if (batchStatus != null && !batchStatus.isBlank() && !BATCH_STATUSES.contains(batchStatus)) {
            throw new ApiException(ErrorCode.BAD_QUERY, "batchStatus 枚举非法");
        }
    }

    public static void validateRange(Long from, Long to) {
        if (from != null && to != null && from > to) {
            throw new ApiException(ErrorCode.BAD_QUERY, "起始时间不能晚于截止时间");
        }
    }
}
