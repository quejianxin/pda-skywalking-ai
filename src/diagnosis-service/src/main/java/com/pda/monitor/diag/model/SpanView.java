package com.pda.monitor.diag.model;

import java.util.List;
import java.util.Map;

/**
 * SkyWalking OAP 返回的 Span 形态（queryTrace）。
 * 只保留关系图构建所需字段；JSON 反序列化容忍缺失字段。
 *
 * @param tags Span 标签（如 db.statement）；缺失时为空 Map。
 */
public record SpanView(
        String traceId,
        String segmentId,
        int spanId,
        int parentSpanId,
        String serviceCode,
        String serviceInstanceName,
        String endpointName,
        String type,
        String layer,
        String component,
        String peer,
        long startTime,
        long endTime,
        boolean isError,
        Map<String, String> tags) {

    public SpanView {
        tags = tags == null ? Map.of() : Map.copyOf(tags);
    }

    /** 便捷取标签值。 */
    public String tag(String key) {
        return tags.get(key);
    }
}
