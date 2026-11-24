package io.pda.probe;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 批次拆分与 PARTIAL 失败项提取（ERR-PROBE-03、BDD-PROBE-16/21）。 */
class BatchSplitTest {

  private static EvidenceEvent event(String id, String sql) {
    return new EvidenceEvent(id, "node-1", "trace-1", "span-1",
        EvidenceEvent.EventType.SQL, 1763980800000L,
        EvidenceEvent.NodeStatus.RUNNING, null, null, sql, null);
  }

  @Test
  @DisplayName("超限批次按字节上限拆分")
  void splitsBatchByByteLimit() {
    String header = "{\"batchId\":\"b-1\",\"instanceId\":\"i-1\",\"events\":";
    List<EvidenceEvent> events = List.of(
        event("e1", "SELECT 1 FROM pg_sleep(?)"),
        event("e2", "SELECT 1 FROM pg_sleep(?)"),
        event("e3", "SELECT 1 FROM pg_sleep(?)"));
    List<String> chunks = IngestClient.splitBatchByBytes(header, events, 220);
    assertTrue(chunks.size() >= 2, "应拆为多批：" + chunks.size());
    // 每批不超上限。
    for (String chunk : chunks) {
      assertTrue(chunk.length() <= 240, "单批超限：" + chunk.length());
    }
  }

  @Test
  @DisplayName("单事件超限的批次保留为独立块")
  void keepsOversizeEventAsSingleChunk() {
    String header = "{\"batchId\":\"b-1\",\"instanceId\":\"i-1\",\"events\":";
    // 单事件 JSON 超过上限：无法再拆，作为独立块返回由调用方丢弃。
    EvidenceEvent huge = event("e1", "X".repeat(500));
    List<String> chunks = IngestClient.splitBatchByBytes(header, List.of(huge), 100);
    assertEquals(1, chunks.size());
    assertTrue(chunks.get(0).contains("e1"));
  }

  @Test
  @DisplayName("rejectedEvents 提取失败项")
  void extractsRejectedEventIds() {
    String body = "{\"batchId\":\"b-1\",\"batchStatus\":\"PARTIAL\",\"acceptedCount\":1,"
        + "\"rejectedEvents\":[{\"eventId\":\"e-2\",\"reason\":\"校验失败\"}]}";
    List<String> rejected = Reporter.RejectedEventsExtractor.extract(body);
    assertEquals(1, rejected.size());
    assertEquals("e-2", rejected.get(0));
  }

  @Test
  @DisplayName("无 rejectedEvents 时返回空")
  void returnsEmptyWhenNoRejectedEvents() {
    String body = "{\"batchId\":\"b-1\",\"batchStatus\":\"PERSISTED\",\"acceptedCount\":2}";
    assertTrue(Reporter.RejectedEventsExtractor.extract(body).isEmpty());
  }
}
