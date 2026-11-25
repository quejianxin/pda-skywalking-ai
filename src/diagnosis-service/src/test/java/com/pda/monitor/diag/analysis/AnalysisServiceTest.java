package com.pda.monitor.diag.analysis;

import com.pda.monitor.diag.gov.ConfigRegistry;
import com.pda.monitor.diag.gov.QuotaGuard;
import com.pda.monitor.diag.gov.SqlSanitizer;
import com.pda.monitor.diag.model.SpanView;
import com.pda.monitor.diag.rule.RuleEngine;
import com.pda.monitor.diag.source.OapClient;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** M3 异步分析、受限模型调查与告警测试。 */
class AnalysisServiceTest {

    private static SpanView span(int spanId, int parentSpanId, long start, long end,
                                 String type, String layer, String component,
                                 Map<String, String> tags) {
        return new SpanView("trace-1", "seg-1", spanId, parentSpanId, "svc", "inst",
                "SELECT ...", type, layer, component, "db", start, end, false, tags);
    }

    private static List<SpanView> slowSqlSpans() {
        return List.of(
                span(0, -1, 0, 5000, "entry", "Http", "tomcat", Map.of()),
                span(1, 0, 100, 4600, "exit", "Database", "postgresql",
                        Map.of("db.statement", "SELECT * FROM orders WHERE id = '123'")));
    }

    private static AnalysisService serviceWith(OapClient oap, AlertStore alerts) {
        SqlSanitizer sanitizer = new SqlSanitizer();
        ModelInvestigator investigator = new ModelInvestigator(new QuotaGuard(10, 10), "", "");
        return new AnalysisService(oap, new RuleEngine(), investigator, alerts, sanitizer,
                new QuotaGuard(10, 10), new ConfigRegistry());
    }

    @Test
    @DisplayName("T09：模型不可用时异步任务仍产出规则报告并登记 critical 告警")
    void asyncRunProducesRuleReportWithoutModel() throws Exception {
        OapClient oap = mock(OapClient.class);
        when(oap.fetchSpans("trace-1")).thenReturn(slowSqlSpans());
        AlertStore alerts = new AlertStore();
        AnalysisService service = serviceWith(oap, alerts);

        AnalysisService.AnalysisJob queued = service.start("trace-1", "tenant-1");
        assertThat(queued.status()).isEqualTo(AnalysisService.STATUS_QUEUED);

        AnalysisService.AnalysisJob done = awaitFinished(service, queued.jobId());
        assertThat(done.status()).isEqualTo(AnalysisService.STATUS_SUCCEEDED);
        assertThat(done.report().ruleReport().findings())
                .anyMatch(finding -> "R-DB-SLOW".equals(finding.ruleId()));
        assertThat(done.report().investigation().available()).isFalse();
        assertThat(done.report().investigation().note()).contains("未配置模型端点");
        assertThat(alerts.list("tenant-1", false, 10)).isNotEmpty();
        assertThat(alerts.list("tenant-1", false, 10).get(0).traceId()).isEqualTo("trace-1");
        assertThat(alerts.list("tenant-2", false, 10)).isEmpty();
        assertThat(alerts.list("tenant-2", true, 10)).isNotEmpty();
    }

