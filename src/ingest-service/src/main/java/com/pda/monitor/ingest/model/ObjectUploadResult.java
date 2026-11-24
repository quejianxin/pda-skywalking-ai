package com.pda.monitor.ingest.model;

import com.fasterxml.jackson.annotation.JsonInclude;

/**
 * 对象上传结果（CTR-INGEST-03 响应）。
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record ObjectUploadResult(String objectKey, long objectUploadTime, String checksum) {
}
