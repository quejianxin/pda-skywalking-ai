package com.pda.monitor.diag.web;

import com.pda.monitor.diag.gov.AuditLog;
import com.pda.monitor.diag.gov.AuthService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.HandlerInterceptor;

import java.io.IOException;

/**
 * 鉴权与审计拦截器（M4）：诊断接口统一校验 Bearer 令牌并记录审计。
 *
 * <p>未配置令牌时进入本机开发模式（全部请求视为本机管理员），
 * 健康检查与静态页面不拦截。拒绝请求同样写入审计。</p>
 */
@Component
public class AuthInterceptor implements HandlerInterceptor {

    public static final String PRINCIPAL_ATTRIBUTE = "pdaPrincipal";

    private static final String START_ATTRIBUTE = "pdaRequestStart";
    private static final String HEALTH_PATH = "/diagnosis/health";
    private static final String API_PREFIX = "/diagnosis/";

    private final AuthService authService;
    private final AuditLog auditLog;

    public AuthInterceptor(AuthService authService, AuditLog auditLog) {
        this.authService = authService;
        this.auditLog = auditLog;
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response,
                             Object handler) throws IOException {
        if (!guarded(request.getRequestURI())) {
            return true;
        }
        long startedAt = System.currentTimeMillis();
        request.setAttribute(START_ATTRIBUTE, startedAt);
        if (!authService.enabled()) {
            request.setAttribute(PRINCIPAL_ATTRIBUTE, authService.localPrincipal());
            return true;
        }
        AuthService.Principal principal =
                authService.authenticate(request.getHeader("Authorization"));
        if (principal == null) {
            recordAudit(request, null, 401, startedAt);
            writeError(response, 401, "UNAUTHENTICATED", "缺少或未知的 Bearer 令牌");
            return false;
        }
        String required = authService.requiredRole(request.getMethod(), request.getRequestURI());
        if (!authService.permits(principal, required)) {
            recordAudit(request, principal, 403, startedAt);
            writeError(response, 403, "FORBIDDEN", "当前角色无权执行该操作");
            return false;
        }
        request.setAttribute(PRINCIPAL_ATTRIBUTE, principal);
        return true;
    }

    @Override
    public void afterCompletion(HttpServletRequest request, HttpServletResponse response,
                                Object handler, Exception exception) {
        if (!guarded(request.getRequestURI())) {
            return;
        }
        Object attribute = request.getAttribute(PRINCIPAL_ATTRIBUTE);
        AuthService.Principal principal =
                attribute instanceof AuthService.Principal value ? value : null;
        Object startedAt = request.getAttribute(START_ATTRIBUTE);
        long start = startedAt instanceof Long value ? value : System.currentTimeMillis();
        recordAudit(request, principal, response.getStatus(), start);
    }

    private boolean guarded(String path) {
        return path != null && path.startsWith(API_PREFIX) && !HEALTH_PATH.equals(path);
    }

    private void recordAudit(HttpServletRequest request, AuthService.Principal principal,
                             int status, long startedAt) {
        auditLog.record(new AuditLog.Entry(System.currentTimeMillis(), request.getMethod(),
                request.getRequestURI(),
                principal == null ? "anonymous" : principal.name(),
                principal == null ? "-" : principal.role(),
                principal == null ? "-" : principal.tenant(),
                principal == null ? "-" : principal.env(),
                status, Math.max(0, System.currentTimeMillis() - startedAt)));
    }

    private static void writeError(HttpServletResponse response, int status, String code,
                                   String message) throws IOException {
        response.setStatus(status);
        response.setContentType("application/json;charset=UTF-8");
        response.getWriter().write(
                "{\"code\":\"%s\",\"message\":\"%s\",\"details\":{}}".formatted(code, message));
    }
}
