package io.pda.probe;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * 独立上报线程（REQ-PROBE-05/09、RULE-PROBE-07、FLOW-PROBE-04）。
 *
 * <p>批量从队列取事件；先上传批次内引用的证据对象（RULE-PROBE-14），再上报批次。
 * 指数退避重试，最多 3 次；400/401/403 不重试；413 按 5 MB 拆批重发一次；
 * PARTIAL 只重试 rejectedEvents；断链期间保留批次文件，恢复后按 eventId 幂等补传。</p>
 */
public final class Reporter implements Runnable {
  private static final long RETRY_BACKOFF_BASE_MS = 1000;
  private static final String RECEIVED_PENDING = "RECEIVED"; // 202 语义：接入侧已收未落库，本地保留待补。

  private final BoundedEventQueue queue;
  private final LossTracker lossTracker;
  private final IngestClient ingestClient;
  private final Path pendingDir;
  private final List<PendingBatch> pendingBatches = new ArrayList<>();

  Reporter(BoundedEventQueue queue, LossTracker lossTracker, String agentDir) {
    this.queue = queue;
    this.lossTracker = lossTracker;
    String ingestUrl = ProbeConfig.ingestUrl();
    this.ingestClient = ingestUrl.isEmpty()
        ? null : new IngestClient(ingestUrl, ProbeConfig.collectorToken());
    this.pendingDir = Path.of(ProbeConfig.dataDir(), "pending");
    try {
      Files.createDirectories(pendingDir);
    } catch (IOException exception) {
      System.err.println("[pda-probe] 本地缓冲目录不可用：" + exception.getMessage());
    }
  }

  /** 对象上传入口（ExportTask 调用）：上传失败按重试分类处理，返回对象键与校验和。 */
  IngestClient.IngestClientResult uploadObject(String objectKey, byte[] payload, long occurredAtMs)
      throws Exception {
    String checksum = ExportTask.sha256(payload);
    if (ingestClient == null) {
      return new IngestClient.IngestClientResult(null, checksum);
    }
    IngestClient.IngestResult result = ingestClient.uploadObject(objectKey, payload, checksum);
    return switch (result.outcome()) {
      case PERSISTED, PARTIAL -> new IngestClient.IngestClientResult(objectKey, checksum);
      case NON_RETRYABLE -> {
        // ERR-PROBE-06/07/08/11：丢弃证据包并计数，不重试、不重建。
        lossTracker.recordLoss(1, occurredAtMs);
        yield null;
      }
      case RETRYABLE -> {
        // ERR-PROBE-09：本地重试至多 3 次（executeWithRetry 已重试，此处已达上限）。
        lossTracker.recordLoss(1, occurredAtMs);
        yield null;
      }
    };
  }

  @Override
  public void run() {
    while (true) {
      try {
        drainQueueIntoBatches();
        flushPendingBatches();
        Thread.sleep(1000);
      } catch (InterruptedException interrupted) {
        Thread.currentThread().interrupt();
        return;
      } catch (Throwable throwable) {
        System.err.println("[pda-probe] 上报线程异常：" + throwable.getMessage());
        try {
          Thread.sleep(2000);
        } catch (InterruptedException e) {
          Thread.currentThread().interrupt();
          return;
        }
      }
    }
  }

  /** 从队列批量取事件并组织成批次文件（断链时落盘缓冲）。 */
  private void drainQueueIntoBatches() throws IOException {
    List<EvidenceEvent> events = queue.drain();
    if (events.isEmpty()) {
      return;
    }
    String batchId = UUID.randomUUID().toString();
    String header = batchHeader(batchId, events);
    String batchJson = header + EvidenceEvent.arrayJson(events) + "}";
    if (batchJson.getBytes(StandardCharsets.UTF_8).length > ProbeConfig.batchMaxBytes()) {
      // 超过 5 MB：拆批（BDD-PROBE-21 前置拆分），各批独立上报。
      for (String chunk : IngestClient.splitBatchByBytes(header, events,
          ProbeConfig.batchMaxBytes())) {
        persistBatch(chunk);
      }
    } else {
      persistBatch(batchJson);
    }
  }

