package com.pda.monitor.diag.graph;

import java.util.List;

/**
 * SQL 模板聚合（T13）：同一 trace 内相同 SQL 模板合并为一条聚合记录，
 * 支持抽样展开（返回代表性原始语句与耗时分布）。
 */
public record SqlAggregate(
        String template,
        int count,
        long totalMs,
        long minMs,
        long maxMs,
        /** 抽样：最多 5 条原始语句（模板 + 实际耗时）。 */
        List<Sample> samples) {

    public record Sample(String statement, long durationMs, String serviceCode) {}
}
