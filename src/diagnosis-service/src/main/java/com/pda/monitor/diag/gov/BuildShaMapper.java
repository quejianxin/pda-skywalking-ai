package com.pda.monitor.diag.gov;

import org.springframework.stereotype.Component;

/**
 * 构建 SHA 映射器（M4 / T18）：源码版本按生产构建 SHA 对齐。
 *
 * <p>规则：构建时注入源码提交 SHA（环境变量 PDA_BUILD_COMMIT）；
 * 查询时给出当前构建 SHA 与源码提交的映射；找不到匹配版本时标明 unknown。</p>
 */
@Component
public class BuildShaMapper {

    public record BuildInfo(String component, String buildSha, String sourceCommit,
                            boolean matched, String note) {}

    private final String buildSha;
    private final String sourceCommit;

    public BuildShaMapper() {
        this.buildSha = envOr("PDA_BUILD_SHA", null);
        this.sourceCommit = envOr("PDA_BUILD_COMMIT", null);
    }

    /** 当前组件的构建映射；缺构建注入时明确标 unknown（T18）。 */
    public BuildInfo current(String component) {
        if (buildSha == null || sourceCommit == null) {
            return new BuildInfo(component, buildSha, sourceCommit, false,
                    "构建 SHA 未注入（需在 CI 构建时设置 PDA_BUILD_SHA/PDA_BUILD_COMMIT）");
        }
        return new BuildInfo(component, buildSha, sourceCommit, true, null);
    }

    private static String envOr(String name, String fallback) {
        String value = System.getenv(name);
        return value == null || value.isBlank() ? fallback : value;
    }
}
