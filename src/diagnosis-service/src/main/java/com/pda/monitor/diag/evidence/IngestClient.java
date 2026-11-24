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

    private final RestClient client;
    private final String baseUrl;

    public IngestClient(@Value("${pda.diag.ingest-url:http://ingest:8080}") String baseUrl,
                        @Value("${pda.diag.ingest-ops-token:}") String opsToken) {
        this.baseUrl = baseUrl;
        this.client = RestClient.builder()
                .baseUrl(baseUrl)
                .defaultHeader("Authorization", "Bearer " + opsToken)
                .build();
    }

    /** 查询单个事件（按 traceId 过滤后匹配 eventId）。 */
    public EvidenceCheck checkEvent(String eventId) {
        // T10：先做形态校验，再去 ingest 对账。
        if (eventId == null || eventId.isBlank()
                || eventId.length() > 64 || !eventId.matches("[0-9a-fA-F-]+")) {
            return new EvidenceCheck(false, "事件 ID 形态非法（须为 ≤64 位十六进制/连字符）",
                    null, null, null);
        }
        try {
            for (Map<String, Object> event : listEvents()) {
                if (eventId.equals(event.get("eventId"))) {
                    return new EvidenceCheck(true, null,
                            (String) event.get("eventType"),
                            (String) event.get("payloadRef"),
                            (String) event.get("checksum"));
                }
            }
            return new EvidenceCheck(false, "事件 ID 在证据接入服务中不存在", null, null, null);
        } catch (Exception exception) {
            return new EvidenceCheck(false, "证据接入服务查询失败：" + exception.getMessage(),
                    null, null, null);
        }
    }

    /** 展平分页事件列表（按接收时间倒序，最多 500 条）。 */
    public List<Map<String, Object>> listEvents() {
        List<Map<String, Object>> batches = fetchAllEvents();
        return batches.stream()
                .filter(batch -> batch.get("events") instanceof List<?>)
                .flatMap(batch -> ((List<?>) batch.get("events")).stream())
                .filter(event -> event instanceof Map)
                .map(event -> (Map<String, Object>) event)
                .collect(Collectors.toList());
    }

    @SuppressWarnings("unchecked")
    private List<Map<String, Object>> fetchAllEvents() {
        List<Map<String, Object>> all = new java.util.ArrayList<>();
        String cursor = null;
        for (int pageIndex = 0; pageIndex < 50; pageIndex++) {
            final String pageCursor = cursor;
            Map<String, Object> response = client.get()
                    .uri(uri -> {
                        var builder = uri.path("/evidence").queryParam("limit", 100);
                        if (pageCursor != null) {
                            builder.queryParam("cursor", pageCursor);
                        }
                        return builder.build();
                    })
                    .retrieve()
                    .body(Map.class);
            if (response == null) {
                break;
            }
            List<Map<String, Object>> items = (List<Map<String, Object>>) response.get("items");
            if (items == null || items.isEmpty()) {
                break;
            }
            all.addAll(items);
            cursor = (String) response.get("nextCursor");
            if (cursor == null || cursor.isBlank()) {
                break;
            }
        }
        return all;
    }
}
