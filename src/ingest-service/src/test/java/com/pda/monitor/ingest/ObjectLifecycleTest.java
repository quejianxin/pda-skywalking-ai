package com.pda.monitor.ingest;

import com.pda.monitor.ingest.error.ApiException;
import com.pda.monitor.ingest.error.ErrorCode;
import com.pda.monitor.ingest.service.ObjectService;
import com.pda.monitor.ingest.service.RetentionService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.MvcResult;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

import static org.hamcrest.Matchers.containsString;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 证据包上传、下载审计、校验、过期与清理。
 */
class ObjectLifecycleTest extends ApiTestSupport {

    private static final String BATCH_ID = "dddddddd-dddd-4ddd-8ddd-dddddddddddd";
    private static final String EVENT_ID = "eeeeeeee-eeee-4eee-8eee-eeeeeeeeeeee";
    private static final String KEY_BASE = "instance-1/20260101/";

    @Autowired
    private RetentionService retentionService;

    @Autowired
    private ObjectService objectService;

    @Test
    void missingContentLengthIsRejected() {
        ApiException ex = assertThrows(ApiException.class, () -> objectService.upload(
                KEY_BASE + "no-length.jfr", sha256(new byte[0]), -1, InputStream.nullInputStream()));
        org.assertj.core.api.Assertions.assertThat(ex.code()).isEqualTo(ErrorCode.BAD_BATCH);
    }

