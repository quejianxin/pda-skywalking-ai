package io.pda.probe;

import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 导出协调（RULE-PROBE-05、BDD-PROBE-14）：每个采集实例内同时导出数不超过 1，
 * 其余拒绝并计数；JFR 导出在独立线程执行，不占业务线程。
 */
public final class ExportCoordinator {
  private final AtomicBoolean exporting = new AtomicBoolean(false);
  private final AtomicInteger rejectedCount = new AtomicInteger();
  private volatile ExportTask activeExport;

  /** 提交导出任务；已有导出进行中时拒绝并计数，返回 false。 */
  boolean submitExport(ActiveNodeTable.ActiveNode node, long triggeredAtMs) {
    if (!exporting.compareAndSet(false, true)) {
      rejectedCount.incrementAndGet();
      return false;
    }
    ExportTask task = new ExportTask(node, triggeredAtMs, exporting);
    activeExport = task;
    Thread exportThread = new Thread(task, "pda-probe-export");
    exportThread.setDaemon(true);
    exportThread.start();
    return true;
  }

  /** 关闭开关时中断进行中导出（RULE-PROBE-11），证据包标注缺口。 */
  void interruptActiveExport() {
    ExportTask task = activeExport;
    if (task != null) {
      task.interruptForShutdown();
    }
  }

  int rejectedCount() {
    return rejectedCount.get();
  }

  boolean isExporting() {
    return exporting.get();
  }

  ExportTask activeExport() {
    return activeExport;
  }
}
