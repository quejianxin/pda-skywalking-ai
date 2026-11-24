package io.pda.probe;

import java.util.List;
import java.util.UUID;

/** 证据事件（FLD-PROBE-01..18）。记录类，生成后不可变。 */
public record EvidenceEvent(
    String eventId,
    String nodeId,
    String traceId,
    String spanId,
    EventType eventType,
    long occurredAt,
    NodeStatus status,
    String payloadRef,
    String checksum,
    String sqlTemplate,
    String exportId) {

  /** 事件类型（FLD-PROBE-05），决定队列优先级。 */
  public enum EventType {
    入口, 方法, SQL, 触发, 导出, 状态收敛;

    /** 故障事件（触发、导出、状态收敛）最高，入口与方法其次，SQL 最低（RULE-PROBE-06）。 */
    public int priority() {
      return switch (this) {
        case 触发, 导出, 状态收敛 -> 0;
        case 入口, 方法 -> 1;
        case SQL -> 2;
      };
    }
  }

  /** 节点状态（FLD-PROBE-06）。 */
  public enum NodeStatus {
    RUNNING, COMPLETED, UNKNOWN_END
  }

  /** 上下文缺失哨兵（RULE-PROBE-08）。 */
  public static final String TRACE_MISSING = "TRACE_MISSING";

  /** 生成新的证据事件。 */
  public static EvidenceEvent create(
      String nodeId,
      String traceId,
      String spanId,
      EventType eventType,
      NodeStatus status,
      String payloadRef,
      String checksum,
      String sqlTemplate,
      String exportId) {
    return new EvidenceEvent(
        UUID.randomUUID().toString(),
        nodeId,
        traceId == null || traceId.isBlank() ? TRACE_MISSING : traceId,
        spanId == null || spanId.isBlank() ? TRACE_MISSING : spanId,
        eventType,
        System.currentTimeMillis(),
        status,
        payloadRef,
        checksum,
        sqlTemplate,
        exportId);
  }

  /** 以另一发生时间复制本事件（状态收敛更新行复用原事件标识语义之外的新事件）。 */
  public EvidenceEvent at(long occurredAtMs) {
    return new EvidenceEvent(
        eventId, nodeId, traceId, spanId, eventType, occurredAtMs, status,
        payloadRef, checksum, sqlTemplate, exportId);
  }

  /** 该事件是否引用了证据对象。 */
  public boolean hasPayload() {
    return payloadRef != null && !payloadRef.isEmpty();
  }

  /** 序列化为上报 JSON（MOD-PROBE-REQ events[]）。 */
  public String toJson() {
    StringBuilder builder = new StringBuilder(256);
    builder.append('{')
        .append("\"eventId\":\"").append(eventId).append("\",")
        .append("\"nodeId\":\"").append(escape(nodeId)).append("\",")
        .append("\"traceId\":\"").append(escape(traceId)).append("\",")
        .append("\"spanId\":\"").append(escape(spanId)).append("\",")
        .append("\"eventType\":\"").append(eventType.name()).append("\",")
        .append("\"occurredAt\":").append(occurredAt).append(',')
        .append("\"status\":\"").append(status.name()).append('"');
    if (hasPayload()) {
      builder.append(",\"payloadRef\":\"").append(escape(payloadRef)).append('"');
      builder.append(",\"checksum\":\"").append(escape(checksum)).append('"');
    }
    if (sqlTemplate != null && !sqlTemplate.isEmpty()) {
      builder.append(",\"sqlTemplate\":\"").append(escape(sqlTemplate)).append('"');
    }
    if (exportId != null && !exportId.isEmpty()) {
      builder.append(",\"exportId\":\"").append(escape(exportId)).append('"');
    }
    return builder.append('}').toString();
  }

  private static String escape(String value) {
    StringBuilder builder = new StringBuilder(value.length() + 8);
    for (int index = 0; index < value.length(); index++) {
      char current = value.charAt(index);
      String replacement = switch (current) {
        case '"' -> "\\\"";
        case '\\' -> "\\\\";
        case '\n' -> "\\n";
        case '\r' -> "\\r";
        case '\t' -> "\\t";
        default -> null;
      };
      if (replacement != null) {
        builder.append(replacement);
      } else if (current < 0x20) {
        builder.append(String.format("\\u%04x", (int) current));
      } else {
        builder.append(current);
      }
    }
    return builder.toString();
  }

  /** 列表辅助：把事件列表渲染为 JSON 数组内容。 */
  public static String arrayJson(List<EvidenceEvent> events) {
    StringBuilder builder = new StringBuilder(256 * Math.max(1, events.size()));
    builder.append('[');
    for (int index = 0; index < events.size(); index++) {
      if (index > 0) {
        builder.append(',');
      }
      builder.append(events.get(index).toJson());
    }
    return builder.append(']').toString();
  }
}
