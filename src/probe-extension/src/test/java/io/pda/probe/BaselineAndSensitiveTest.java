package io.pda.probe;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 基线与敏感扫描（RULE-PROBE-13、RULE-PROBE-09）。 */
class BaselineAndSensitiveTest {

  @Test
  @DisplayName("样本不足时基线不生效")
  void baselineInactiveWhenSamplesShort() {
    BaselineStore store = new BaselineStore();
    long now = System.currentTimeMillis();
    for (int index = 0; index < BaselineStore.MIN_SAMPLES - 1; index++) {
      store.record("op-1", now - index, 100);
    }
    assertEquals(-1, store.baselineP95("op-1", now));
    assertFalse(store.isBaselineEnabled("op-1", now));
  }

  @Test
  @DisplayName("样本达标后 P95 生效")
  void baselineActiveWhenSamplesSufficient() {
    BaselineStore store = new BaselineStore();
    long now = System.currentTimeMillis();
    for (int index = 0; index < BaselineStore.MIN_SAMPLES; index++) {
      store.record("op-1", now - index, index + 1);
    }
    long p95 = store.baselineP95("op-1", now);
    assertTrue(p95 >= 90 && p95 <= 100, "P95 应落在样本尾部：" + p95);
    assertTrue(store.isBaselineEnabled("op-1", now));
  }

  @Test
  @DisplayName("窗口外样本不计入")
  void samplesOutsideWindowExcluded() {
    BaselineStore store = new BaselineStore();
    long now = System.currentTimeMillis();
    for (int index = 0; index < BaselineStore.MIN_SAMPLES; index++) {
      store.record("op-1", now - BaselineStore.WINDOW_MS - 1000, 100);
    }
    assertEquals(-1, store.baselineP95("op-1", now));
  }

  @Test
  @DisplayName("证据包命中敏感模式")
  void matchesSensitivePatterns() {
    byte[] withPassword = "some jfr bytes with password=abc inside".getBytes();
    byte[] withToken = "bearer token: xyz".getBytes();
    byte[] withJdbc = "jdbc:postgresql://host/db".getBytes();
    byte[] clean = "plain synthesized jfr recording bytes".getBytes();
    assertTrue(SensitivePatternScanner.matches(withPassword));
    assertTrue(SensitivePatternScanner.matches(withToken));
    assertTrue(SensitivePatternScanner.matches(withJdbc));
    assertFalse(SensitivePatternScanner.matches(clean));
  }

  @Test
  @DisplayName("SQL 模板带字面量被判敏感")
  void flagsLiteralValuesInSql() {
    assertTrue(SensitivePatternScanner.containsLiteralValue("SELECT * FROM t WHERE p = 'secret'"));
    assertFalse(SensitivePatternScanner.containsLiteralValue("SELECT 1 FROM pg_sleep(?)"));
  }
}
