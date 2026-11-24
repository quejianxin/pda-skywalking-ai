package com.pda.monitor.ingest.service;

import com.pda.monitor.ingest.model.BatchRequest;
import org.springframework.stereotype.Component;

import java.util.regex.Pattern;

/**
 * 批头校验：批次键、实例标识与事件数组的必填与长度。
 */
@Component
public class BatchValidator {

    private static final Pattern UUID_PATTERN = Pattern.compile(
            "^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$");
    private static final int MAX_INSTANCE_ID = 64;
    private static final int MAX_EXPORT_ID = 36;
    private static final int MAX_COVERAGE_RANGE = 255;

    public boolean isValidUuid(String value) {
        return value != null && UUID_PATTERN.matcher(value).matches();
    }

    /**
     * 返回批头失败原因；合法时返回 null。
     */
    public String validateHeader(BatchRequest request) {
        if (!isValidUuid(request.batchId())) {
            return "batchId 缺失或格式非法";
        }
        if (request.instanceId() == null || request.instanceId().isBlank()) {
            return "instanceId 缺失";
        }
        if (request.instanceId().length() > MAX_INSTANCE_ID) {
            return "instanceId 长度超过限制";
        }
        if (request.exportId() != null && request.exportId().length() > MAX_EXPORT_ID) {
            return "exportId 长度超过限制";
        }
        if (request.events() == null || request.events().isEmpty()) {
            return "events 不能为空";
        }
        if (request.lostCount() != null && request.lostCount() < 0) {
            return "lostCount 不能为负数";
        }
        if (request.coverageRange() != null && request.coverageRange().length() > MAX_COVERAGE_RANGE) {
            return "coverageRange 长度超过限制";
        }
        return null;
    }
}
