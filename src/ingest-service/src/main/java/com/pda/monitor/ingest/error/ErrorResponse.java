package com.pda.monitor.ingest.error;

import com.fasterxml.jackson.annotation.JsonInclude;

/**
 * 统一错误响应。
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record ErrorResponse(String code, String message, Object details) {
}
