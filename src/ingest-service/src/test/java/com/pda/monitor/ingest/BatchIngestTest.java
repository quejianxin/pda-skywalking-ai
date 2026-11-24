package com.pda.monitor.ingest;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.hamcrest.Matchers.hasSize;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 批次接收：终态、部分失败、拒收、幂等、202 与节点收敛。
 */
class BatchIngestTest extends ApiTestSupport {

    private static final String BATCH_A = "aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa";
    private static final String BATCH_B = "bbbbbbbb-bbbb-4bbb-8bbb-bbbbbbbbbbbb";
    private static final String EVENT_1 = "cccccccc-cccc-4ccc-8ccc-ccccccccccc1";
    private static final String EVENT_2 = "cccccccc-cccc-4ccc-8ccc-ccccccccccc2";
    private static final String EVENT_3 = "cccccccc-cccc-4ccc-8ccc-ccccccccccc3";

    @Test
    void persistedBatchIsCounted() throws Exception {
        String body = batchBody(BATCH_A, INSTANCE, List.of(
                event(EVENT_1, "node-1", "入口", EVENT_TIME, "RUNNING"),
                event(EVENT_2, "node-1", "方法", EVENT_TIME + 1, "COMPLETED")));

        postBatch(body, COLLECTOR)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.batchStatus").value("PERSISTED"))
                .andExpect(jsonPath("$.acceptedCount").value(2))
                .andExpect(jsonPath("$.skippedCount").value(0))
                .andExpect(jsonPath("$.rejectedEvents", hasSize(0)));

        mockMvc.perform(withToken(get("/evidence/stats"), OPS))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.receivedBatchCount").value(1))
                .andExpect(jsonPath("$.receivedEventCount").value(2))
                .andExpect(jsonPath("$.failedEventCount").value(0))
                .andExpect(jsonPath("$.rejectedBatchCount").value(0))
                .andExpect(jsonPath("$.cleanedObjectCount").value(0));
    }

    @Test
    void partialBatchReportsFailedEvents() throws Exception {
        var invalid = event(EVENT_2, "node-1", "非法类型", EVENT_TIME, "RUNNING");
        String body = batchBody(BATCH_A, INSTANCE, List.of(
                event(EVENT_1, "node-1", "入口", EVENT_TIME, "RUNNING"),
                invalid));

        postBatch(body, COLLECTOR)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.batchStatus").value("PARTIAL"))
                .andExpect(jsonPath("$.acceptedCount").value(1))
                .andExpect(jsonPath("$.rejectedEvents", hasSize(1)))
                .andExpect(jsonPath("$.rejectedEvents[0].eventId").value(EVENT_2));

        mockMvc.perform(withToken(get("/evidence/stats"), OPS))
                .andExpect(jsonPath("$.receivedEventCount").value(1))
                .andExpect(jsonPath("$.failedEventCount").value(1))
                .andExpect(jsonPath("$.rejectedBatchCount").value(0));
    }

    @Test
    void headerValidationRejectionIsCounted() throws Exception {
        String body = batchBody(BATCH_A, INSTANCE, List.of());

        postBatch(body, COLLECTOR)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("BAD_BATCH"))
                .andExpect(jsonPath("$.details.batchId").value(BATCH_A))
                .andExpect(jsonPath("$.details.acceptedCount").value(0))
                .andExpect(jsonPath("$.details.rejectedEvents", hasSize(0)));

