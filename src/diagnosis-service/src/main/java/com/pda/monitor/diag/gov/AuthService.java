package com.pda.monitor.diag.gov;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.HashMap;
import java.util.Map;

/**
 * 最小 RBAC（M4）：Bearer 令牌映射为主体（角色、租户、环境）。
 *
 * <p>令牌从 {@code PDA_DIAG_TOKENS} 读取，格式 {@code token:role:tenant:env}，逗号分隔。
 * 令牌只驻留内存，不写日志、不落盘、不返回给调用方。未配置令牌时进入本机开发模式，
 * 全部请求视为本机管理员，状态接口标注 {@code authMode=disabled}。</p>
 */
@Component
public class AuthService {

    /** 请求主体。 */
    public record Principal(String name, String role, String tenant, String env) {}

    public static final String ROLE_VIEWER = "viewer";
    public static final String ROLE_OPERATOR = "operator";
    public static final String ROLE_ADMIN = "admin";
    public static final String AUTH_DISABLED = "disabled";
    public static final String AUTH_ENABLED = "enabled";
    public static final String LOCAL_TENANT = "local";
    public static final String LOCAL_ENV = "local";

    private static final Map<String, Integer> ROLE_RANK = Map.of(
            ROLE_VIEWER, 1, ROLE_OPERATOR, 2, ROLE_ADMIN, 3);
    private static final String BEARER_PREFIX = "Bearer ";

    private final Map<String, Principal> principalsByToken = new HashMap<>();
    private final String mode;

    public AuthService(@Value("${pda.diag.tokens:}") String tokens) {
        parse(tokens);
        this.mode = principalsByToken.isEmpty() ? AUTH_DISABLED : AUTH_ENABLED;
    }

    public boolean enabled() {
        return AUTH_ENABLED.equals(mode);
    }

    public String mode() {
        return mode;
    }

    public Principal localPrincipal() {
        return new Principal("local", ROLE_ADMIN, LOCAL_TENANT, LOCAL_ENV);
    }

    /** 解析 Authorization 头；缺失或未知令牌返回 null。 */
    public Principal authenticate(String authorization) {
        if (authorization == null
                || !authorization.regionMatches(true, 0, BEARER_PREFIX, 0,
                BEARER_PREFIX.length())) {
            return null;
        }
        String token = authorization.substring(BEARER_PREFIX.length()).trim();
        return token.isEmpty() ? null : principalsByToken.get(token);
    }

    /** 角色是否满足最低要求。 */
    public boolean permits(Principal principal, String requiredRole) {
        if (requiredRole == null) {
            return true;
        }
        if (principal == null) {
            return false;
        }
        int actual = ROLE_RANK.getOrDefault(principal.role(), 0);
        int required = ROLE_RANK.getOrDefault(requiredRole, Integer.MAX_VALUE);
        return actual >= required;
    }

    /** 按方法与路径判定最低角色：管理动作（审批、密钥登记、直接切路由）仅 admin。 */
    public String requiredRole(String method, String path) {
        if ("GET".equalsIgnoreCase(method)) {
            return ROLE_VIEWER;
        }
        if (path != null && (path.endsWith("/approve") || path.endsWith("/reject")
                || path.startsWith("/diagnosis/gov/keys")
                || path.equals("/diagnosis/gov/route"))) {
            return ROLE_ADMIN;
        }
        return ROLE_OPERATOR;
    }

    private void parse(String tokens) {
        if (tokens == null || tokens.isBlank()) {
            return;
        }
        int index = 0;
        for (String entry : tokens.split(",")) {
            String trimmed = entry.trim();
            if (trimmed.isEmpty()) {
                continue;
            }
            String[] parts = trimmed.split(":", 4);
            if (parts.length < 2 || parts[0].isBlank()) {
                // 配置了令牌却无法解析时快速失败，避免静默降级为本机管理员模式。
                throw new IllegalStateException("PDA_DIAG_TOKENS 配置非法：" + trimmed);
            }
            String tenant = parts.length > 2 && !parts[2].isBlank()
                    ? parts[2].trim() : LOCAL_TENANT;
            String env = parts.length > 3 && !parts[3].isBlank() ? parts[3].trim() : LOCAL_ENV;
            principalsByToken.put(parts[0].trim(),
                    new Principal("token-" + (++index), normalizeRole(parts[1]), tenant, env));
        }
        if (principalsByToken.isEmpty()) {
            throw new IllegalStateException("PDA_DIAG_TOKENS 配置非法：未解析出任何令牌");
        }
    }

    private static String normalizeRole(String raw) {
        String role = raw == null ? "" : raw.trim().toLowerCase();
        return ROLE_RANK.containsKey(role) ? role : ROLE_VIEWER;
    }
}
