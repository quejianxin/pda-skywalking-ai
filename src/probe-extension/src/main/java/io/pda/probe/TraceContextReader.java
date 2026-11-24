package io.pda.probe;

/**
 * SkyWalking 公开上下文 API 读取（REQ-PROBE-06、RULE-PROBE-08、SRC-M1-SW）。
 *
 * <p>复用 ContextManager 公开静态方法（getGlobalTraceId/getSegmentId/getSpanId），
 * 与标准链路同源；不可用时写 TRACE_MISSING，不编造值。</p>
 */
final class TraceContextReader {
  private static final String TRACE_MISSING = EvidenceEvent.TRACE_MISSING;
  private static final String NOT_AVAILABLE = "N/A";

  private TraceContextReader() {}

  static String traceId() {
    try {
      if (org.apache.skywalking.apm.agent.core.context.ContextManager.isActive()) {
        String traceId = org.apache.skywalking.apm.agent.core.context.ContextManager.getGlobalTraceId();
        if (traceId != null && !traceId.isBlank() && !NOT_AVAILABLE.equals(traceId)) {
          return traceId;
        }
      }
    } catch (Throwable ignored) {
      // 上下文不可用时返回哨兵。
    }
    return TRACE_MISSING;
  }

  static String spanId() {
    try {
      if (org.apache.skywalking.apm.agent.core.context.ContextManager.isActive()) {
        return org.apache.skywalking.apm.agent.core.context.ContextManager.getSegmentId();
      }
    } catch (Throwable ignored) {
      // 上下文不可用时返回哨兵。
    }
    return TRACE_MISSING;
  }
}
