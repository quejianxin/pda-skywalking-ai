package com.pda.monitor.diag.gov;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.pda.monitor.diag.rule.RuleEngine;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** M4 治理组件测试：RBAC、配额熔断、密钥引用、配置审批与评测。 */
class GovernanceTest {

    @Test
    @DisplayName("RBAC：令牌映射主体，角色分级与路径最低角色")
    void authServiceMapsTokensAndRoles() {
        AuthService auth = new AuthService("admin-token:admin:t1:prod,view-token:viewer:t2:dev");
        assertThat(auth.mode()).isEqualTo(AuthService.AUTH_ENABLED);
        AuthService.Principal viewer = auth.authenticate("Bearer view-token");
        assertThat(viewer).isNotNull();
        assertThat(viewer.role()).isEqualTo(AuthService.ROLE_VIEWER);
        assertThat(viewer.tenant()).isEqualTo("t2");
        assertThat(viewer.env()).isEqualTo("dev");
        assertThat(auth.authenticate("Bearer unknown")).isNull();
        assertThat(auth.authenticate(null)).isNull();
        assertThat(auth.permits(viewer, AuthService.ROLE_VIEWER)).isTrue();
        assertThat(auth.permits(viewer, AuthService.ROLE_OPERATOR)).isFalse();
        assertThat(auth.requiredRole("GET", "/diagnosis/gov/keys"))
                .isEqualTo(AuthService.ROLE_VIEWER);
        assertThat(auth.requiredRole("POST", "/diagnosis/gov/config-requests/x/approve"))
                .isEqualTo(AuthService.ROLE_ADMIN);
        assertThat(auth.requiredRole("POST", "/diagnosis/analysis/runs"))
                .isEqualTo(AuthService.ROLE_OPERATOR);
        assertThat(auth.requiredRole("POST", "/diagnosis/gov/route"))
                .isEqualTo(AuthService.ROLE_ADMIN);
    }

    @Test
    @DisplayName("PDA_DIAG_TOKENS 非空但非法时启动失败，不静默降级")
    void malformedTokensFailFast() {
        assertThatThrownBy(() -> new AuthService("abc"))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    @DisplayName("未配置令牌时进入本机管理员模式")
    void authServiceDisabledByDefault() {
        AuthService auth = new AuthService("");
        assertThat(auth.mode()).isEqualTo(AuthService.AUTH_DISABLED);
        assertThat(auth.localPrincipal().role()).isEqualTo(AuthService.ROLE_ADMIN);
    }

    @Test
    @DisplayName("配额：每日运行数用尽后拒绝")
    void quotaRejectsAfterLimit() {
        QuotaGuard guard = new QuotaGuard(1, 10);
        assertThat(guard.tryAcquireRun("t1")).isTrue();
        assertThat(guard.tryAcquireRun("t1")).isFalse();
        assertThat(guard.state("t1").note()).contains("已用尽");
    }

    @Test
    @DisplayName("熔断：模型连续失败三次后拒绝调用")
    void circuitOpensAfterRepeatedFailures() {
        QuotaGuard guard = new QuotaGuard(10, 10);
        guard.recordModelFailure("t1");
        guard.recordModelFailure("t1");
        assertThat(guard.isCircuitOpen("t1")).isFalse();
        guard.recordModelFailure("t1");
        assertThat(guard.isCircuitOpen("t1")).isTrue();
        assertThat(guard.tryAcquireModelCall("t1")).isFalse();
    }

    @Test
    @DisplayName("密钥引用：只登记环境变量名，非法名称拒绝")
    void keyReferenceRegistersWithoutReadingSecret() {
        KeyReferenceStore store = new KeyReferenceStore();
        KeyReferenceStore.KeyRef ref = store.register("t1", "provider-a", "openai",
                "PDA_TEST_KEY_ABSENT_XYZ");
        assertThat(ref.configured()).isFalse();
        assertThat(ref.note()).contains("未注入");
        assertThatThrownBy(() -> store.register("t1", "bad id", "openai", "PDA_TEST_KEY"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> store.register("t1", "ref", "openai", "lower_case"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(store.list("t1", false)).hasSize(1);
        assertThat(store.list("t2", false)).isEmpty();
        assertThat(store.list("t2", true)).hasSize(1);
    }

    @Test
    @DisplayName("配置审批：批准后生效，重复处理被拒绝")
    void configApprovalAppliesOnApprove() {
        ConfigRegistry registry = new ConfigRegistry();
        ConfigApprovalStore store = new ConfigApprovalStore(registry);
        ConfigApprovalStore.ChangeRequest request =
                store.create("approved-route", "model-x", "alice");
        assertThat(request.status()).isEqualTo(ConfigApprovalStore.STATUS_PENDING);
        ConfigApprovalStore.ChangeRequest approved = store.approve(request.requestId(), "bob");
        assertThat(approved.status()).isEqualTo(ConfigApprovalStore.STATUS_APPROVED);
        assertThat(registry.currentRoute()).isEqualTo("approved-route");
        assertThatThrownBy(() -> store.reject(request.requestId(), "bob", null))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    @DisplayName("配置审批：驳回不改变当前配置")
    void configApprovalRejectKeepsConfig() {
        ConfigRegistry registry = new ConfigRegistry();
        ConfigApprovalStore store = new ConfigApprovalStore(registry);
        String before = registry.currentRoute();
        ConfigApprovalStore.ChangeRequest request =
                store.create("other-route", null, "alice");
        ConfigApprovalStore.ChangeRequest rejected =
                store.reject(request.requestId(), "bob", "窗口不合适");
        assertThat(rejected.status()).isEqualTo(ConfigApprovalStore.STATUS_REJECTED);
        assertThat(rejected.note()).isEqualTo("窗口不合适");
        assertThat(registry.currentRoute()).isEqualTo(before);
    }

    @Test
    @DisplayName("评测：内置黄金样本全部命中预期规则")
    void evaluationPassesGoldenSamples() {
        EvaluationService.EvaluationReport report = new EvaluationService(new RuleEngine()).run();
        assertThat(report.total()).isEqualTo(5);
        assertThat(report.passed()).isEqualTo(5);
        assertThat(report.passRate()).isEqualTo(100.0);
        assertThat(report.cases()).allMatch(EvaluationService.CaseResult::hit);
    }
}
