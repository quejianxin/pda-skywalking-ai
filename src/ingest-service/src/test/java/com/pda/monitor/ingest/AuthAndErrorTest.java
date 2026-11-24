package com.pda.monitor.ingest;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 鉴权与参数错误：401、403、BAD_BATCH、BAD_QUERY。
 */
class AuthAndErrorTest extends ApiTestSupport {

    private static final String BATCH_ID = "11111111-1111-4111-8111-111111111111";
    private static final String EVENT_ID = "22222222-2222-4222-8222-222222222222";

    @Test
    void missingTokenIsUnauthenticated() throws Exception {
        mockMvc.perform(post("/evidence/batches")
                        .contentType("application/json")
                        .content(validBatchBody()))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
    }

    @Test
    void unknownTokenIsUnauthenticated() throws Exception {
        mockMvc.perform(get("/evidence").header("Authorization", "Bearer unknown-token"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
    }

    @Test
    void opsTokenCannotSubmitBatch() throws Exception {
        postBatch(validBatchBody(), OPS)
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));
    }

    @Test
    void collectorTokenCannotQueryEvidence() throws Exception {
        mockMvc.perform(withToken(get("/evidence"), COLLECTOR))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));
    }

    @Test
    void malformedJsonIsBadBatch() throws Exception {
        postBatch("{", COLLECTOR)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("BAD_BATCH"));
    }

    @Test
    void invalidBatchIdIsBadBatch() throws Exception {
        postBatch(batchBody("not-a-uuid", INSTANCE, List.of()),
                COLLECTOR)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("BAD_BATCH"));
    }

    @Test
    void invalidQueryParametersAreBadQuery() throws Exception {
        assertBadQuery("/evidence?view=UNKNOWN");
        assertBadQuery("/evidence?limit=0");
        assertBadQuery("/evidence?limit=501");
        assertBadQuery("/evidence?limit=abc");
        assertBadQuery("/evidence?from=abc");
        assertBadQuery("/evidence?cursor=abc");
        assertBadQuery("/evidence?batchStatus=UNKNOWN");
        assertBadQuery("/evidence?from=10&to=5");
        assertBadQuery("/evidence/stats?batchStatus=UNKNOWN");
        assertBadQuery("/evidence/stats?from=20&to=10");
    }

    private String validBatchBody() {
        return batchBody(BATCH_ID, INSTANCE,
                List.of(event(EVENT_ID, "node-1", "入口", EVENT_TIME, "RUNNING")));
    }

    private void assertBadQuery(String uri) throws Exception {
        mockMvc.perform(withToken(get(uri), OPS))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("BAD_QUERY"));
    }
}
