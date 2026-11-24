package io.pda.probe;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.concurrent.locks.ReentrantLock;

/** 证据丢失计数与缺口区间（FLD-PROBE-10/18，RULE-PROBE-06/07、FRULE-PROBE-03、LINK-PROBE-02）。 */
public final class LossTracker {
  private static final long MAX_TRACKED_RANGES = 256;
  /** 相邻缺口间隔不超过该值时合并为同一区间，避免碎片化区间。 */
  private static final long GAP_MERGE_THRESHOLD_MS = 1000;

  private final ReentrantLock lock = new ReentrantLock();
  private long lostCount;
  private final List<long[]> gapRanges = new ArrayList<>();

  /** 记录一次丢弃：事件数与发生时段 [fromMs, toMs]。 */
  public void recordLoss(int eventCount, long fromMs, long toMs) {
    if (eventCount <= 0) {
      return;
    }
    lock.lock();
    try {
      lostCount += eventCount;
      appendGap(fromMs, toMs);
    } finally {
      lock.unlock();
    }
  }

  /** 记录一次丢弃：单一时点。 */
  public void recordLoss(int eventCount, long occurredAtMs) {
    recordLoss(eventCount, occurredAtMs, occurredAtMs);
  }

  /** 累计丢失事件数（单调递增，不重置）。 */
  public long lostCount() {
    lock.lock();
    try {
      return lostCount;
    } finally {
      lock.unlock();
    }
  }

  /** 缺口区间快照，ISO 8601 毫秒时间戳区间数组。 */
  public List<long[]> gapSnapshot() {
    lock.lock();
    try {
      List<long[]> copy = new ArrayList<>(gapRanges.size());
      for (long[] range : gapRanges) {
        copy.add(new long[] {range[0], range[1]});
      }
      return List.copyOf(copy);
    } finally {
      lock.unlock();
    }
  }

  /** 渲染为上报 JSON 的 gapRanges 值；无缺口时返回 null（空值省略）。 */
  public String gapRangesJson() {
    List<long[]> snapshot = gapSnapshot();
    if (snapshot.isEmpty()) {
      return null;
    }
    StringBuilder builder = new StringBuilder(snapshot.size() * 40);
    builder.append('[');
    for (int index = 0; index < snapshot.size(); index++) {
      if (index > 0) {
        builder.append(',');
      }
      long[] range = snapshot.get(index);
      builder.append('"').append(iso(range[0])).append('/').append(iso(range[1])).append('"');
    }
    return builder.append(']').toString();
  }

  private void appendGap(long fromMs, long toMs) {
    long start = Math.min(fromMs, toMs);
    long end = Math.max(fromMs, toMs);
    for (Iterator<long[]> iterator = gapRanges.listIterator(); iterator.hasNext(); ) {
      long[] range = iterator.next();
      if (start <= range[1] + GAP_MERGE_THRESHOLD_MS && end >= range[0] - GAP_MERGE_THRESHOLD_MS) {
        iterator.remove();
        start = Math.min(start, range[0]);
        end = Math.max(end, range[1]);
      }
    }
    gapRanges.add(new long[] {start, end});
    // 追踪上限保护：超出后归并为一个覆盖已记录范围的大区间，避免无限增长。
    while (gapRanges.size() > MAX_TRACKED_RANGES) {
      long[] widest = gapRanges.remove(0);
      gapRanges.clear();
      gapRanges.add(widest);
    }
  }

  private static String iso(long epochMs) {
    return java.time.Instant.ofEpochMilli(epochMs).toString();
  }
}
