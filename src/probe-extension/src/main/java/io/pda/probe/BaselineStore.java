package io.pda.probe;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 操作基线（RULE-PROBE-13）：操作键（操作类型+入口标识）最近 24 小时滑动窗口的耗时样本，
 * 样本 ≥100 时 P95 生效；每 5 分钟重算并由调用方落盘。
 */
public final class BaselineStore {
  static final int MIN_SAMPLES = 100;
  static final long WINDOW_MS = 24L * 60 * 60 * 1000;
  private static final double P95_INDEX_FRACTION = 0.95;

  private final Map<String, OperationSamples> samplesByOperationKey = new ConcurrentHashMap<>();

  /** 记录一次完成耗时样本。 */
  void record(String operationKey, long startedAtMs, long elapsedMs) {
    samplesByOperationKey
        .computeIfAbsent(operationKey, key -> new OperationSamples())
        .add(startedAtMs, elapsedMs);
  }

  /** 基线 P95（毫秒）；样本不足返回 -1（RULE-PROBE-13：缺失时只用固定阈值）。 */
  long baselineP95(String operationKey, long nowMs) {
    OperationSamples operation = samplesByOperationKey.get(operationKey);
    if (operation == null) {
      return -1;
    }
    return operation.p95(nowMs);
  }

  /** 基线是否已启用（样本达标）。 */
  boolean isBaselineEnabled(String operationKey, long nowMs) {
    return baselineP95(operationKey, nowMs) >= 0;
  }

  /** 全量落盘快照：operationKey -> {p95, sampleCount, enabled}。 */
  Map<String, long[]> snapshot() {
    long now = System.currentTimeMillis();
    return samplesByOperationKey.entrySet().stream()
        .collect(java.util.stream.Collectors.toUnmodifiableMap(
            Map.Entry::getKey,
            entry -> new long[] {
                Math.max(entry.getValue().p95(now), -1),
                entry.getValue().count(now),
                entry.getValue().p95(now) >= 0 ? 1 : 0}));
  }

  /** 单操作键的 24h 窗口样本。 */
  private static final class OperationSamples {
    private final List<long[]> entries = new ArrayList<>();
    private long lastPruneMs;

    synchronized void add(long startedAtMs, long elapsedMs) {
      entries.add(new long[] {startedAtMs, elapsedMs});
      pruneIfNeeded(startedAtMs);
    }

    synchronized long p95(long nowMs) {
      prune(nowMs);
      if (entries.size() < MIN_SAMPLES) {
        return -1;
      }
      List<Long> sorted = entries.stream().map(e -> e[1]).sorted().toList();
      int index = (int) Math.min(sorted.size() - 1,
          Math.round(P95_INDEX_FRACTION * (sorted.size() - 1)));
      return sorted.get(index);
    }

    synchronized int count(long nowMs) {
      prune(nowMs);
      return entries.size();
    }

    private void pruneIfNeeded(long nowMs) {
      if (nowMs - lastPruneMs >= 60_000) {
        prune(nowMs);
      }
    }

    private void prune(long nowMs) {
      long cutoff = nowMs - WINDOW_MS;
      entries.removeIf(entry -> entry[0] < cutoff);
      lastPruneMs = nowMs;
    }
  }
}
