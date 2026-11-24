package io.pda.probe;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 有界优先级队列与丢失计数（RULE-PROBE-06、BDD-PROBE-05/17、TCOND-PROBE-05/16）。 */
class BoundedEventQueueTest {

  private static EvidenceEvent event(EvidenceEvent.EventType type, long occurredAt) {
    return new EvidenceEvent("e-" + occurredAt + type, "node-1",
        "trace-1", "span-1", type, occurredAt,
        EvidenceEvent.NodeStatus.RUNNING, null, null, null, null);
  }

  @Test
  @DisplayName("队列满时先淘汰最低优先级事件")
  void evictsLowestPriorityWhenFull() {
    LossTracker loss = new LossTracker();
    BoundedEventQueue queue = new BoundedEventQueue(3, loss);
    queue.offer(event(EvidenceEvent.EventType.SQL, 100));
    queue.offer(event(EvidenceEvent.EventType.SQL, 200));
    queue.offer(event(EvidenceEvent.EventType.SQL, 300));
    // 第四个 SQL 事件：堆顶为最旧 SQL，被淘汰。
    queue.offer(event(EvidenceEvent.EventType.SQL, 400));
    assertEquals(1, loss.lostCount());
    assertEquals(3, queue.size());
    // 故障事件到达：淘汰最旧 SQL（优先级 2），保留故障事件。
    queue.offer(event(EvidenceEvent.EventType.触发, 500));
    List<EvidenceEvent> drained = queue.drain();
    assertEquals(3, drained.size());
    assertTrue(drained.stream().anyMatch(e -> e.eventType() == EvidenceEvent.EventType.触发));
    assertEquals(2, loss.lostCount());
  }

  @Test
  @DisplayName("全为故障事件时新事件被拒绝且故障事件保留")
  void rejectsNewEventWhenAllHighPriority() {
    LossTracker loss = new LossTracker();
    BoundedEventQueue queue = new BoundedEventQueue(2, loss);
    queue.offer(event(EvidenceEvent.EventType.触发, 100));
    queue.offer(event(EvidenceEvent.EventType.导出, 200));
    long before = loss.lostCount();
    queue.offer(event(EvidenceEvent.EventType.状态收敛, 300));
    assertEquals(before + 1, loss.lostCount());
    List<EvidenceEvent> drained = queue.drain();
    // 新事件被拒绝：队列仍是既有两个故障事件。
    assertEquals(2, drained.size());
    assertTrue(drained.stream().noneMatch(e -> e.eventType() == EvidenceEvent.EventType.状态收敛));
  }

  @Test
  @DisplayName("同级事件淘汰最旧的")
  void evictsOldestWithinSamePriority() {
    LossTracker loss = new LossTracker();
    BoundedEventQueue queue = new BoundedEventQueue(1, loss);
    queue.offer(event(EvidenceEvent.EventType.入口, 100));
    queue.offer(event(EvidenceEvent.EventType.入口, 200));
    assertEquals(1, loss.lostCount());
    List<EvidenceEvent> drained = queue.drain();
    assertEquals(200, drained.get(0).occurredAt());
  }

  @Test
  @DisplayName("缺口区间合并与单调计数")
  void mergesGapRangesAndCountsMonotonically() {
    LossTracker loss = new LossTracker();
    loss.recordLoss(2, 1000);
    loss.recordLoss(1, 1500);
    loss.recordLoss(3, 5000, 6000);
    assertEquals(6, loss.lostCount());
    List<long[]> gaps = loss.gapSnapshot();
    // [1000,1000] 与 [1500,1500] 相邻合并为一个区间；[5000,6000] 独立。
    assertEquals(2, gaps.size());
    assertTrue(loss.gapRangesJson().contains("/"));
  }
}
