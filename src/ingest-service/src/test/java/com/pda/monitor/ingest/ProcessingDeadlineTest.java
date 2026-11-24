package com.pda.monitor.ingest;

import org.junit.jupiter.api.Test;
import org.springframework.test.context.TestPropertySource;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * RULE-INGEST-09：单批处理超过时限回 503，事件不落库，批次保持 RECEIVED。
 * 本类把时限压到 1 毫秒，用 500 条事件稳定触发超限分支。
 */
@TestPropertySource(properties = "pda.ingest.max-processing-ms=1")
class ProcessingDeadlineTest extends ApiTestSupport {

    private static final String BATCH = "dddddddd-dddd-4ddd-8ddd-dddddddddddd";
    private static final int EVENT_COUNT = 500;

    @Test
    void processingDeadlineReturns503AndKeepsReceived() throws Exception {
        postBatch(batchBody(BATCH, INSTANCE, manyEvents()), COLLECTOR)
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("STORAGE_UNAVAILABLE"));

        assertThat(batchStatus()).isEqualTo("RECEIVED");
        Integer events = jdbc.queryForObject("SELECT COUNT(*) FROM ingest_event", Integer.class);
        assertThat(events).isZero();
    }

    @Test
    void healthRequiresNoToken() throws Exception {
        mockMvc.perform(get("/health"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("UP"));
    }

    private List<Map<String, Object>> manyEvents() {
        List<Map<String, Object>> events = new ArrayList<>();
        for (int index = 0; index < EVENT_COUNT; index++) {
            String eventId = String.format("00000000-0000-4000-8000-%012d", index);
            events.add(event(eventId, "node-deadline", "入口", EVENT_TIME + index, "RUNNING"));
        }
        return events;
    }

    private String batchStatus() {
        return jdbc.queryForObject("SELECT status FROM ingest_batch WHERE batch_id = ?", String.class, BATCH);
    }
}