    @Test
    void uploadAndDownloadAreAudited() throws Exception {
        String key = KEY_BASE + "audit.jfr";
        byte[] body = "evidence-payload".getBytes(StandardCharsets.UTF_8);
        String checksum = sha256(body);

        uploadObject(key, body, checksum, COLLECTOR)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.objectKey").value(key))
                .andExpect(jsonPath("$.checksum").value(checksum));

        downloadObject(key, OPS)
                .andExpect(status().isOk())
                .andExpect(content().bytes(body));

        mockMvc.perform(withToken(get("/evidence?view=DOWNLOAD_AUDIT").param("objectKey", key), OPS))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(1))
                .andExpect(jsonPath("$.items[0].objectKey").value(key))
                .andExpect(jsonPath("$.items[0].downloaderId").value("ops"));
    }

    @Test
    void sameContentReuploadDoesNotRewrite() throws Exception {
        String key = KEY_BASE + "same-content.jfr";
        byte[] body = "same-bytes".getBytes(StandardCharsets.UTF_8);
        String checksum = sha256(body);

        MvcResult first = uploadObject(key, body, checksum, COLLECTOR)
                .andExpect(status().isOk())
                .andReturn();
        long uploadedAt = objectMapper.readTree(first.getResponse().getContentAsString())
                .get("objectUploadTime").asLong();

        uploadObject(key, body, checksum, COLLECTOR)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.objectUploadTime").value(uploadedAt));
    }

    @Test
    void checksumMismatchIsRejected() throws Exception {
        byte[] body = "checksum-body".getBytes(StandardCharsets.UTF_8);

        uploadObject(KEY_BASE + "bad-checksum.jfr", body, sha256("other".getBytes(StandardCharsets.UTF_8)), COLLECTOR)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("CHECKSUM_MISMATCH"));

        uploadObject(KEY_BASE + "bad-format.jfr", body, "ABC", COLLECTOR)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("CHECKSUM_MISMATCH"));
    }

    @Test
    void oversizedObjectIsRejected() throws Exception {
        byte[] body = new byte[4096];
        uploadObject(KEY_BASE + "too-large.jfr", body, sha256(body), COLLECTOR)
                .andExpect(status().isPayloadTooLarge())
                .andExpect(jsonPath("$.code").value("OBJECT_TOO_LARGE"));
    }

    @Test
    void sensitiveContentIsRejected() throws Exception {
        byte[] body = "password=abc".getBytes(StandardCharsets.UTF_8);
        uploadObject(KEY_BASE + "sensitive.jfr", body, sha256(body), COLLECTOR)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("SENSITIVE_CONTENT"));
    }

    @Test
    void unencodedMultiSegmentKeyIsRejected() throws Exception {
        byte[] body = "raw-key".getBytes(StandardCharsets.UTF_8);
        mockMvc.perform(withToken(put("/evidence/objects/instance-1/20260101/raw.jfr")
                        .param("checksum", sha256(body))
                        .contentType("application/octet-stream")
                        .content(body), COLLECTOR))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("BAD_BATCH"));
    }

    @Test
    void missingObjectCannotBeDownloaded() throws Exception {
        downloadObject(KEY_BASE + "missing.jfr", OPS)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("OBJECT_EXPIRED"));
    }

    @Test
    void expiredBatchDeletesObjectAndBlocksDownload() throws Exception {
        String key = KEY_BASE + "expired.jfr";
        byte[] body = "expiring".getBytes(StandardCharsets.UTF_8);
        String checksum = sha256(body);
        uploadObject(key, body, checksum, COLLECTOR).andExpect(status().isOk());

        Map<String, Object> event = event(EVENT_ID, "node-obj", "导出", EVENT_TIME, "COMPLETED");
        event.put("payloadRef", key);
        event.put("checksum", checksum);
        postBatch(batchBody(BATCH_ID, INSTANCE, List.of(event)), COLLECTOR)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.batchStatus").value("PERSISTED"));

        jdbc.update("UPDATE ingest_batch SET retain_until = ? WHERE batch_id = ?", 1L, BATCH_ID);
        retentionService.runCleanup(System.currentTimeMillis());

        String statusValue = jdbc.queryForObject(
                "SELECT status FROM ingest_batch WHERE batch_id = ?", String.class, BATCH_ID);
        org.assertj.core.api.Assertions.assertThat(statusValue).isEqualTo("EXPIRED");

        downloadObject(key, OPS)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("OBJECT_EXPIRED"));

        mockMvc.perform(withToken(get("/evidence/stats"), OPS))
                .andExpect(jsonPath("$.cleanedObjectCount").value(1));
    }

    @Test
    void orphanObjectIsCleaned() throws Exception {
        String key = KEY_BASE + "orphan.jfr";
        byte[] body = "orphan".getBytes(StandardCharsets.UTF_8);
        uploadObject(key, body, sha256(body), COLLECTOR).andExpect(status().isOk());

        jdbc.update("UPDATE ingest_object SET uploaded_at = ? WHERE object_key = ?", 1L, key);
        retentionService.runCleanup(System.currentTimeMillis());

        mockMvc.perform(withToken(get("/evidence/stats"), OPS))
                .andExpect(jsonPath("$.cleanedObjectCount").value(1));
        downloadObject(key, OPS)
                .andExpect(status().isBadRequest());
    }

    @Test
    void payloadReferenceChecksumMustMatchObject() throws Exception {
        String key = KEY_BASE + "ref-mismatch.jfr";
        byte[] body = "real-content".getBytes(StandardCharsets.UTF_8);
        uploadObject(key, body, sha256(body), COLLECTOR).andExpect(status().isOk());

        Map<String, Object> event = event(EVENT_ID, "node-obj", "导出", EVENT_TIME, "COMPLETED");
        event.put("payloadRef", key);
        event.put("checksum", sha256("other-content".getBytes(StandardCharsets.UTF_8)));

        postBatch(batchBody(BATCH_ID, INSTANCE, List.of(event)), COLLECTOR)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.details.rejectedEvents[0].eventId").value(EVENT_ID))
                .andExpect(jsonPath("$.details.rejectedEvents[0].reason", containsString("checksum")));

        Integer events = jdbc.queryForObject("SELECT COUNT(*) FROM ingest_event", Integer.class);
        org.assertj.core.api.Assertions.assertThat(events).isZero();
    }
}
