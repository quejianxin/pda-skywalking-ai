package com.pda.monitor.diag.source;

import com.pda.monitor.diag.model.SpanView;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * OAP GraphQL 只读客户端（M2 关系图数据源）。
 *
 * <p>超时 5 秒；OAP 不可用时抛出 {@link OapUnavailableException}，
 * 由上层把关系图标为 Trace 缺失（T08），不虚构数据。</p>
 */
@Component
public class OapClient {

    /** OAP 不可用异常：调用方据此标注 Trace 缺失。 */
    public static class OapUnavailableException extends RuntimeException {
        public OapUnavailableException(String message, Throwable cause) {
            super(message, cause);
        }
    }

    private static final DateTimeFormatter DURATION_FORMAT =
            DateTimeFormatter.ofPattern("yyyy-MM-dd HHmm").withZone(ZoneOffset.UTC);

    private final String endpoint;
    private final HttpClient client;

    public OapClient(@Value("${pda.diag.oap-url:http://oap:12800}") String endpoint) {
        this.endpoint = endpoint;
        this.client = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(5))
                .build();
    }

    /** 按 Trace ID 查询 Span 列表；OAP 不可用或无数据返回空列表。 */
    public List<SpanView> fetchSpans(String traceId) {
        Instant now = Instant.now();
        String start = DURATION_FORMAT.format(now.minusSeconds(15 * 60));
        String end = DURATION_FORMAT.format(now.plusSeconds(60));
        String query = """
                query Trace($id: ID!, $duration: Duration!) {
                  queryTrace(traceId: $id, duration: $duration) {
                    spans {
                      traceId segmentId spanId parentSpanId serviceCode
                      serviceInstanceName endpointName type layer component peer
                      startTime endTime isError
                      tags { key value }
                    }
                  }
                }
                """;
        String body = """
                {"query":%s,"variables":{"id":%s,"duration":{"start":"%s","end":"%s","step":"MINUTE"}}}
                """.formatted(json(query), json(traceId), start, end);
        try {
            HttpResponse<String> response = client.send(
                    HttpRequest.newBuilder(URI.create(endpoint + "/graphql"))
                            .header("Content-Type", "application/json")
                            .timeout(Duration.ofSeconds(5))
                            .POST(HttpRequest.BodyPublishers.ofString(body))
                            .build(),
                    HttpResponse.BodyHandlers.ofString());
            return parseSpans(response.body());
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return List.of();
        } catch (Exception exception) {
            throw new OapUnavailableException("OAP 查询失败：" + exception.getMessage(), exception);
        }
    }

    private static String json(String raw) {
        StringBuilder builder = new StringBuilder(raw.length() + 2);
        builder.append('"');
        for (char current : raw.toCharArray()) {
            if (current == '"' || current == '\\') {
                builder.append('\\');
            }
            if (current == '\n') {
                builder.append("\\n");
                continue;
            }
            builder.append(current);
        }
        return builder.append('"').toString();
    }

    private List<SpanView> parseSpans(String body) {
        // 轻量解析：定位 queryTrace.spans 数组逐段提取字段，避免引入 JSON 库。
        List<SpanView> spans = new ArrayList<>();
        int spansIndex = body.indexOf("\"spans\"");
        if (spansIndex < 0) {
            return spans;
        }
        int cursor = body.indexOf('[', spansIndex);
        int arrayEnd = matchingBracket(body, cursor);
        if (cursor < 0 || arrayEnd < 0) {
            return spans;
        }
        int position = cursor + 1;
        while (position < arrayEnd) {
            int objectStart = body.indexOf('{', position);
            if (objectStart < 0 || objectStart >= arrayEnd) {
                break;
            }
            int objectEnd = matchingBracket(body, objectStart);
            spans.add(parseSpan(body.substring(objectStart, objectEnd + 1)));
            position = objectEnd + 1;
        }
        return spans;
    }

    private SpanView parseSpan(String object) {
        return new SpanView(
                str(object, "traceId"), str(object, "segmentId"), integer(object, "spanId"),
                integer(object, "parentSpanId"), str(object, "serviceCode"),
                str(object, "serviceInstanceName"), str(object, "endpointName"),
                str(object, "type"), str(object, "layer"), str(object, "component"),
                str(object, "peer"), longValue(object, "startTime"), longValue(object, "endTime"),
                object.contains("\"isError\":true"), parseTags(object));
    }

    /** 解析 tags { key value } 数组为 Map。 */
    private static Map<String, String> parseTags(String object) {
        int tagsIndex = object.indexOf("\"tags\"");
        if (tagsIndex < 0) {
            return Map.of();
        }
        int arrayStart = object.indexOf('[', tagsIndex);
        if (arrayStart < 0) {
            return Map.of();
        }
        int arrayEnd = matchingBracket(object, arrayStart);
        if (arrayEnd < 0) {
            return Map.of();
        }
        Map<String, String> tags = new LinkedHashMap<>();
        int position = arrayStart + 1;
        while (position < arrayEnd) {
            int objectStart = object.indexOf('{', position);
            if (objectStart < 0 || objectStart >= arrayEnd) {
                break;
            }
            int objectEnd = matchingBracket(object, objectStart);
            String key = str(object.substring(objectStart, objectEnd + 1), "key");
            String value = str(object.substring(objectStart, objectEnd + 1), "value");
            if (key != null && value != null) {
                tags.put(key, value);
            }
            position = objectEnd + 1;
        }
        return tags;
    }

    private static int matchingBracket(String text, int start) {
        int depth = 0;
        boolean inString = false;
        for (int index = start; index < text.length(); index++) {
            char current = text.charAt(index);
            if (inString) {
                if (current == '\\') {
                    index++;
                } else if (current == '"') {
                    inString = false;
                }
                continue;
            }
            if (current == '"') {
                inString = true;
            } else if (current == '{' || current == '[') {
                depth++;
            } else if (current == '}' || current == ']') {
                depth--;
                if (depth == 0) {
                    return index;
                }
            }
        }
        return -1;
    }

    private static String field(String object, String key) {
        int keyIndex = object.indexOf("\"" + key + "\"");
        if (keyIndex < 0) {
            return null;
        }
        int colon = object.indexOf(':', keyIndex + key.length() + 2);
        if (colon < 0) {
            return null;
        }
        return object.substring(colon + 1).stripLeading();
    }

    private static String str(String object, String key) {
        String raw = field(object, key);
        if (raw == null || raw.startsWith("null")) {
            return null;
        }
        int close = raw.indexOf('"', 1);
        return raw.startsWith("\"") && close > 0 ? raw.substring(1, close) : null;
    }

    private static int integer(String object, String key) {
        String raw = field(object, key);
        if (raw == null) {
            return -1;
        }
        try {
            return Integer.parseInt(raw.split("[,}]")[0].strip());
        } catch (NumberFormatException ignored) {
            return -1;
        }
    }

    private static long longValue(String object, String key) {
        String raw = field(object, key);
        if (raw == null) {
            return 0;
        }
        try {
            return Long.parseLong(raw.split("[,}]")[0].strip());
        } catch (NumberFormatException ignored) {
            return 0;
        }
    }
}