    @Test
    @DisplayName("traceId 为空时拒绝提交")
    void startRejectsBlankTraceId() {
        AnalysisService service = serviceWith(mock(OapClient.class), new AlertStore());
        assertThatThrownBy(() -> service.start(" ", "tenant-1"))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @DisplayName("每日运行配额用尽时拒绝提交")
    void startRejectsWhenQuotaExhausted() {
        OapClient oap = mock(OapClient.class);
        when(oap.fetchSpans("trace-1")).thenReturn(slowSqlSpans());
        SqlSanitizer sanitizer = new SqlSanitizer();
        AnalysisService service = new AnalysisService(oap, new RuleEngine(),
                new ModelInvestigator(new QuotaGuard(10, 10), "", ""), new AlertStore(),
                sanitizer, new QuotaGuard(1, 10), new ConfigRegistry());
        service.start("trace-1", "tenant-1");
        assertThatThrownBy(() -> service.start("trace-1", "tenant-1"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("已用尽");
    }

    @Test
    @DisplayName("人工反馈：非法评价拒绝，合法评价可查询")
    void feedbackValidated() {
        OapClient oap = mock(OapClient.class);
        when(oap.fetchSpans("trace-1")).thenReturn(slowSqlSpans());
        AnalysisService service = serviceWith(oap, new AlertStore());
        AnalysisService.AnalysisJob job = service.start("trace-1", "tenant-1");

        assertThatThrownBy(() -> service.feedback(job.jobId(), "great", null, "tenant-1", false))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.feedback("missing", "useful", null, "tenant-1", false))
                .isInstanceOf(IllegalArgumentException.class);
        AnalysisService.Feedback feedback =
                service.feedback(job.jobId(), "useful", "定位准确", "tenant-1", false);
        assertThat(feedback.rating()).isEqualTo("useful");
        assertThat(service.feedbackList("tenant-1", false)).hasSize(1);
        assertThat(service.feedbackList("tenant-2", false)).isEmpty();
    }

    @Test
    @DisplayName("租户隔离：跨租户查询、反馈与告警确认均不可见")
    void tenantIsolation() {
        OapClient oap = mock(OapClient.class);
        when(oap.fetchSpans("trace-1")).thenReturn(slowSqlSpans());
        AlertStore alerts = new AlertStore();
        AnalysisService service = serviceWith(oap, alerts);
        AnalysisService.AnalysisJob job = service.start("trace-1", "tenant-1");

        assertThat(service.get(job.jobId(), "tenant-2", false)).isNull();
        assertThat(service.get(job.jobId(), "tenant-1", false)).isNotNull();
        assertThat(service.list("tenant-2", false)).isEmpty();
        assertThatThrownBy(() -> service.feedback(job.jobId(), "useful", null, "tenant-2", false))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(alerts.acknowledge("missing", "tenant-2", false)).isNull();
    }

    @Test
    @DisplayName("告警确认：未知告警返回空")
    void alertAcknowledge() {
        AlertStore alerts = new AlertStore();
        alerts.record("job-1", "tenant-1", new RuleEngine.RuleReport("trace-1", false, null,
                List.of(new RuleEngine.Finding("R-DB-SLOW", "critical", "慢 SQL", "细节",
                        List.of("seg-1#1")))));
        AlertStore.Alert alert = alerts.list("tenant-1", false, 10).get(0);
        assertThat(alerts.acknowledge("missing", "tenant-1", false)).isNull();
        assertThat(alerts.acknowledge(alert.alertId(), "tenant-1", false).acknowledged()).isTrue();
        // 重复确认幂等，仍返回告警而非 404。
        assertThat(alerts.acknowledge(alert.alertId(), "tenant-1", false).acknowledged()).isTrue();
    }

    @Test
    @DisplayName("受限提示词只含规则结论与脱敏 SQL 模板")
    void promptContainsOnlySanitizedEvidence() {
        RuleEngine.RuleReport report = new RuleEngine.RuleReport("trace-1", false, null,
                List.of(new RuleEngine.Finding("R-DB-SLOW", "critical", "慢 SQL", "耗时 900ms",
                        List.of("seg-1#1"))));
        String prompt = ModelInvestigator.buildPrompt(report,
                List.of("SELECT * FROM orders WHERE id = '?'"));
        assertThat(prompt).contains("R-DB-SLOW").contains("SELECT * FROM orders WHERE id = '?'");
        assertThat(prompt).doesNotContain("seg-1#1").doesNotContain("耗时 900ms");
    }

    @Test
    @DisplayName("模型响应解析：提取 choices[0].message.content")
    void extractContentFromOpenAiResponse() {
        String body = "{\"choices\":[{\"message\":{\"content\":\"结论：慢 SQL\"}}]}";
        assertThat(ModelInvestigator.extractContent(body)).isEqualTo("结论：慢 SQL");
    }

    private static AnalysisService.AnalysisJob awaitFinished(AnalysisService service, String jobId)
            throws InterruptedException {
        for (int attempt = 0; attempt < 100; attempt++) {
            AnalysisService.AnalysisJob job = service.get(jobId, "tenant-1", false);
            if (job != null && !AnalysisService.STATUS_QUEUED.equals(job.status())
                    && !AnalysisService.STATUS_RUNNING.equals(job.status())) {
                return job;
            }
            Thread.sleep(20);
        }
        throw new AssertionError("分析任务在超时前未完成");
    }
}
