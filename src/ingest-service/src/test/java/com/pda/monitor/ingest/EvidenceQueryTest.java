package com.pda.monitor.ingest;

import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MvcResult;

import java.util.List;
import java.util.Map;

import static org.hamcrest.Matchers.hasSize;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 证据查询：EVENT 视图分页与过滤、DOWNLOAD_AUDIT 视图、统计时间窗。
 */
class EvidenceQueryTest extends ApiTestSupport {

    private static final String BATCH_1 = "10000000-0000-4000-8000-000000000001";
    private static final String BATCH_2 = "10000000-0000-4000-8000-000000000002";
    private static final String BATCH_3 = "10000000-0000-4000-8000-000000000003";
    private static final String EVENT_1 = "20000000-0000-4000-8000-000000000001";
    private static final String EVENT_2 = "20000000-0000-4000-8000-000000000002";
    private static final String EVENT_3 = "20000000-0000-4000-8000-000000000003";

    @Test
    void eventViewPaginatesByOccurredAt() throws Exception {
        createBatch(BATCH_1, EVENT_1, "node-q", null, EVENT_TIME + 1);
        createBatch(BATCH_2, EVENT_2, "node-q", null, EVENT_TIME + 2);
        createBatch(BATCH_3, EVENT_3, "node-q", null, EVENT_TIME + 3);

        MvcResult firstPage = mockMvc.perform(withToken(get("/evidence").param("limit", "2"), OPS))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(3))
                .andExpect(jsonPath("$.items", hasSize(2)))
                .andExpect(jsonPath("$.items[0].batchId").value(BATCH_3))
                .andExpect(jsonPath("$.items[1].batchId").value(BATCH_2))
                .andExpect(jsonPath("$.items[0].events", hasSize(1)))
                .andExpect(jsonPath("$.items[0].events[0].eventId").value(EVENT_3))
                .andReturn();

        String cursor = objectMapper.readTree(firstPage.getResponse().getContentAsString())
                .get("nextCursor").asText();

        mockMvc.perform(withToken(get("/evidence").param("limit", "2").param("cursor", cursor), OPS))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(3))
                .andExpect(jsonPath("$.items", hasSize(1)))
                .andExpect(jsonPath("$.items[0].batchId").value(BATCH_1))
                .andExpect(jsonPath("$.nextCursor").doesNotExist());
    }

    @Test
    void eventViewFiltersByTraceAndNode() throws Exception {
        createBatch(BATCH_1, EVENT_1, "node-a", "a".repeat(32), EVENT_TIME + 1);
        createBatch(BATCH_2, EVENT_2, "node-b", "b".repeat(32), EVENT_TIME + 2);

        mockMvc.perform(withToken(get("/evidence").param("traceId", "a".repeat(32)), OPS))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(1))
                .andExpect(jsonPath("$.items[0].batchId").value(BATCH_1));

        mockMvc.perform(withToken(get("/evidence").param("nodeId", "node-b"), OPS))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(1))
                .andExpect(jsonPath("$.items[0].batchId").value(BATCH_2));
    }

    @Test
    void eventViewFiltersByTimeWindowAndStatus() throws Exception {
        createBatch(BATCH_1, EVENT_1, "node-q", null, EVENT_TIME + 1);
        createBatch(BATCH_2, EVENT_2, "node-q", null, EVENT_TIME + 2);
        postBatch(batchBody(BATCH_3, INSTANCE, List.of()), COLLECTOR)
                .andExpect(status().isBadRequest());

        mockMvc.perform(withToken(get("/evidence")
                        .param("batchStatus", "PERSISTED")
                        .param("from", String.valueOf(EVENT_TIME + 2)), OPS))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(1))
                .andExpect(jsonPath("$.items[0].batchId").value(BATCH_2));

        mockMvc.perform(withToken(get("/evidence").param("batchStatus", "REJECTED"), OPS))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(1))
                .andExpect(jsonPath("$.items[0].batchId").value(BATCH_3))
                .andExpect(jsonPath("$.items[0].batchStatus").value("REJECTED"));
    }

    @Test
    void statsRespectsTimeWindow() throws Exception {
        createBatch(BATCH_1, EVENT_1, "node-q", null, EVENT_TIME + 1);
        long future = System.currentTimeMillis() + 10_000_000L;

        mockMvc.perform(withToken(get("/evidence/stats").param("from", String.valueOf(future)), OPS))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.receivedBatchCount").value(0))
                .andExpect(jsonPath("$.receivedEventCount").value(0));

        mockMvc.perform(withToken(get("/evidence/stats")
                        .param("from", "0")
                        .param("to", String.valueOf(future)), OPS))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.receivedBatchCount").value(1))
                .andExpect(jsonPath("$.receivedEventCount").value(1));
    }

    private void createBatch(String batchId, String eventId, String nodeId, String traceId, long occurredAt)
            throws Exception {
        Map<String, Object> event = event(eventId, nodeId, "入口", occurredAt, "RUNNING");
        if (traceId != null) {
            event.put("traceId", traceId);
        }
        postBatch(batchBody(batchId, INSTANCE, List.of(event)), COLLECTOR)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.batchStatus").value("PERSISTED"));
    }
}