        assertBatchStatus(BATCH_A, "REJECTED");
        mockMvc.perform(withToken(get("/evidence/stats"), OPS))
                .andExpect(jsonPath("$.receivedBatchCount").value(1))
                .andExpect(jsonPath("$.rejectedBatchCount").value(1));
    }

    @Test
    void allEventsInvalidRejectionIsCounted() throws Exception {
        var invalid = event("bad-event-id", "node-1", "入口", EVENT_TIME, "RUNNING");
        String body = batchBody(BATCH_A, INSTANCE, List.of(invalid));

        postBatch(body, COLLECTOR)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("BAD_BATCH"))
                .andExpect(jsonPath("$.details.rejectedEvents", hasSize(1)));

        mockMvc.perform(withToken(get("/evidence/stats"), OPS))
                .andExpect(jsonPath("$.failedEventCount").value(1))
                .andExpect(jsonPath("$.receivedEventCount").value(0))
                .andExpect(jsonPath("$.rejectedBatchCount").value(1));
    }

    @Test
    void duplicateBatchIdReturnsFirstResult() throws Exception {
        String first = batchBody(BATCH_A, INSTANCE, List.of(
                event(EVENT_1, "node-1", "入口", EVENT_TIME, "RUNNING")));
        String second = batchBody(BATCH_A, INSTANCE, List.of(
                event(EVENT_2, "node-1", "方法", EVENT_TIME + 1, "COMPLETED")));

        postBatch(first, COLLECTOR).andExpect(status().isOk());
        postBatch(second, COLLECTOR)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.batchStatus").value("PERSISTED"))
                .andExpect(jsonPath("$.acceptedCount").value(1));

        mockMvc.perform(withToken(get("/evidence/stats"), OPS))
                .andExpect(jsonPath("$.receivedBatchCount").value(1))
                .andExpect(jsonPath("$.receivedEventCount").value(1));
        assertRowCount("ingest_batch", 1);
    }

    @Test
    void rejectedBatchIsOverwrittenOnResend() throws Exception {
        postBatch(batchBody(BATCH_A, INSTANCE, List.of()), COLLECTOR)
                .andExpect(status().isBadRequest());
        String resend = batchBody(BATCH_A, INSTANCE, List.of(
                event(EVENT_1, "node-1", "入口", EVENT_TIME, "RUNNING")));

        postBatch(resend, COLLECTOR)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.batchStatus").value("PERSISTED"))
                .andExpect(jsonPath("$.acceptedCount").value(1));

        assertBatchStatus(BATCH_A, "PERSISTED");
        assertRowCount("ingest_batch", 1);
        mockMvc.perform(withToken(get("/evidence/stats"), OPS))
                .andExpect(jsonPath("$.receivedBatchCount").value(2))
                .andExpect(jsonPath("$.rejectedBatchCount").value(1))
                .andExpect(jsonPath("$.receivedEventCount").value(1));
    }

    @Test
    void processingBatchReturns202() throws Exception {
        insertReceivedBatch(BATCH_A);
        String body = batchBody(BATCH_A, INSTANCE, List.of(
                event(EVENT_1, "node-1", "入口", EVENT_TIME, "RUNNING")));

        postBatch(body, COLLECTOR)
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.batchStatus").value("RECEIVED"))
                .andExpect(jsonPath("$.acceptedCount").value(0));

        assertBatchStatus(BATCH_A, "RECEIVED");
    }

    @Test
    void duplicateEventIdIsSkipped() throws Exception {
        String body = batchBody(BATCH_A, INSTANCE, List.of(
                event(EVENT_1, "node-1", "入口", EVENT_TIME, "RUNNING"),
                event(EVENT_1, "node-1", "方法", EVENT_TIME + 1, "COMPLETED")));

        postBatch(body, COLLECTOR)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.batchStatus").value("PERSISTED"))
                .andExpect(jsonPath("$.acceptedCount").value(1))
                .andExpect(jsonPath("$.skippedCount").value(1));

        mockMvc.perform(withToken(get("/evidence/stats"), OPS))
                .andExpect(jsonPath("$.receivedEventCount").value(1));
    }

    @Test
    void lateEventDoesNotRegressNodeState() throws Exception {
        postBatch(batchBody(BATCH_A, INSTANCE, List.of(
                event(EVENT_1, "node-converge", "状态收敛", EVENT_TIME + 2000, "COMPLETED"))), COLLECTOR)
                .andExpect(status().isOk());
        postBatch(batchBody(BATCH_B, INSTANCE, List.of(
                event(EVENT_2, "node-converge", "状态收敛", EVENT_TIME + 1000, "RUNNING"))), COLLECTOR)
                .andExpect(status().isOk());

        String statusValue = jdbc.queryForObject(
                "SELECT node_status FROM ingest_node_latest WHERE node_id = ?", String.class, "node-converge");
        org.assertj.core.api.Assertions.assertThat(statusValue).isEqualTo("COMPLETED");
        Integer history = jdbc.queryForObject(
                "SELECT COUNT(*) FROM ingest_node_history WHERE node_id = ?", Integer.class, "node-converge");
        org.assertj.core.api.Assertions.assertThat(history).isEqualTo(2);
    }

    private void assertBatchStatus(String batchId, String expected) {
        String statusValue = jdbc.queryForObject(
                "SELECT status FROM ingest_batch WHERE batch_id = ?", String.class, batchId);
        org.assertj.core.api.Assertions.assertThat(statusValue).isEqualTo(expected);
    }

    private void assertRowCount(String table, int expected) {
        Integer count = jdbc.queryForObject("SELECT COUNT(*) FROM " + table, Integer.class);
        org.assertj.core.api.Assertions.assertThat(count).isEqualTo(expected);
    }
}
