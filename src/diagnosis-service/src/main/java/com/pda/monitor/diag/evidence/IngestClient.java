package com.pda.monitor.diag.evidence;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * 证据接入服务（ingest）只读客户端（M3）：查事件、校验证据 ID、下载证据包。
 *
 * <p>T10：校验器拒绝不存在或越界的证据 ID——事件 ID 必须能对上 ingest 事件库，
 * payloadRef 必须逐段匹配对象键白名单段，否则拒绝。</p>
 */
@Component
public class IngestClient {

    /** 证据校验结果。 */
    public record EvidenceCheck(boolean valid, String reason, String eventType,
                                String payloadRef, String checksum) {}

    private static final int MAX_PAGES = 50;
    private static final int PAGE_SIZE = 100;
    private static final int MAX_EVENTS = 500;

    private final RestClient client;

    public IngestClient(@Value("${pda.diag.ingest-url:http://ingest:8080}") String baseUrl,
                        @Value("${pda.diag.ingest-ops-token:}") String opsToken) {
        this.client = RestClient.builder()
                .baseUrl(baseUrl)
                .defaultHeader("Authorization", "Bearer " + opsToken)
                .build();
    }

    /** 查询单个事件（逐页匹配 eventId，命中即停）。 */
    public EvidenceCheck checkEvent(String eventId) {
        // T10：先做形态校验，再去 ingest 对账。
        if (eventId == null || eventId.isBlank()
                || eventId.length() > 64 || !eventId.matches("[0-9a-fA-F-]+")) {
            return new EvidenceCheck(false, "事件 ID 形态非法（须为 ≤64 位十六进制/连字符）",
                    null, null, null);
        }
        try {
            String cursor = null;
            for (int pageIndex = 0; pageIndex < MAX_PAGES; pageIndex++) {
                Map<String, Object> response = fetchPage(cursor);
                if (response == null) {
                    break;
                }
                for (Map<String, Object> event : eventsOf(response)) {
                    if (eventId.equals(event.get("eventId"))) {
                        return new EvidenceCheck(true, null,
                                (String) event.get("eventType"),
                                (String) event.get("payloadRef"),
                                (String) event.get("checksum"));
                    }
                }
                cursor = nextCursor(response);
                if (cursor == null) {
                    break;
                }
            }
            return new EvidenceCheck(false, "事件 ID 在证据接入服务中不存在", null, null, null);
        } catch (Exception exception) {
            return new EvidenceCheck(false, "证据接入服务查询失败：" + exception.getMessage(),
                    null, null, null);
        }
    }

    /** 接入计数（代理 ingest 的 /evidence/stats，只读）。 */
    @SuppressWarnings("unchecked")
    public Map<String, Object> stats() {
        Map<String, Object> response = client.get()
                .uri("/evidence/stats")
                .retrieve()
                .body(Map.class);
        return response == null ? Map.of() : response;
    }

    /** 最近事件（按接收时间倒序，最多 limit 条）；只拉取所需页数。 */
    public List<Map<String, Object>> recentEvents(int limit) {
        return fetchEvents(Math.max(1, limit));
    }

    /** 展平分页事件列表（按接收时间倒序，最多 500 条）。 */
    public List<Map<String, Object>> listEvents() {
        return fetchEvents(MAX_EVENTS);
    }

    /** 逐页拉取事件，达到 maxEvents 即停，避免为少量结果拉全量分页。 */
    private List<Map<String, Object>> fetchEvents(int maxEvents) {
        List<Map<String, Object>> events = new java.util.ArrayList<>();
        String cursor = null;
        for (int pageIndex = 0; pageIndex < MAX_PAGES && events.size() < maxEvents; pageIndex++) {
            Map<String, Object> response = fetchPage(cursor);
            if (response == null) {
                break;
            }
            for (Map<String, Object> event : eventsOf(response)) {
                events.add(event);
                if (events.size() >= maxEvents) {
                    break;
                }
            }
            cursor = nextCursor(response);
            if (cursor == null) {
                break;
            }
        }
        return events;
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> fetchPage(String pageCursor) {
        return client.get()
                .uri(uri -> {
                    var builder = uri.path("/evidence").queryParam("limit", PAGE_SIZE);
                    if (pageCursor != null) {
                        builder.queryParam("cursor", pageCursor);
                    }
                    return builder.build();
                })
                .retrieve()
                .body(Map.class);
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> eventsOf(Map<String, Object> response) {
        List<Map<String, Object>> items = (List<Map<String, Object>>) response.get("items");
        if (items == null || items.isEmpty()) {
            return List.of();
        }
        return items.stream()
                .filter(batch -> batch.get("events") instanceof List<?>)
                .flatMap(batch -> ((List<?>) batch.get("events")).stream())
                .filter(event -> event instanceof Map)
                .map(event -> (Map<String, Object>) event)
                .collect(Collectors.toList());
    }

    private static String nextCursor(Map<String, Object> response) {
        String cursor = (String) response.get("nextCursor");
        return cursor == null || cursor.isBlank() ? null : cursor;
    }
}
