package pda.m0;

final class SlowRequest {
  private static final int MAX_DELAY_MS = 12_000;

  private SlowRequest() {}

  static int delayMs(String[] values) {
    if (values == null) {
      return 0;
    }
    if (values.length != 1 || !values[0].matches("[0-9]{1,5}")) {
      throw new IllegalArgumentException("delayMs 必须是单个非负整数");
    }
    int delay = Integer.parseInt(values[0]);
    if (delay > MAX_DELAY_MS) {
      throw new IllegalArgumentException("delayMs 不能超过 " + MAX_DELAY_MS);
    }
    return delay;
  }
}
