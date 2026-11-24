package com.pda.monitor.ingest;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

/**
 * 接口测试基类：统一令牌、请求构造、数据库复位与对象键编码。
 */
@SpringBootTest
@AutoConfigureMockMvc
abstract class ApiTestSupport {

    protected static final String COLLECTOR = "test-collector-token";
    protected static final String OPS = "test-ops-token";
    protected static final String INSTANCE = "instance-1";
    protected static final long EVENT_TIME = 1_700_000_000_000L;

    @Autowired
    protected MockMvc mockMvc;

    @Autowired
    protected ObjectMapper objectMapper;

    @Autowired
    protected JdbcTemplate jdbc;

    @BeforeEach
    void resetDatabase() {
        jdbc.update("DELETE FROM ingest_download_audit");
        jdbc.update("DELETE FROM ingest_counter_ledger");
        jdbc.update("DELETE FROM ingest_node_history");
        jdbc.update("DELETE FROM ingest_node_latest");
        jdbc.update("DELETE FROM ingest_event");
        jdbc.update("DELETE FROM ingest_object");
        jdbc.update("DELETE FROM ingest_batch");
    }

    protected MockHttpServletRequestBuilder withToken(MockHttpServletRequestBuilder builder, String token) {
        return builder.header("Authorization", "Bearer " + token);
    }

    protected ResultActions postBatch(String body, String token) throws Exception {
        return mockMvc.perform(withToken(post("/evidence/batches")
                .contentType(MediaType.APPLICATION_JSON)
                .content(body), token));
    }

    protected Map<String, Object> event(String eventId, String nodeId, String eventType,
                                        long occurredAt, String status) {
        Map<String, Object> event = new LinkedHashMap<>();
        event.put("eventId", eventId);
        event.put("nodeId", nodeId);
        event.put("traceId", "TRACE_MISSING");
        event.put("spanId", "TRACE_MISSING");
        event.put("eventType", eventType);
        event.put("occurredAt", occurredAt);
        event.put("status", status);
        return event;
    }

    protected String batchBody(String batchId, String instanceId, List<Map<String, Object>> events) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("batchId", batchId);
        body.put("instanceId", instanceId);
        body.put("exportId", "export-1");
        body.put("events", events);
        body.put("lostCount", 0);
        try {
            return objectMapper.writeValueAsString(body);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("测试请求序列化失败", ex);
        }
    }

    protected ResultActions uploadObject(String objectKey, byte[] content, String checksum, String token)
            throws Exception {
        String rawPath = "/evidence/objects/" + encodeObjectKey(objectKey);
        return mockMvc.perform(withToken(rawUri(put("/evidence/objects/placeholder"), rawPath)
                .param("checksum", checksum)
                .contentType(MediaType.APPLICATION_OCTET_STREAM)
                .content(content), token));
    }

    protected ResultActions downloadObject(String objectKey, String token) throws Exception {
        String rawPath = "/evidence/objects/" + encodeObjectKey(objectKey);
        return mockMvc.perform(withToken(rawUri(get("/evidence/objects/placeholder"), rawPath), token));
    }

    protected MockHttpServletRequestBuilder rawUri(MockHttpServletRequestBuilder builder, String rawPath) {
        return builder.with(request -> {
            ((MockHttpServletRequest) request).setRequestURI(rawPath);
            return request;
        });
    }

    protected String encodeObjectKey(String objectKey) {
        StringBuilder encoded = new StringBuilder();
        for (byte value : objectKey.getBytes(StandardCharsets.UTF_8)) {
            int ch = value & 0xff;
            boolean unreserved = (ch >= 'A' && ch <= 'Z') || (ch >= 'a' && ch <= 'z')
                    || (ch >= '0' && ch <= '9') || ch == '-' || ch == '.' || ch == '_' || ch == '~';
            if (unreserved) {
                encoded.append((char) ch);
            } else {
                encoded.append('%').append(Character.forDigit(ch >> 4, 16)).append(Character.forDigit(ch & 0x0f, 16));
            }
        }
        return encoded.toString();
    }

    protected String sha256(byte[] content) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(content));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("测试环境不支持 SHA-256", ex);
        }
    }

    protected void insertReceivedBatch(String batchId) {
        long now = System.currentTimeMillis();
        jdbc.update("INSERT INTO ingest_batch (batch_id, instance_id, export_id, lost_count, coverage_range, "
                        + "status, accepted_count, skipped_count, failed_count, rejected_events, reject_reason, "
                        + "received_at, finished_at, retain_until) "
                        + "VALUES (?, ?, NULL, 0, NULL, 'RECEIVED', 0, 0, 0, '[]', NULL, ?, NULL, ?)",
                batchId, INSTANCE, now, now + 604_800_000L);
    }
}
