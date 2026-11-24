package io.pda.probe;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * 接入侧出站客户端（CTR-PROBE-01/02、ERR-PROBE-01..11）。
 *
 * <p>连接超时 5 秒；批次上报读取超时 45 秒、对象上传 60 秒；可重试错误（429/503 与 IO）最多 3 次；
 * 400/401/403/413 不重试；出站并发不超过 4（全局信号量），429/503 触发全局退避。
 * 用 HttpURLConnection（java.base）而非 java.net.http：Agent 插件类加载器对
 * java.net.http 模块不可达（NoClassDefFoundError: java/net/http/HttpClient）。</p>
 */
public final class IngestClient {
  static final int MAX_ATTEMPTS = 3;
  static final int MAX_OUTBOUND_CONCURRENCY = 4;
  private static final int CONNECT_TIMEOUT_MS = 5_000;
  private static final int BATCH_READ_TIMEOUT_MS = 45_000;
  private static final int OBJECT_READ_TIMEOUT_MS = 60_000;
  /** 全局退避状态：一次 429/503 让所有在途后续请求等待（NFR-PROBE-09）。 */
  private static volatile long globalBackoffUntilMs;
  private static final Object OUTBOUND_LOCK = new Object();
  private static int activeOutbound;

  private final String baseUrl;
  private final String token;

  IngestClient(String baseUrl, String token) {
    this.baseUrl = baseUrl;
    this.token = token;
  }

  /** 上报结果分类。 */
  enum Outcome {
    /** 批次落库成功（PERSISTED）。 */
    PERSISTED,
    /** 部分成功，rejectedEvents 待重试。 */
    PARTIAL,
    /** 不可重试失败（400/401/403/413），丢弃并计数。 */
    NON_RETRYABLE,
    /** 可重试失败（429/503/IO），退避后重试。 */
    RETRYABLE
  }

  /** 单次请求结果。 */
  record IngestResult(Outcome outcome, int statusCode, String body) {}

  /** 对象上传结果（RULE-PROBE-14）。 */
  record IngestClientResult(String objectKey, String checksum) {}

  /** 上传证据对象（PUT /evidence/objects/{objectKey}?checksum=）。 */
  IngestResult uploadObject(String objectKey, byte[] payload, String checksum)
      throws IOException, InterruptedException {
    String encodedKey = URLEncoder.encode(objectKey, StandardCharsets.UTF_8)
        .replace("+", "%20");
    HttpURLConnection connection = open("PUT",
        baseUrl + "/evidence/objects/" + encodedKey + "?checksum=" + checksum,
        OBJECT_READ_TIMEOUT_MS, "application/octet-stream");
    return executeWithRetry(connection, payload, OBJECT_READ_TIMEOUT_MS);
  }

  /** 上报证据批次（POST /evidence/batches）。 */
  IngestResult postBatch(String batchJson) throws IOException, InterruptedException {
    HttpURLConnection connection = open("POST", baseUrl + "/evidence/batches",
        BATCH_READ_TIMEOUT_MS, "application/json");
    return executeWithRetry(connection,
        batchJson.getBytes(StandardCharsets.UTF_8), BATCH_READ_TIMEOUT_MS);
  }

  private HttpURLConnection open(String method, String url, int readTimeoutMs, String contentType)
      throws IOException {
    HttpURLConnection connection = (HttpURLConnection) URI.create(url).toURL().openConnection();
    connection.setRequestMethod(method);
    connection.setConnectTimeout(CONNECT_TIMEOUT_MS);
    connection.setReadTimeout(readTimeoutMs);
    connection.setDoOutput(true);
    connection.setRequestProperty("Authorization", "Bearer " + token);
    connection.setRequestProperty("Content-Type", contentType);
    return connection;
  }

