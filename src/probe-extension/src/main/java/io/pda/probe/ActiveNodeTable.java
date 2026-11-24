package io.pda.probe;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.concurrent.locks.ReentrantLock;

/**
 * 活跃执行节点表（REQ-PROBE-01、RULE-PROBE-01、ST-PROBE-01..04）。
 *
 * <p>节点键（nodeId）由实例、入口标识、节点类型与开始时刻组成；业务线程登记，扫描线程读取，
 * 请求结束时写 COMPLETED 终态并产生基线样本。</p>
 */
public final class ActiveNodeTable {
  private final ReentrantLock lock = new ReentrantLock();
  private final List<ActiveNode> nodes = new ArrayList<>();

  /** 登记新节点；返回节点句柄（业务线程持有，结束时调用 complete）。 */
  public ActiveNode register(String entryKey, String nodeType, long startedAtMs) {
    String nodeId = ProbeConfig.instanceId() + "/" + entryKey + "/" + nodeType + "/" + startedAtMs;
    ActiveNode node = new ActiveNode(nodeId, entryKey, nodeType, startedAtMs);
    lock.lock();
    try {
      nodes.add(node);
    } finally {
      lock.unlock();
    }
    return node;
  }

  /** 活跃节点快照（扫描线程使用）。 */
  List<ActiveNode> snapshot() {
    lock.lock();
    try {
      return List.copyOf(nodes);
    } finally {
      lock.unlock();
    }
  }

  /** 移除已结束节点。 */
  void remove(ActiveNode node) {
    lock.lock();
    try {
      nodes.remove(node);
    } finally {
      lock.unlock();
    }
  }

  /** 扫描时清理：移除超过 UNKNOWN_END 超时上限仍无 END 的节点（RULE-PROBE-10）。 */
  List<ActiveNode> extractTimedOut(long timeoutMs, long nowMs) {
    List<ActiveNode> timedOut = new ArrayList<>();
    lock.lock();
    try {
      Iterator<ActiveNode> iterator = nodes.iterator();
      while (iterator.hasNext()) {
        ActiveNode node = iterator.next();
        if (node.hasEnd()) {
          iterator.remove();
        } else if (nowMs - node.startedAtMs() > timeoutMs) {
          node.markUnknownEnd();
          iterator.remove();
          timedOut.add(node);
        }
      }
    } finally {
      lock.unlock();
    }
    return timedOut;
  }

  int size() {
    lock.lock();
    try {
      return nodes.size();
    } finally {
      lock.unlock();
    }
  }

  /** 活跃节点。业务线程在方法 finally 中 complete。 */
  public static final class ActiveNode {
    private final String nodeId;
    private final String entryKey;
    private final String nodeType;
    private final long startedAtMs;
    private volatile boolean triggered;
    private volatile boolean endSeen;

    public ActiveNode(String nodeId, String entryKey, String nodeType, long startedAtMs) {
      this.nodeId = nodeId;
      this.entryKey = entryKey;
      this.nodeType = nodeType;
      this.startedAtMs = startedAtMs;
    }

    public String nodeId() {
      return nodeId;
    }

    public String entryKey() {
      return entryKey;
    }

    public String nodeType() {
      return nodeType;
    }

    public long startedAtMs() {
      return startedAtMs;
    }

    public boolean hasTriggered() {
      return triggered;
    }

    /** 触发标记：与"已结束"分离，触发后仍可在业务方法 finally 写 COMPLETED 终态。 */
    public void markTriggered() {
      triggered = true;
    }

    public boolean hasEnd() {
      return endSeen;
    }

    public void markUnknownEnd() {
      endSeen = true;
    }
  }
}
