package com.pda.monitor.ingest.model;

import com.fasterxml.jackson.annotation.JsonInclude;

/**
 * 失败事件项，含事件键与中文原因。
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record RejectedEvent(String eventId, String reason) {
}