  private String batchHeader(String batchId, List<EvidenceEvent> events) {
    StringBuilder builder = new StringBuilder(128);
    builder.append('{')
        .append("\"batchId\":\"").append(batchId).append("\",")
        .append("\"instanceId\":\"").append(EvidenceEventHelper.escape(ProbeConfig.instanceId()))
        .append("\",");
    long lost = lossTracker.lostCount();
    if (lost > 0) {
      builder.append("\"lostCount\":").append(lost).append(',');
    }
    String coverage = coverageRange(events);
    if (coverage != null) {
      builder.append("\"coverageRange\":\"").append(coverage).append("\",");
    }
    String gaps = lossTracker.gapRangesJson();
    if (gaps != null) {
      builder.append("\"gapRanges\":").append(gaps).append(',');
    }
    builder.append("\"events\":");
    return builder.toString();
  }

  /** 覆盖区间：本批成功采集事件的最小与最大发生时间（FLD-PROBE-11）。 */
  private static String coverageRange(List<EvidenceEvent> events) {
    if (events.isEmpty()) {
      return null;
    }
    long min = Long.MAX_VALUE;
    long max = Long.MIN_VALUE;
    for (EvidenceEvent event : events) {
      min = Math.min(min, event.occurredAt());
      max = Math.max(max, event.occurredAt());
    }
    return Instant.ofEpochMilli(min) + "/" + Instant.ofEpochMilli(max);
  }

  private void persistBatch(String batchJson) throws IOException {
    Path file = pendingDir.resolve(UUID.randomUUID() + ".json");
    Path temp = file.resolveSibling(file.getFileName() + ".tmp");
    Files.writeString(temp, batchJson, StandardCharsets.UTF_8);
    Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
    synchronized (pendingBatches) {
      pendingBatches.add(new PendingBatch(file, 0));
    }
  }

  /** 逐批补传：重试、退避、PARTIAL 失败项重试、413 拆批、超上限丢弃。 */
  private void flushPendingBatches() {
    List<PendingBatch> snapshot;
    synchronized (pendingBatches) {
      snapshot = new ArrayList<>(pendingBatches);
    }
    Iterator<PendingBatch> iterator = snapshot.iterator();
    while (iterator.hasNext()) {
      PendingBatch batch = iterator.next();
      if (ingestClient == null) {
        continue;
      }
      long ageMs = System.currentTimeMillis() - batch.enqueuedAtMs;
      if (ageMs > ProbeConfig.bufferMs() && batch.attemptCount > 0) {
        // 超过缓冲上限：丢弃并计数（RULE-PROBE-07）。
        dropBatch(batch, "超过本地缓冲上限");
        continue;
      }
      try {
        deliverBatch(batch);
      } catch (InterruptedException interrupted) {
        Thread.currentThread().interrupt();
        return;
      } catch (IOException exception) {
        batch.attemptCount++;
        if (batch.attemptCount >= IngestClient.MAX_ATTEMPTS) {
          dropBatch(batch, "重试耗尽：" + exception.getMessage());
        }
      }
    }
    synchronized (pendingBatches) {
      pendingBatches.retainAll(snapshot);
    }
  }

  /** 单批投递（含 PARTIAL 失败项与 413 拆批分支）。 */
  private void deliverBatch(PendingBatch batch) throws IOException, InterruptedException {
    String body = Files.readString(batch.file, StandardCharsets.UTF_8);
    IngestClient.IngestResult result = ingestClient.postBatch(body);
    switch (result.outcome()) {
      case PERSISTED -> removeBatch(batch);
      case PARTIAL -> retryRejectedEvents(batch, result.body());
      case NON_RETRYABLE -> {
        if (result.statusCode() == 413) {
          splitAndResendOnce(batch, body);
        } else {
          // 400/401/403：不重试直接丢弃并计数（ERR-PROBE-01/02/10）。
          dropBatch(batch, "接入侧返回不可重试状态 " + result.statusCode());
        }
      }
      case RETRYABLE -> {
        batch.attemptCount++;
        // 429/503 全局退避已由 IngestClient 处理；此处只累计次数。
      }
    }
  }

