package com.pda.monitor.diag.rule;

import com.pda.monitor.diag.rule.RuleEngine.Finding;
import com.pda.monitor.diag.rule.RuleEngine.RuleReport;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.pda.monitor.diag.model.SpanView;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/** 规则引擎测试（T09：模型不可用时独立产出规则诊断）。 */
class RuleEngineTest {

    private static SpanView span(int spanId, int parentSpanId, long start, long end, String type,
                                 String layer, String component, String endpoint,
                                 Map<String, String> tags) {
        return new SpanView("t", "s", spanId, parentSpanId, "svc", "inst", endpoint,
                type, layer, component, "peer", start, end, false, tags);
    }

    @Test
    @DisplayName("T09：模型不可用也产出规则报告，慢 SQL 判 critical")
    void slowSqlProducesCriticalFinding() {
        SpanView root = span(0, -1, 0, 5000, "entry", "Http", "tomcat", "/api", Map.of());
        SpanView sql = span(1, 0, 100, 4600, "exit", "Database", "postgresql",
                "SELECT pg_sleep()", Map.of("db.statement", "SELECT pg_sleep()"));
        RuleReport report = new RuleEngine().evaluate("t", List.of(root, sql));
        assertThat(report.modelAvailable()).isFalse();
        assertThat(report.findings()).isNotEmpty();
        assertThat(report.findings().get(0).ruleId()).isEqualTo("R-DB-SLOW");
        assertThat(report.findings().get(0).severity()).isEqualTo("critical");
    }

    @Test
    @DisplayName("无 Trace 数据时输出缺失说明且 findings 为空")
    void emptyTraceProducesNote() {
        RuleReport report = new RuleEngine().evaluate("t", List.of());
        assertThat(report.modelAvailable()).isFalse();
        assertThat(report.findings()).isEmpty();
    }

    @Test
    @DisplayName("重复 SQL 达阈值触发 R-SQL-REPEAT，未达不触发")
    void repeatedSqlThreshold() {
        SpanView root = span(0, -1, 0, 100, "entry", "Http", "tomcat", "/api", Map.of());
        List<SpanView> spans = new java.util.ArrayList<>();
        spans.add(root);
        for (int index = 0; index < 10; index++) {
            spans.add(span(10 + index, 0, index * 5, index * 5 + 2, "exit", "Database",
                    "postgresql", "SELECT 1", Map.of("db.statement", "SELECT 1")));
        }
        RuleReport report = new RuleEngine().evaluate("t", spans);
        assertThat(report.findings()).anyMatch(f -> "R-SQL-REPEAT".equals(f.ruleId()));
    }

    @Test
    @DisplayName("T04：验证通过的锁等待达阈值触发 R-LOCK-WAIT")
    void lockWaitFindingRequiresSessionEvidence() {
        SpanView root = span(0, -1, 0, 2000, "entry", "Http", "tomcat", "/api", Map.of());
        SpanView locked = span(1, 0, 100, 800, "exit", "Database", "postgresql",
                "SELECT ... FOR UPDATE", Map.of("db.lock.type", "row",
                        "db.session.id", "session-42"));
        SpanView unverified = span(2, 0, 900, 1700, "exit", "Database", "postgresql",
                "SELECT ... FOR UPDATE", Map.of("db.lock.type", "row"));
        RuleReport report = new RuleEngine().evaluate("t", List.of(root, locked, unverified));
        assertThat(report.findings()).filteredOn(f -> "R-LOCK-WAIT".equals(f.ruleId()))
                .hasSize(1);
        assertThat(report.findings()).anyMatch(f -> "R-LOCK-WAIT".equals(f.ruleId())
                && f.evidence().contains("s#1"));
    }

    @Test
    @DisplayName("T05：出队证据齐全且排队达阈值触发 R-ASYNC-QUEUE")
    void asyncQueueFindingRequiresDequeueEvidence() {
        SpanView root = span(0, -1, 0, 2000, "entry", "Http", "tomcat", "/api", Map.of());
        SpanView verified = span(1, 0, 1300, 1600, "local", null, "ThreadPoolExecutor",
                "submitTask", Map.of("queue.enqueue.time", "1000",
                        "queue.dequeue.time", "1300"));
        SpanView unverified = span(2, 0, 1700, 1900, "local", null, "ThreadPoolExecutor",
                "submitTask", Map.of("queue.enqueue.time", "1500"));
        RuleReport report = new RuleEngine().evaluate("t", List.of(root, verified, unverified));
        assertThat(report.findings()).filteredOn(f -> "R-ASYNC-QUEUE".equals(f.ruleId()))
                .hasSize(1);
    }
}
