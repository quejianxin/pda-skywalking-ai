package io.pda.probe;

import java.util.ArrayList;
import java.util.List;

/**
 * 采集运行时：登记表、基线、队列、丢失计数与扫描线程的持有者。
 * 全局单例；业务线程只调用 enqueue（内存操作），扫描/导出/上报线程在独立线程池。
 */
public final class ProbeRuntime {
  private static final ProbeRuntime INSTANCE = new ProbeRuntime();

  private final ActiveNodeTable activeNodes = new ActiveNodeTable();
  private final BaselineStore baselines = new BaselineStore();
  private final LossTracker lossTracker = new LossTracker();
  private final BoundedEventQueue queue = new BoundedEventQueue(ProbeConfig.queueCapacity(), lossTracker);
  private final PinGuard pinGuard = new PinGuard(ProbeConfig.maxPins(), ProbeConfig.pinHoldMs());
  private final ExportCoordinator exportCoordinator = new ExportCoordinator();
  private volatile Reporter reporter;
  private volatile boolean running;
  private Thread scannerThread;

  private ProbeRuntime() {}

  static ProbeRuntime instance() {
    return INSTANCE;
  }

  /** 启动扫描线程与上报线程（插件定义类加载时调用一次）。 */
  public static void start() {
    String agentDir = agentDirectory();
    synchronized (INSTANCE) {
      if (INSTANCE.running) {
        return;
      }
      INSTANCE.running = true;
      INSTANCE.reporter = new Reporter(INSTANCE.queue, INSTANCE.lossTracker, agentDir);
      INSTANCE.scannerThread = new Thread(INSTANCE::scanLoop, "pda-probe-scanner");
      INSTANCE.scannerThread.setDaemon(true);
      INSTANCE.scannerThread.start();
      Thread reporterThread = new Thread(INSTANCE.reporter, "pda-probe-reporter");
      reporterThread.setDaemon(true);
      reporterThread.start();
    }
  }

  /** Agent 安装目录（本地数据目录默认值的定位依据）。 */
  private static String agentDirectory() {
    try {
      return org.apache.skywalking.apm.agent.core.boot.AgentPackagePath.getPath().getAbsolutePath();
    } catch (Throwable ignored) {
      return System.getProperty("user.dir");
    }
  }

  /** 业务线程登记节点：仅内存操作（NFR-PROBE-01、RULE-PROBE-12）。 */
  public static ActiveNodeTable.ActiveNode registerNode(String entryKey, String nodeType) {
    long startedAt = System.currentTimeMillis();
    return instance().activeNodes.register(entryKey, nodeType, startedAt);
  }

  /** 业务线程入队：仅内存操作，满时按优先级淘汰（RULE-PROBE-06）。 */
  static void enqueue(EvidenceEvent event) {
    if (!ProbeConfig.isEnabled()) {
      return;
    }
    instance().queue.offer(event);
  }

  /** 业务线程请求结束：登记终态、基线样本与状态收敛事件（ST-PROBE-02）。 */
  public static void completeNode(
      ActiveNodeTable.ActiveNode node, long endedAtMs, String sqlTemplate) {
    if (node == null || node.hasEnd()) {
      return;
    }
    ProbeRuntime runtime = instance();
    runtime.activeNodes.remove(node);
    long elapsed = endedAtMs - node.startedAtMs();
    runtime.baselines.record(node.entryKey(), node.startedAtMs(), elapsed);
    runtime.enqueue(EvidenceEvent.create(
        node.nodeId(), TraceContextReader.traceId(), TraceContextReader.spanId(),
        EvidenceEvent.EventType.状态收敛, EvidenceEvent.NodeStatus.COMPLETED,
        null, null, sqlTemplate, null).at(endedAtMs));
  }

  static ActiveNodeTable activeNodes() {
    return instance().activeNodes;
  }

  static BaselineStore baselines() {
    return instance().baselines;
  }

  static LossTracker lossTracker() {
    return instance().lossTracker;
  }

  static BoundedEventQueue queue() {
    return instance().queue;
  }

  static PinGuard pinGuard() {
    return instance().pinGuard;
  }

  static ExportCoordinator exportCoordinator() {
    return instance().exportCoordinator;
  }

  static Reporter reporter() {
    return instance().reporter;
  }

  /** 扫描循环：500ms 周期判定阈值并触发导出（RULE-PROBE-02、FLOW-PROBE-02）。 */
  private void scanLoop() {
    while (running) {
      long nextScan = System.currentTimeMillis() + ProbeConfig.scanIntervalMs();
      try {
        if (ProbeConfig.isEnabled()) {
          scanOnce();
        } else {
          // 关闭开关：停止新证据生成（RULE-PROBE-11）；进行中导出由导出线程感知开关中断。
          exportCoordinator.interruptActiveExport();
        }
      } catch (Throwable throwable) {
        // 扫描异常不终止循环，也不影响业务。
        System.err.println("[pda-probe] 扫描周期异常：" + throwable.getMessage());
      }
      long sleep = nextScan - System.currentTimeMillis();
      if (sleep > 0) {
        try {
          Thread.sleep(sleep);
        } catch (InterruptedException interrupted) {
          Thread.currentThread().interrupt();
          return;
        }
      }
    }
  }

  private void scanOnce() {
    long now = System.currentTimeMillis();
    List<ActiveNodeTable.ActiveNode> snapshot = new ArrayList<>(activeNodes().snapshot());
    for (ActiveNodeTable.ActiveNode node : snapshot) {
      if (node.hasEnd() || node.hasTriggered()) {
        continue;
      }
      long elapsed = now - node.startedAtMs();
      if (!exceedsThreshold(node, elapsed, now)) {
        continue;
      }
      // 命中阈值：登记触发事件并调度导出（RULE-PROBE-02/03）。
      enqueue(EvidenceEvent.create(
          node.nodeId(), TraceContextReader.traceId(), TraceContextReader.spanId(),
          EvidenceEvent.EventType.触发, EvidenceEvent.NodeStatus.RUNNING,
          null, null, null, null));
      exportCoordinator.submitExport(node, now);
      // 触发即终止本节点后续扫描判定（避免重复触发同一请求）；
      // "已触发"与"已结束"分离，节点正常结束仍写 COMPLETED 终态。
      node.markTriggered();
    }
    // UNKNOWN_END 收敛（RULE-PROBE-10）：超时无 END 的节点转未知结束并上报。
    for (ActiveNodeTable.ActiveNode node : activeNodes().extractTimedOut(
        ProbeConfig.unknownEndTimeoutMs(), now)) {
      enqueue(EvidenceEvent.create(
          node.nodeId(), TraceContextReader.traceId(), TraceContextReader.spanId(),
          EvidenceEvent.EventType.状态收敛, EvidenceEvent.NodeStatus.UNKNOWN_END,
          null, null, null, null));
    }
  }

  /** 阈值判定（RULE-PROBE-02）：max(基线 P95×系数, 固定阈值)；基线不足只用固定阈值。 */
  private static boolean exceedsThreshold(ActiveNodeTable.ActiveNode node, long elapsed, long now) {
    long fixedThreshold = ProbeConfig.fixedThresholdMs();
    long baseline = baselines().baselineP95(node.entryKey(), now);
    if (baseline > 0) {
      long baselineThreshold = baseline * ProbeConfig.baselineFactor();
      return elapsed >= Math.max(baselineThreshold, fixedThreshold);
    }
    return elapsed >= fixedThreshold;
  }
}
