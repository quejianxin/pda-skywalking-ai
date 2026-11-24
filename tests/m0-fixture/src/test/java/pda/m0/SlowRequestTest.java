package pda.m0;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

final class SlowRequestTest {
  @Test
  @DisplayName("不传延时则立即查询，最大允许延时为 12 秒")
  void delayMs_boundaries_acceptsDefaultAndMaximum() {
    assertEquals(0, SlowRequest.delayMs(null));
    assertEquals(12_000, SlowRequest.delayMs(new String[] {"12000"}));
  }

  @ParameterizedTest
  @ValueSource(strings = {"", "-1", "1.2", "12001", "12345678", "1e3"})
  @DisplayName("拒绝非法和超出上限的延时参数")
  void delayMs_invalidValue_rejectsIt(String value) {
    assertThrows(IllegalArgumentException.class, () -> SlowRequest.delayMs(new String[] {value}));
  }

  @Test
  @DisplayName("拒绝同一个请求传入多个延时")
  void delayMs_duplicateValues_rejectsThem() {
    assertThrows(
        IllegalArgumentException.class, () -> SlowRequest.delayMs(new String[] {"1", "2"}));
  }
}
