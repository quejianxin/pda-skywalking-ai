package com.pda.monitor.diag.graph;

import com.pda.monitor.diag.model.SpanView;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * SQL 聚合器（T13）：按 db.statement 标签聚合 DATABASE Span，
 * 相同语句合并；支持按 count 排序展开抽样。
 */
public final class SqlAggregator {

    private SqlAggregator() {}

    public static List<SqlAggregate> aggregate(List<SpanView> spans, int maxSamples) {
        Map<String, List<SpanView>> byStatement = new LinkedHashMap<>();
        for (SpanView span : spans) {
            if (TraceGraphBuilder.kindOf(span) == NodeKind.DATABASE && statementOf(span) != null) {
                byStatement.computeIfAbsent(statementOf(span), key -> new ArrayList<>()).add(span);
            }
        }
        List<SqlAggregate> result = new ArrayList<>();
        for (Map.Entry<String, List<SpanView>> entry : byStatement.entrySet()) {
            List<SpanView> group = entry.getValue();
            long min = Long.MAX_VALUE;
            long max = Long.MIN_VALUE;
            long total = 0;
            for (SpanView span : group) {
                long duration = span.endTime() - span.startTime();
                total += duration;
                min = Math.min(min, duration);
                max = Math.max(max, duration);
            }
            List<SqlAggregate.Sample> samples = new ArrayList<>();
            for (SpanView span : group.subList(0, Math.min(maxSamples, group.size()))) {
                samples.add(new SqlAggregate.Sample(entry.getKey(),
                        span.endTime() - span.startTime(), span.serviceCode()));
            }
            result.add(new SqlAggregate(entry.getKey(), group.size(), total, min, max,
                    List.copyOf(samples)));
        }
        result.sort((left, right) -> Long.compare(right.count(), left.count()));
        return List.copyOf(result);
    }

    private static String statementOf(SpanView span) {
        // SQL 语句取 db.statement 标签（SkyWalking JDBC 插件标准位置）；
        // 标签缺失或为空（如 Connection/close 无语句）回退 endpointName，仍为空则跳过聚合。
        String statement = span.tag("db.statement");
        if (statement != null && !statement.isBlank()) {
            return statement;
        }
        return span.endpointName() == null || span.endpointName().isBlank() ? null : span.endpointName();
    }
}
