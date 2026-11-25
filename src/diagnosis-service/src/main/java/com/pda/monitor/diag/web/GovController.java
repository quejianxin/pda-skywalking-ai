package com.pda.monitor.diag.web;

import com.pda.monitor.diag.gov.AuditLog;
import com.pda.monitor.diag.gov.AuthService;
import com.pda.monitor.diag.gov.ConfigApprovalStore;
import com.pda.monitor.diag.gov.ConfigRegistry;
import com.pda.monitor.diag.gov.EvaluationService;
import com.pda.monitor.diag.gov.KeyReferenceStore;
import com.pda.monitor.diag.gov.QuotaGuard;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.Map;

/**
 * 治理接口（M4）：配置视图、密钥引用、配置审批、审计、配额与评测。
 *
 * <p>主体从鉴权拦截器取得；未启用令牌时为本机管理员。审计与跨租户配额仅管理员可见。</p>
 */
@RestController
public class GovController {

    private static final int MAX_AUDIT = 500;
    private static final int DEFAULT_AUDIT = 100;

    private final ConfigRegistry configRegistry;
    private final ConfigApprovalStore approvalStore;
    private final KeyReferenceStore keyStore;
    private final AuditLog auditLog;
    private final QuotaGuard quotaGuard;
    private final EvaluationService evaluationService;
    private final AuthService authService;

    public GovController(ConfigRegistry configRegistry, ConfigApprovalStore approvalStore,
                         KeyReferenceStore keyStore, AuditLog auditLog, QuotaGuard quotaGuard,
                         EvaluationService evaluationService, AuthService authService) {
        this.configRegistry = configRegistry;
        this.approvalStore = approvalStore;
        this.keyStore = keyStore;
        this.auditLog = auditLog;
        this.quotaGuard = quotaGuard;
        this.evaluationService = evaluationService;
        this.authService = authService;
    }

    /** 当前生效配置与鉴权模式。 */
    @GetMapping("/diagnosis/gov/config")
    public Map<String, String> config(
            @RequestAttribute(name = AuthInterceptor.PRINCIPAL_ATTRIBUTE, required = false)
            AuthService.Principal principal) {
        AuthService.Principal current = principalOf(principal);
        return Map.of("route", configRegistry.currentRoute(),
                "model", configRegistry.currentModel(),
                "collectStrategy", configRegistry.currentCollectStrategy(),
                "authMode", authService.mode(),
                "tenant", current.tenant(),
                "env", current.env());
    }

    /** 密钥引用列表：管理员可跨租户查看，其他角色只看本租户。 */
    @GetMapping("/diagnosis/gov/keys")
    public List<KeyReferenceStore.KeyRef> keys(
            @RequestAttribute(name = AuthInterceptor.PRINCIPAL_ATTRIBUTE, required = false)
            AuthService.Principal principal) {
        AuthService.Principal current = principalOf(principal);
        return keyStore.list(current.tenant(), isAdmin(current));
    }