  /** 带重试与全局退避的执行：429/503/IO 退避后重试至多 3 次；400/401/403/413 直接返回。 */
  private IngestResult executeWithRetry(HttpURLConnection template, byte[] body, int readTimeoutMs)
      throws IOException, InterruptedException {
    IOException lastIo = null;
    for (int attempt = 1; attempt <= MAX_ATTEMPTS; attempt++) {
      awaitGlobalBackoff();
      acquireOutboundPermit();
      try {
        HttpURLConnection connection = open(template.getRequestMethod(),
            template.getURL().toString(), readTimeoutMs,
            template.getRequestProperty("Content-Type"));
        connection.getOutputStream().write(body);
        int status = connection.getResponseCode();
        String responseBody = readBody(connection, status);
        if (status == 200) {
          return new IngestResult(Outcome.PERSISTED, status, responseBody);
        }
        if (status == 207) {
          return new IngestResult(Outcome.PARTIAL, status, responseBody);
        }
        if (status == 429 || status == 503) {
          triggerGlobalBackoff(attempt);
          continue;
        }
        return new IngestResult(Outcome.NON_RETRYABLE, status, responseBody);
      } catch (IOException exception) {
        lastIo = exception;
        triggerGlobalBackoff(attempt);
      } finally {
        releaseOutboundPermit();
      }
    }
    throw lastIo != null ? lastIo : new IOException("上报重试耗尽");
  }

  private static String readBody(HttpURLConnection connection, int status) throws IOException {
    InputStream stream = status >= 400
        ? connection.getErrorStream() : connection.getInputStream();
    if (stream == null) {
      return "";
    }
    try (stream) {
      return new String(stream.readAllBytes(), StandardCharsets.UTF_8);
    }
  }

  /** 出站并发不超过 4：拿不到许可时让出线程（上报线程，允许阻塞）。 */
  private static void acquireOutboundPermit() throws InterruptedException {
    while (true) {
      synchronized (OUTBOUND_LOCK) {
        if (activeOutbound < MAX_OUTBOUND_CONCURRENCY) {
          activeOutbound++;
          return;
        }
      }
      Thread.sleep(50);
    }
  }

  private static void releaseOutboundPermit() {
    synchronized (OUTBOUND_LOCK) {
      activeOutbound--;
    }
  }

  private static void awaitGlobalBackoff() throws InterruptedException {
    long waitUntil = globalBackoffUntilMs;
    long now = System.currentTimeMillis();
    if (waitUntil > now) {
      Thread.sleep(waitUntil - now);
    }
  }

  private static void triggerGlobalBackoff(int attempt) {
    long backoffMs = (long) Math.pow(2, attempt) * 500;
    long candidate = System.currentTimeMillis() + backoffMs;
    // 单调推进，避免旧退避值覆盖更长的新退避。
    globalBackoffUntilMs = Math.max(globalBackoffUntilMs, candidate);
  }

  /** 按批次字节上限拆分事件列表（ERR-PROBE-03：413 后按 5 MB 拆批重发一次）。 */
  static List<String> splitBatchByBytes(String batchHeaderJson, List<EvidenceEvent> events,
      int maxBytes) {
    List<String> chunks = new ArrayList<>();
    List<EvidenceEvent> current = new ArrayList<>();
    int currentSize = batchHeaderJson.length() + 32;
    for (EvidenceEvent event : events) {
      int eventSize = event.toJson().length() + 1;
      if (!current.isEmpty() && currentSize + eventSize > maxBytes) {
        chunks.add(renderBatch(batchHeaderJson, current));
        current = new ArrayList<>();
        currentSize = batchHeaderJson.length() + 32;
      }
      current.add(event);
      currentSize += eventSize;
    }
    if (!current.isEmpty() || chunks.isEmpty()) {
      chunks.add(renderBatch(batchHeaderJson, current));
    }
    return chunks;
  }

  private static String renderBatch(String batchHeaderJson, List<EvidenceEvent> events) {
    // batchHeaderJson 形如 {"batchId":"..","instanceId":"..","events": 已由调用方控制为头前缀。
    return batchHeaderJson + EvidenceEvent.arrayJson(events) + "}";
  }
}
