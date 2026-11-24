package io.pda.probe;

/**
 * 采集扩展配置（可调初值，规格 0.5/0.6 与 RULE-PROBE-01..14）。
 * 全部来自环境变量或 Agent 工具属性，缺失用规格初值；令牌只从环境变量读取。
 */
public final class ProbeConfig {
  private static volatile boolean loaded;
  private static volatile String ingestUrl = "";
  private static volatile String collectorToken = "";
  private static volatile String instanceId = "";
  private static volatile String dataDir = "";
  private static volatile String targets = "";
  private static volatile String sqlTemplates = "";
  private static volatile boolean enabled = true;
  private static volatile int scanIntervalMs = 500;
  private static volatile int fixedThresholdMs = 3000;
  private static volatile int baselineFactor = 3;
  private static volatile int unknownEndTimeoutMs = 600_000;
  private static volatile int queueCapacity = 10_000;
  private static volatile int maxPins = 3;
  private static volatile long pinHoldMs = 900_000L;
  private static volatile int jfrMaxAgeMs = 1_800_000;
  private static volatile long jfrMaxSizeBytes = 2_147_483_648L;
  private static volatile int secondDumpDelayMs = 60_000;
  private static volatile int batchMaxBytes = 5_242_880;
  private static volatile int bufferMs = 600_000;
  private static volatile long objectMaxBytes = 209_715_200L;

  private ProbeConfig() {}

  /** 一次性加载环境配置（Agent 启动时调用）。 */
  public static void load() {
    ingestUrl = trimTrailingSlash(env("PDA_PROBE_INGEST_URL", ""));
    collectorToken = env("PDA_PROBE_COLLECTOR_TOKEN", "");
    instanceId = env("PDA_PROBE_INSTANCE_ID", defaultInstanceId());
    dataDir = env("PDA_PROBE_DATA_DIR", "pda-probe-data");
    targets = env("PDA_PROBE_TARGETS", "");
    sqlTemplates = env("PDA_PROBE_SQL_TEMPLATES", "");
    enabled = Boolean.parseBoolean(env("PDA_PROBE_ENABLED", "true"));
    scanIntervalMs = intEnv("PDA_PROBE_SCAN_INTERVAL_MS", 500);
    fixedThresholdMs = intEnv("PDA_PROBE_FIXED_THRESHOLD_MS", 3000);
    baselineFactor = intEnv("PDA_PROBE_BASELINE_FACTOR", 3);
    unknownEndTimeoutMs = intEnv("PDA_PROBE_UNKNOWN_END_TIMEOUT_MS", 600_000);
    queueCapacity = intEnv("PDA_PROBE_QUEUE_CAPACITY", 10_000);
    maxPins = intEnv("PDA_PROBE_MAX_PINS", 3);
    pinHoldMs = longEnv("PDA_PROBE_PIN_HOLD_MS", 900_000L);
    jfrMaxAgeMs = intEnv("PDA_PROBE_JFR_MAX_AGE_MS", 1_800_000);
    jfrMaxSizeBytes = longEnv("PDA_PROBE_JFR_MAX_SIZE_BYTES", 2_147_483_648L);
    secondDumpDelayMs = intEnv("PDA_PROBE_SECOND_DUMP_DELAY_MS", 60_000);
    batchMaxBytes = intEnv("PDA_PROBE_BATCH_MAX_BYTES", 5_242_880);
    bufferMs = intEnv("PDA_PROBE_BUFFER_MS", 600_000);
    objectMaxBytes = longEnv("PDA_PROBE_OBJECT_MAX_BYTES", 209_715_200L);
    loaded = true;
  }

  public static boolean isLoaded() {
    return loaded;
  }

  public static String ingestUrl() {
    return ingestUrl;
  }

  public static String collectorToken() {
    return collectorToken;
  }

  public static String instanceId() {
    return instanceId;
  }

  public static String dataDir() {
    return dataDir;
  }

  public static String targets() {
    return targets;
  }

  public static String sqlTemplates() {
    return sqlTemplates;
  }

  public static boolean isEnabled() {
    return enabled;
  }

  public static void setEnabled(boolean value) {
    enabled = value;
  }

  public static int scanIntervalMs() {
    return scanIntervalMs;
  }

  public static int fixedThresholdMs() {
    return fixedThresholdMs;
  }

  public static int baselineFactor() {
    return baselineFactor;
  }

  public static int unknownEndTimeoutMs() {
    return unknownEndTimeoutMs;
  }

  public static int queueCapacity() {
    return queueCapacity;
  }

  public static int maxPins() {
    return maxPins;
  }

  public static long pinHoldMs() {
    return pinHoldMs;
  }

  public static int jfrMaxAgeMs() {
    return jfrMaxAgeMs;
  }

  public static long jfrMaxSizeBytes() {
    return jfrMaxSizeBytes;
  }

  public static int secondDumpDelayMs() {
    return secondDumpDelayMs;
  }

  public static int batchMaxBytes() {
    return batchMaxBytes;
  }

  public static int bufferMs() {
    return bufferMs;
  }

  public static long objectMaxBytes() {
    return objectMaxBytes;
  }

  /** SQL 模板映射：类#方法=模板；模板只含占位符与不含参数值的骨架。 */
  public static String sqlTemplateFor(String target) {
    for (String entry : sqlTemplates.split(",")) {
      int eq = entry.indexOf('=');
      if (eq > 0 && entry.substring(0, eq).trim().equals(target)) {
        return entry.substring(eq + 1).trim();
      }
    }
    return null;
  }

  private static String env(String key, String fallback) {
    String value = System.getenv(key);
    if (value == null || value.isBlank()) {
      value = System.getProperty(key, fallback);
    }
    return value == null ? fallback : value.trim();
  }

  private static int intEnv(String key, int fallback) {
    String value = env(key, null);
    if (value == null) {
      return fallback;
    }
    try {
      return Integer.parseInt(value);
    } catch (NumberFormatException ignored) {
      return fallback;
    }
  }

  private static long longEnv(String key, long fallback) {
    String value = env(key, null);
    if (value == null) {
      return fallback;
    }
    try {
      return Long.parseLong(value);
    } catch (NumberFormatException ignored) {
      return fallback;
    }
  }

  private static String defaultInstanceId() {
    String host = "unknown-host";
    try {
      host = java.net.InetAddress.getLocalHost().getHostName();
    } catch (java.net.UnknownHostException ignored) {
      // 主机名不可用时保持 unknown-host。
    }
    return host;
  }

  private static String trimTrailingSlash(String value) {
    if (value != null && value.endsWith("/")) {
      return value.substring(0, value.length() - 1);
    }
    return value;
  }
}
