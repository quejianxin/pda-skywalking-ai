package com.pda.monitor.diag.evidence;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** 证据校验器测试（T10：拒绝不存在或越界的证据 ID）。 */
class IngestClientTest {

    @Test
    @DisplayName("T10：非法形态的事件 ID 直接拒绝，不发请求")
    void malformedEventIdRejected() {
        IngestClient client = new IngestClient("http://localhost:1", "stub");
        assertThat(client.checkEvent(null).valid()).isFalse();
        assertThat(client.checkEvent("").valid()).isFalse();
        assertThat(client.checkEvent("../../etc/passwd").valid()).isFalse();
        assertThat(client.checkEvent("x".repeat(65)).valid()).isFalse();
        assertThat(client.checkEvent("枚举".repeat(20)).valid()).isFalse();
    }

    @Test
    @DisplayName("T10：合法形态但不存在的事件 ID 返回不存在")
    void unknownEventIdReturnsNotFound() {
        // 不连真实 ingest：查询失败也归为"不可用"而非 valid。
        IngestClient client = new IngestClient("http://localhost:1", "stub");
        IngestClient.EvidenceCheck check = client.checkEvent("0123456789abcdef");
        assertThat(check.valid()).isFalse();
        assertThat(check.reason()).isNotBlank();
    }
}