  /** PARTIAL：成功项不重发，仅按 rejectedEvents 的 eventId 重试失败项（BDD-PROBE-16）。 */
  private void retryRejectedEvents(PendingBatch batch, String responseBody) throws IOException {
    List<EvidenceEvent> events = parseEvents(Files.readString(batch.file, StandardCharsets.UTF_8));
    List<String> rejectedIds = RejectedEventsExtractor.extract(responseBody);
    if (rejectedIds.isEmpty()) {
      removeBatch(batch);
      return;
    }
    List<EvidenceEvent> rejected = events.stream()
        .filter(event -> rejectedIds.contains(event.eventId()))
        .toList();
    if (rejected.isEmpty()) {
      removeBatch(batch);
      return;
    }
    String batchId = UUID.randomUUID().toString();
    String header = batchHeader(batchId, rejected);
    String retryJson = header + EvidenceEvent.arrayJson(rejected) + "}";
    removeBatch(batch);
    persistBatch(retryJson);
  }

  /** 413：按 5 MB 上限拆批后重发一次（ERR-PROBE-03、BDD-PROBE-21）。 */
  private void splitAndResendOnce(PendingBatch batch, String body) throws IOException {
    String header = body.substring(0, body.lastIndexOf('[') + 1);
    List<EvidenceEvent> events = parseEvents(body);
    removeBatch(batch);
    List<String> chunks = IngestClient.splitBatchByBytes(header, events,
        ProbeConfig.batchMaxBytes());
    for (String chunk : chunks) {
      if (chunk.getBytes(StandardCharsets.UTF_8).length > ProbeConfig.batchMaxBytes()) {
        // 拆批后仍超限（单事件超过上限）：丢弃并计数。
        lossTracker.recordLoss(events.size(), System.currentTimeMillis());
        continue;
      }
      persistBatch(chunk);
    }
  }

  private void dropBatch(PendingBatch batch, String reason) {
    try {
      List<EvidenceEvent> events = parseEvents(Files.readString(batch.file, StandardCharsets.UTF_8));
      if (!events.isEmpty()) {
        long from = events.stream().mapToLong(EvidenceEvent::occurredAt).min().orElse(0);
        long to = events.stream().mapToLong(EvidenceEvent::occurredAt).max().orElse(0);
        lossTracker.recordLoss(events.size(), from, to);
      }
    } catch (IOException exception) {
      lossTracker.recordLoss(1, System.currentTimeMillis());
    }
    removeBatch(batch);
    System.err.println("[pda-probe] 批次丢弃并计数：" + reason);
  }

  private void removeBatch(PendingBatch batch) {
    synchronized (pendingBatches) {
      pendingBatches.remove(batch);
    }
    try {
      Files.deleteIfExists(batch.file);
    } catch (IOException ignored) {
      // 删除失败留待下次覆盖。
    }
  }

  /** 极简 JSON 事件数组解析（仅解析本客户端生成的格式）。 */
  private static List<EvidenceEvent> parseEvents(String batchJson) {
    List<EvidenceEvent> events = new ArrayList<>();
    int arrayStart = batchJson.lastIndexOf("\"events\":");
    if (arrayStart < 0) {
      return events;
    }
    int start = batchJson.indexOf('[', arrayStart);
    int end = batchJson.lastIndexOf(']');
    if (start < 0 || end < 0 || end <= start) {
      return events;
    }
    String array = batchJson.substring(start + 1, end);
    for (String object : splitJsonObjects(array)) {
      Map<String, String> fields = flatJsonObject(object);
      events.add(new EvidenceEvent(
          fields.getOrDefault("eventId", ""),
          fields.getOrDefault("nodeId", ""),
          fields.get("traceId"),
          fields.get("spanId"),
          EvidenceEvent.EventType.valueOf(fields.getOrDefault("eventType", "方法")),
          Long.parseLong(fields.getOrDefault("occurredAt", "0")),
          EvidenceEvent.NodeStatus.valueOf(fields.getOrDefault("status", "RUNNING")),
          fields.get("payloadRef"),
          fields.get("checksum"),
          fields.get("sqlTemplate"),
          fields.get("exportId")));
    }
    return events;
  }

