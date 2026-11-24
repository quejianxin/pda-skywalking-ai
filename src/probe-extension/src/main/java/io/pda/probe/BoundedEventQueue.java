package io.pda.probe;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.PriorityQueue;

/**
 * 有界优先级事件队列（RULE-PROBE-06、BDD-PROBE-05/17）。
 *
 * <p>优先级：故障事件（触发、导出、状态收敛）最高，入口与方法事件其次，SQL 最低。队列满且存在
 * 低优先级（非故障）事件时，淘汰低优先级类中最旧的一个为新事件腾位；全部为故障事件时拒绝新事件
 * 并计入丢失计数与缺口，保留既有故障事件，不阻塞业务线程。</p>
 */
public final class BoundedEventQueue {
  private final int capacity;
  private final LossTracker lossTracker;
  /** 故障事件（优先级 0），永不淘汰。 */
  private final PriorityQueue<QueueEntry> faultHeap;
  /** 非故障事件，堆顶为最低优先级类中最旧的一个，供淘汰。 */
  private final PriorityQueue<QueueEntry> evictableHeap;
  private long sequence;
  private int size;

  BoundedEventQueue(int capacity, LossTracker lossTracker) {
    if (capacity <= 0) {
      throw new IllegalArgumentException("队列容量必须为正");
    }
    this.capacity = capacity;
    this.lossTracker = lossTracker;
    this.faultHeap = new PriorityQueue<>(Comparator.comparingLong(entry -> entry.sequence));
    // 优先级数值大的排前（最可淘汰），同级按 sequence 淘汰最旧。
    this.evictableHeap = new PriorityQueue<>(
        Comparator.comparingInt((QueueEntry entry) -> -entry.event.eventType().priority())
            .thenComparingLong(entry -> entry.sequence));
  }

  /**
   * 尝试入队；队列满时淘汰低优先级类中最旧的一个腾位，无非故障事件可淘汰时拒绝新事件并计数。
   * 返回被淘汰/拒绝的事件数；业务线程调用，永不阻塞。
   */
  synchronized int offer(EvidenceEvent event) {
    QueueEntry entry = new QueueEntry(event, ++sequence);
    if (size < capacity) {
      addToHeap(entry);
      return 0;
    }
    if (evictableHeap.isEmpty()) {
      // 全为故障事件：拒绝新事件，保留既有故障事件（BDD-PROBE-17）。
      lossTracker.recordLoss(1, event.occurredAt());
      return 1;
    }
    // 淘汰低优先级类中最旧的一个（RULE-PROBE-06）。
    QueueEntry evicted = evictableHeap.poll();
    lossTracker.recordLoss(1, evicted.event.occurredAt());
    size--;
    addToHeap(entry);
    return 1;
  }

  /** 取出全部待上报事件，按产生顺序排列，取后清空。 */
  synchronized List<EvidenceEvent> drain() {
    List<QueueEntry> entries = new ArrayList<>(faultHeap);
    entries.addAll(evictableHeap);
    entries.sort(Comparator.comparingLong(entry -> entry.sequence));
    List<EvidenceEvent> events = new ArrayList<>(entries.size());
    for (QueueEntry entry : entries) {
      events.add(entry.event);
    }
    faultHeap.clear();
    evictableHeap.clear();
    size = 0;
    return events;
  }

  synchronized int size() {
    return size;
  }

  private void addToHeap(QueueEntry entry) {
    if (entry.event.eventType().priority() == 0) {
      faultHeap.add(entry);
    } else {
      evictableHeap.add(entry);
    }
    size++;
  }

  private record QueueEntry(EvidenceEvent event, long sequence) {}
}