    /** 登记密钥引用（只存环境变量名，不读取明文）。 */
    @PostMapping("/diagnosis/gov/keys")
    public KeyReferenceStore.KeyRef registerKey(@RequestBody Map<String, String> request,
                                                @RequestAttribute(name = AuthInterceptor.PRINCIPAL_ATTRIBUTE, required = false)
                                                AuthService.Principal principal) {
        try {
            return keyStore.register(principalOf(principal).tenant(), request.get("refId"),
                    request.get("provider"), request.get("envVar"));
        } catch (IllegalArgumentException exception) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, exception.getMessage());
        }
    }

    @GetMapping("/diagnosis/gov/config-requests")
    public List<ConfigApprovalStore.ChangeRequest> configRequests() {
        return approvalStore.list();
    }

    /** 提交配置变更申请（PENDING）。 */
    @PostMapping("/diagnosis/gov/config-requests")
    public ConfigApprovalStore.ChangeRequest createConfigRequest(
            @RequestBody Map<String, String> request,
            @RequestAttribute(name = AuthInterceptor.PRINCIPAL_ATTRIBUTE, required = false)
            AuthService.Principal principal) {
        try {
            return approvalStore.create(request.get("route"), request.get("model"),
                    principalOf(principal).name());
        } catch (IllegalArgumentException exception) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, exception.getMessage());
        }
    }

    @PostMapping("/diagnosis/gov/config-requests/{requestId}/approve")
    public ConfigApprovalStore.ChangeRequest approveConfigRequest(
            @PathVariable String requestId,
            @RequestAttribute(name = AuthInterceptor.PRINCIPAL_ATTRIBUTE, required = false)
            AuthService.Principal principal) {
        return decideConfigRequest(requestId, principal, null, true);
    }

    @PostMapping("/diagnosis/gov/config-requests/{requestId}/reject")
    public ConfigApprovalStore.ChangeRequest rejectConfigRequest(
            @PathVariable String requestId,
            @RequestBody(required = false) Map<String, String> request,
            @RequestAttribute(name = AuthInterceptor.PRINCIPAL_ATTRIBUTE, required = false)
            AuthService.Principal principal) {
        return decideConfigRequest(requestId, principal,
                request == null ? null : request.get("note"), false);
    }

    /** 审计日志：仅管理员可读。 */
    @GetMapping("/diagnosis/gov/audit")
    public List<AuditLog.Entry> audit(
            @RequestParam(defaultValue = "" + DEFAULT_AUDIT) int limit,
            @RequestAttribute(name = AuthInterceptor.PRINCIPAL_ATTRIBUTE, required = false)
            AuthService.Principal principal) {
        requireAdmin(principal, "审计日志仅管理员可读");
        return auditLog.list(Math.max(1, Math.min(limit, MAX_AUDIT)));
    }

    /** 本租户配额状态。 */
    @GetMapping("/diagnosis/gov/quota")
    public QuotaGuard.State quota(
            @RequestAttribute(name = AuthInterceptor.PRINCIPAL_ATTRIBUTE, required = false)
            AuthService.Principal principal) {
        return quotaGuard.state(principalOf(principal).tenant());
    }

    /** 全部租户配额状态：仅管理员可读。 */
    @GetMapping("/diagnosis/gov/quota/all")
    public List<QuotaGuard.State> allQuotas(
            @RequestAttribute(name = AuthInterceptor.PRINCIPAL_ATTRIBUTE, required = false)
            AuthService.Principal principal) {
        requireAdmin(principal, "跨租户配额仅管理员可读");
        return quotaGuard.listStates();
    }

    /** 规则评测（M4）：内置黄金样本回归，确定性、不依赖外部服务。 */
    @PostMapping("/diagnosis/eval/run")
    public EvaluationService.EvaluationReport runEvaluation() {
        return evaluationService.run();
    }

    private ConfigApprovalStore.ChangeRequest decideConfigRequest(String requestId,
                                                                  AuthService.Principal principal,
                                                                  String note, boolean approve) {
        String decidedBy = principalOf(principal).name();
        try {
            return approve ? approvalStore.approve(requestId, decidedBy)
                    : approvalStore.reject(requestId, decidedBy, note);
        } catch (IllegalArgumentException exception) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, exception.getMessage());
        } catch (IllegalStateException exception) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, exception.getMessage());
        }
    }

    private void requireAdmin(AuthService.Principal principal, String message) {
        if (!isAdmin(principalOf(principal))) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, message);
        }
    }

    private static boolean isAdmin(AuthService.Principal principal) {
        return AuthService.ROLE_ADMIN.equals(principal.role());
    }

    private static AuthService.Principal principalOf(AuthService.Principal principal) {
        return principal == null
                ? new AuthService.Principal("local", AuthService.ROLE_ADMIN,
                AuthService.LOCAL_TENANT, AuthService.LOCAL_ENV)
                : principal;
    }
}
