package io.pda.probe;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.Stream;
import jdk.jfr.Recording;

/**
 * JFR 录制与证据包导出（RULE-PROBE-04、RULE-PROBE-14、FLOW-PROBE-03）。
 *
 * <p>常驻录制（maxAge/maxSize 滚动窗口），触发时刻 dump 一次，60 秒后同一证据包再 dump 一次；
 * 两个 dump 合并上传为同一对象（exportId 归并）。JDK 8 不加载本插件（规格 Q-PROBE-01）；
 * 磁盘不可写时标注 JFR_UNAVAILABLE 并计数，不阻塞业务。</p>
 */
public final class ExportTask implements Runnable {
  static final String JFR_UNAVAILABLE = "JFR_UNAVAILABLE";
  static final String JFR_UNSUPPORTED = "JFR_UNSUPPORTED";

  private final ActiveNodeTable.ActiveNode node;
  private final long triggeredAtMs;
  private final AtomicBoolean exportingFlag;
  private final UUID exportId = UUID.randomUUID();
  private volatile boolean interruptedForShutdown;

  ExportTask(ActiveNodeTable.ActiveNode node, long triggeredAtMs, AtomicBoolean exportingFlag) {
    this.node = node;
    this.triggeredAtMs = triggeredAtMs;
    this.exportingFlag = exportingFlag;
  }

  void interruptForShutdown() {
    interruptedForShutdown = true;
  }

  @Override
  public void run() {
    try {
      doExport();
    } catch (Throwable throwable) {
      System.err.println("[pda-probe] 导出失败并计数：nodeId=" + node.nodeId()
          + "，原因=" + throwable.getMessage());
      ProbeRuntime.lossTracker().recordLoss(1, triggeredAtMs);
    } finally {
      exportingFlag.set(false);
    }
  }

  private void doExport() throws Exception {
    if (!ProbeConfig.isEnabled()) {
      return;
    }
    // 校验 jdk.jfr 可用（JDK 11+ 标准库；JDK 8 由宿主不加载插件保证）。
    Path repositoryDir = jfrRepository();
    String jfrNote;
    try {
      Files.createDirectories(repositoryDir);
      jfrNote = null;
    } catch (IOException exception) {
      jfrNote = JFR_UNAVAILABLE;
    }
    String sqlTemplate = null;
    if ("SQL".equals(node.nodeType())) {
      sqlTemplate = ProbeConfig.sqlTemplateFor(node.entryKey());
    }
    if (jfrNote != null) {
      // 磁盘不可写：JFR 不启动并计数，事件标注 JFR_UNAVAILABLE，其他采集继续。
      ProbeRuntime.enqueue(noteEvent(jfrNote, sqlTemplate));
      return;
    }
    Recording recording = startRecording();
    try {
      // 触发时刻 dump（覆盖触发前窗口）。
      Path firstDump = dumpPath("first");
      recording.dump(firstDump);
      // 触发后 60 秒在同一证据包内再 dump 一次（覆盖触发后窗口）。
      if (!awaitSecondDump()) {
        ProbeRuntime.enqueue(noteEvent(JFR_UNAVAILABLE, sqlTemplate));
        return;
      }
      Path secondDump = dumpPath("second");
      recording.dump(secondDump);
      List<Path> dumps = new ArrayList<>();
      dumps.add(firstDump);
      dumps.add(secondDump);
      exportPackage(dumps, sqlTemplate);
    } finally {
      recording.close();
      cleanupDumpFiles();
    }
  }

