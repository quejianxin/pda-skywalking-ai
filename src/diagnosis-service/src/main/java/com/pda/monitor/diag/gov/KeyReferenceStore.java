package com.pda.monitor.diag.gov;

import org.springframework.stereotype.Component;

import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;

/**
 * 密钥引用登记（M4）：只登记“环境变量名 + 是否存在”，不读取、不保存、不回显明文。
 *
 * <p>模型供应商密钥由部署方注入环境变量；诊断服务仅通过引用名在调用时取值，
 * 状态接口只暴露 {@code configured} 布尔值。</p>
 */
@Component
public class KeyReferenceStore {

    /** 密钥引用。 */
    public record KeyRef(String refId, String provider, String envVar, String tenant,
                         boolean configured, String note) {}

    private static final Pattern REF_ID = Pattern.compile("[A-Za-z0-9._-]{1,64}");
    private static final Pattern ENV_NAME = Pattern.compile("[A-Z][A-Z0-9_]{2,63}");

    private final Map<String, KeyRef> refs = new ConcurrentHashMap<>();

    /** 登记或更新引用；非法引用名/环境变量名直接拒绝。 */
    public KeyRef register(String tenant, String refId, String provider, String envVar) {
        if (refId == null || !REF_ID.matcher(refId).matches()) {
            throw new IllegalArgumentException("密钥引用名非法（字母/数字/._-，≤64 位）");
        }
        if (provider == null || provider.isBlank()) {
            throw new IllegalArgumentException("密钥供应方不能为空");
        }
        if (envVar == null || !ENV_NAME.matcher(envVar).matches()) {
            throw new IllegalArgumentException("环境变量名非法（大写字母/数字/下划线）");
        }
        boolean configured = System.getenv().containsKey(envVar);
        KeyRef ref = new KeyRef(refId, provider, envVar, tenant,
                configured, configured ? "环境变量已注入" : "环境变量未注入，调用时不可用");
        refs.put(tenant + "#" + refId, ref);
        return ref;
    }

    /** 列出引用；all=true 时跨租户（仅管理员调用）。 */
    public List<KeyRef> list(String tenant, boolean all) {
        return refs.values().stream()
                .filter(ref -> all || ref.tenant().equals(tenant))
                .sorted(Comparator.comparing(KeyRef::tenant).thenComparing(KeyRef::refId))
                .toList();
    }
}
