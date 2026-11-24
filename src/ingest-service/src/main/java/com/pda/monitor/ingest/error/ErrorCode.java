package com.pda.monitor.ingest.error;

import org.springframework.http.HttpStatus;

/**
 * 对外错误码，取值与规格 6.4 unit:contract.errors 一致。
 */
public enum ErrorCode {

    BAD_BATCH("批次校验失败", HttpStatus.BAD_REQUEST),
    CHECKSUM_MISMATCH("对象校验失败", HttpStatus.BAD_REQUEST),
    SENSITIVE_CONTENT("内含敏感内容", HttpStatus.BAD_REQUEST),
    OBJECT_TOO_LARGE("对象过大", HttpStatus.PAYLOAD_TOO_LARGE),
    BATCH_TOO_LARGE("批次过大", HttpStatus.PAYLOAD_TOO_LARGE),
    OVERLOAD("过载，稍后重试", HttpStatus.TOO_MANY_REQUESTS),
    BAD_QUERY("查询条件无效", HttpStatus.BAD_REQUEST),
    QUERY_TIMEOUT("查询超时", HttpStatus.SERVICE_UNAVAILABLE),
    STORAGE_UNAVAILABLE("接入侧暂不可用", HttpStatus.SERVICE_UNAVAILABLE),
    UNAUTHENTICATED("未认证", HttpStatus.UNAUTHORIZED),
    FORBIDDEN("无权限", HttpStatus.FORBIDDEN),
    OBJECT_EXPIRED("对象不可用", HttpStatus.BAD_REQUEST);

    private final String defaultMessage;
    private final HttpStatus httpStatus;

    ErrorCode(String defaultMessage, HttpStatus httpStatus) {
        this.defaultMessage = defaultMessage;
        this.httpStatus = httpStatus;
    }

    public String defaultMessage() {
        return defaultMessage;
    }

    public HttpStatus httpStatus() {
        return httpStatus;
    }
}
