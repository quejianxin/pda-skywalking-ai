package io.pda.probe;

import java.util.Iterator;
import java.util.LinkedList;
import java.util.List;

/**
 * pin 保护（RULE-PROBE-03、BDD-PROBE-04、TCOND-PROBE-04）：数量上限（初值 3）与持有时限
 * （初值 15 分钟）；超限拒绝并计数，超时自动释放。
 */
public final class PinGuard {
  private final int maxPins;
  private final long holdMs;
  private final List<Pin> pins = new LinkedList<>();
  private int rejectedCount;

  PinGuard(int maxPins, long holdMs) {
    this.maxPins = maxPins;
    this.holdMs = holdMs;
  }

  /** 尝试申请 pin；成功返回 Pin，失败返回 null 并计数。 */
  synchronized Pin acquire(long nowMs) {
    releaseExpired(nowMs);
    if (pins.size() >= maxPins) {
      rejectedCount++;
      return null;
    }
    Pin pin = new Pin(nowMs + holdMs);
    pins.add(pin);
    return pin;
  }

  /** 释放 pin。 */
  synchronized void release(Pin pin) {
    pins.remove(pin);
  }

  synchronized int rejectedCount() {
    return rejectedCount;
  }

  synchronized int activeCount() {
    releaseExpired(System.currentTimeMillis());
    return pins.size();
  }

  private void releaseExpired(long nowMs) {
    Iterator<Pin> iterator = pins.iterator();
    while (iterator.hasNext()) {
      if (iterator.next().isExpired(nowMs)) {
        iterator.remove();
      }
    }
  }

  /** pin 句柄。 */
  static final class Pin {
    private final long expiresAtMs;

    Pin(long expiresAtMs) {
      this.expiresAtMs = expiresAtMs;
    }

    boolean isExpired(long nowMs) {
      return nowMs >= expiresAtMs;
    }
  }
}
