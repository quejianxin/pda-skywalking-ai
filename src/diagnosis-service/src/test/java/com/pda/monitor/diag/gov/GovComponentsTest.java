package com.pda.monitor.diag.gov;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** T16/T17/T18 治理组件测试。 */
class GovComponentsTest {

    @Test
    @DisplayName("T16：SQL 字面量（字符串/数字）脱敏为占位符")
    void sqlLiteralsSanitized() {
        SqlSanitizer sanitizer = new SqlSanitizer();
        SqlSanitizer.SanitizeResult result =
                sanitizer.sanitize("SELECT * FROM orders WHERE name = '张三' AND amount > 199.5");
        assertThat(result.changed()).isTrue();
        assertThat(result.sanitized()).isEqualTo("SELECT * FROM orders WHERE name = '?' AND amount > ?");
        assertThat(result.removedLiterals()).contains("'张三'", "199.5");
        // 纯占位符模板（无字面量）不再变化。
        assertThat(sanitizer.sanitize("SELECT ? FROM t WHERE x = ?").changed()).isFalse();
    }

    @Test
    @DisplayName("T17：运行冻结配置后切换路由，运行内快照不变")
    void frozenConfigUnaffectedBySwitch() {
        ConfigRegistry registry = new ConfigRegistry();
        ConfigRegistry.DiagRun run = registry.createRun("trace-1");
        registry.switchRoute("new-route", "gpt-x");
        ConfigRegistry.DiagRun after = registry.getRun(run.runId());
        assertThat(after.frozen().route()).isEqualTo(run.frozen().route());
        assertThat(after.frozen().model()).isEqualTo(run.frozen().model());
        assertThat(registry.currentRoute()).isEqualTo("new-route");
    }

    @Test
    @DisplayName("T18：无构建注入时明确标 unknown，不虚构匹配")
    void missingBuildShaReportedAsUnknown() {
        BuildShaMapper mapper = new BuildShaMapper();
        BuildShaMapper.BuildInfo info = mapper.current("diagnosis-service");
        if (System.getenv("PDA_BUILD_SHA") == null) {
            assertThat(info.matched()).isFalse();
            assertThat(info.note()).contains("未注入");
        } else {
            assertThat(info.matched()).isTrue();
        }
    }
}