  private static List<String> splitJsonObjects(String array) {
    List<String> objects = new ArrayList<>();
    int depth = 0;
    int objectStart = -1;
    for (int index = 0; index < array.length(); index++) {
      char current = array.charAt(index);
      if (current == '{') {
        if (depth == 0) {
          objectStart = index;
        }
        depth++;
      } else if (current == '}') {
        depth--;
        if (depth == 0 && objectStart >= 0) {
          objects.add(array.substring(objectStart, index + 1));
          objectStart = -1;
        }
      }
    }
    return objects;
  }

  private static Map<String, String> flatJsonObject(String object) {
    Map<String, String> fields = new LinkedHashMap<>();
    int index = 1;
    while (index < object.length() - 1) {
      int keyStart = object.indexOf('"', index);
      if (keyStart < 0) {
        break;
      }
      int keyEnd = object.indexOf('"', keyStart + 1);
      int colon = object.indexOf(':', keyEnd);
      if (keyEnd < 0 || colon < 0) {
        break;
      }
      String key = object.substring(keyStart + 1, keyEnd);
      int valueStart = colon + 1;
      while (valueStart < object.length() && object.charAt(valueStart) == ' ') {
        valueStart++;
      }
      if (object.charAt(valueStart) == '"') {
        int valueEnd = findStringEnd(object, valueStart);
        fields.put(key, object.substring(valueStart + 1, valueEnd));
        index = valueEnd + 1;
      } else {
        int comma = object.indexOf(',', valueStart);
        int brace = object.indexOf('}', valueStart);
        int valueEnd = Math.min(
            comma < 0 ? Integer.MAX_VALUE : comma,
            brace < 0 ? Integer.MAX_VALUE : brace);
        if (valueEnd == Integer.MAX_VALUE) {
          break;
        }
        fields.put(key, object.substring(valueStart, valueEnd).trim());
        index = valueEnd;
      }
    }
    return fields;
  }

  private static int findStringEnd(String text, int openQuote) {
    for (int index = openQuote + 1; index < text.length(); index++) {
      if (text.charAt(index) == '\\') {
        index++;
        continue;
      }
      if (text.charAt(index) == '"') {
        return index;
      }
    }
    return text.length() - 1;
  }

  /** 待上报批次。 */
  private static final class PendingBatch {
    private final Path file;
    private final long enqueuedAtMs = System.currentTimeMillis();
    private int attemptCount;

    PendingBatch(Path file, int attemptCount) {
      this.file = file;
      this.attemptCount = attemptCount;
    }
  }

  /** rejectedEvents 提取（PARTIAL 响应）。 */
  public static final class RejectedEventsExtractor {
    static List<String> extract(String responseBody) {
      List<String> ids = new ArrayList<>();
      if (responseBody == null) {
        return ids;
      }
      int rejectedStart = responseBody.indexOf("\"rejectedEvents\"");
      if (rejectedStart < 0) {
        return ids;
      }
      int arrayStart = responseBody.indexOf('[', rejectedStart);
      int arrayEnd = responseBody.indexOf(']', arrayStart);
      if (arrayStart < 0 || arrayEnd < 0 || arrayEnd <= arrayStart) {
        return ids;
      }
      String array = responseBody.substring(arrayStart + 1, arrayEnd);
      int index = 0;
      while (true) {
        int eventIdIndex = array.indexOf("\"eventId\"", index);
        if (eventIdIndex < 0) {
          break;
        }
        int valueStart = array.indexOf('"', eventIdIndex + "\"eventId\"".length() + 1);
        if (valueStart < 0) {
          break;
        }
        int valueEnd = array.indexOf('"', valueStart + 1);
        if (valueEnd < 0) {
          break;
        }
        ids.add(array.substring(valueStart + 1, valueEnd));
        index = valueEnd;
      }
      return ids;
    }
  }
}