  /** 证据包导出与上传（RULE-PROBE-14）：先上传对象取得对象键，再入队证据事件。 */
  private void exportPackage(List<Path> dumps, String sqlTemplate) throws Exception {
    String objectKey = ProbeConfig.instanceId() + "/" + dateDir() + "/" + exportId + "/evidence.jfr";
    // 合并两个 dump 为一个包文件后脱敏扫描。
    Path merged = mergedPackagePath();
    JfrPackageWriter.merge(dumps, merged);
    byte[] payload = Files.readAllBytes(merged);
    if (payload.length > ProbeConfig.objectMaxBytes()) {
      // ERR-PROBE-07：超过 200 MB 丢弃并计数，不重试、不重建。
      ProbeRuntime.lossTracker().recordLoss(1, triggeredAtMs);
      ProbeRuntime.enqueue(noteEvent("OBJECT_TOO_LARGE", sqlTemplate));
      return;
    }
    if (SensitivePatternScanner.matches(payload)) {
      // RULE-PROBE-09：命中敏感模式拒绝上传并计数。
      ProbeRuntime.lossTracker().recordLoss(1, triggeredAtMs);
      ProbeRuntime.enqueue(noteEvent("SENSITIVE_REJECTED", sqlTemplate));
      return;
    }
    IngestClient.IngestClientResult upload = null;
    if (!ProbeConfig.ingestUrl().isEmpty()) {
      upload = ProbeRuntime.reporter().uploadObject(objectKey, payload, triggeredAtMs);
    }
    String payloadRef = upload != null ? upload.objectKey() : null;
    String checksum = upload != null ? upload.checksum() : sha256(payload);
    ProbeRuntime.enqueue(EvidenceEvent.create(
        node.nodeId(), TraceContextReader.traceId(), TraceContextReader.spanId(),
        EvidenceEvent.EventType.导出, EvidenceEvent.NodeStatus.RUNNING,
        payloadRef, checksum, sqlTemplate, exportId.toString()));
  }

  /** 二次导出等待（60 秒）；关闭开关时中断并标注缺口。 */
  private boolean awaitSecondDump() throws InterruptedException {
    long deadline = System.currentTimeMillis() + ProbeConfig.secondDumpDelayMs();
    while (System.currentTimeMillis() < deadline) {
      if (interruptedForShutdown || !ProbeConfig.isEnabled()) {
        // RULE-PROBE-11：进行中导出中断，标注缺口。
        ProbeRuntime.lossTracker().recordLoss(1, triggeredAtMs);
        return false;
      }
      Thread.sleep(500);
    }
    return true;
  }

  private Recording startRecording() throws Exception {
    Recording recording = new Recording();
    recording.setToDisk(true);
    recording.setMaxAge(java.time.Duration.ofMillis(ProbeConfig.jfrMaxAgeMs()));
    recording.setMaxSize(ProbeConfig.jfrMaxSizeBytes() / (1024 * 1024));
    recording.setDestination(jfrRepository().resolve("recording-" + exportId));
    recording.start();
    return recording;
  }

  private void cleanupDumpFiles() {
    try (Stream<Path> files = Files.list(jfrRepository())) {
      files.filter(path -> path.getFileName().toString().contains(exportId.toString()))
          .sorted(Comparator.naturalOrder())
          .forEach(path -> {
            try {
              Files.deleteIfExists(path);
            } catch (IOException ignored) {
              // 清理失败留给下次导出覆盖。
            }
          });
    } catch (IOException ignored) {
      // 目录不可读时跳过清理。
    }
  }

  private EvidenceEvent noteEvent(String note, String sqlTemplate) {
    return EvidenceEvent.create(
        node.nodeId(), TraceContextReader.traceId(), TraceContextReader.spanId(),
        EvidenceEvent.EventType.导出, EvidenceEvent.NodeStatus.RUNNING,
        null, null, sqlTemplate == null ? note : sqlTemplate + "|" + note,
        exportId.toString());
  }

  private Path jfrRepository() throws IOException {
    return Path.of(ProbeConfig.dataDir(), "jfr");
  }

  private Path dumpPath(String phase) throws IOException {
    return jfrRepository().resolve(exportId + "-" + phase + ".jfr");
  }

  private Path mergedPackagePath() throws IOException {
    return jfrRepository().resolve(exportId + "-merged.jfr");
  }

  private static String dateDir() {
    return java.time.LocalDate.now().toString().replace("-", "");
  }

  static String sha256(byte[] payload) {
    try {
      var digest = java.security.MessageDigest.getInstance("SHA-256");
      byte[] hash = digest.digest(payload);
      StringBuilder builder = new StringBuilder(hash.length * 2);
      for (byte item : hash) {
        builder.append(String.format("%02x", item));
      }
      return builder.toString();
    } catch (java.security.NoSuchAlgorithmException exception) {
      throw new IllegalStateException("SHA-256 不可用", exception);
    }
  }
}
