package com.pda.monitor.diag.rule;

import com.pda.monitor.diag.graph.AsyncSegmentAnalyzer;
import com.pda.monitor.diag.graph.GraphNode;
import com.pda.monitor.diag.graph.LockWaitDetector;
import com.pda.monitor.diag.graph.NodeKind;
import com.pda.monitor.diag.graph.TraceGraphBuilder;
import com.pda.monitor.diag.model.SpanView;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;

/**
 * 确定性规则诊断引擎（M3 / T09）：模型服务不可用时也能独立产出诊断报告。
 *
 * <p>规则覆盖交付方案的六类对象：CPU（入口 self time 占比）、数据库锁
 * （DATABASE 慢 Span）、连接池（POOL_WAIT 占比）、SQL 模板（重复执行）、
 * RPC 样本（REMOTE 慢调用）、GC/线程池（依赖 JFR 证据，此处只挂证据提示）。</p>
 */
@Component
public class RuleEngine {

    /** 单条规则诊断结果。 */
    public record Finding(String ruleId, String severity, String title, String detail,
                          List<String> evidence) {}

    /** 规则诊断报告。 */
    public record RuleReport(String traceId, boolean modelAvailable, String modelNote,
                             List<Finding> findings) {}

    private static final long SLOW_MS = 500;
    private static final long LOCK_WAIT_MS = 500;
    private static final long QUEUE_WAIT_MS = 100;

    public RuleReport evaluate(String traceId, List<SpanView> spans) {
        List<Finding> findings = new ArrayList<>();
        TraceGraphBuilder.TraceGraph graph = TraceGraphBuilder.build(spans);
        long traceDuration = graph.roots().stream()
                .mapToLong(root -> root.endMs() - root.startMs()).max().orElse(0);
        if (traceDuration <= 0) {
            return new RuleReport(traceId, false, "无有效 Trace 数据，仅输出缺失说明", List.of());
        }
        evaluateDatabase(findings, spans, traceDuration);
        evaluatePoolWait(findings, spans, traceDuration);
        evaluateLockWait(findings, spans);
        evaluateAsyncQueue(findings, spans);
        evaluateRemote(findings, spans);
        evaluateSelfTime(findings, graph, traceDuration);
        evaluateRepeatedSql(findings, spans);
        findings.sort(Comparator.comparing(RuleEngine::severityRank));
        return new RuleReport(traceId, false, "规则诊断（模型未参与）", List.copyOf(findings));
    }

    private void evaluateDatabase(List<Finding> findings, List<SpanView> spans, long traceDuration) {
        for (SpanView span : spans) {
            if (TraceGraphBuilder.kindOf(span) != NodeKind.DATABASE) {
                continue;
            }
            long duration = span.endTime() - span.startTime();
            if (duration >= SLOW_MS) {
                findings.add(new Finding("R-DB-SLOW", "critical",
                        "SQL 执行过慢：%.1f%%".formatted(duration * 100.0 / traceDuration),
                        "%s %s（peer=%s）耗时 %dms".formatted(span.serviceCode(),
                                span.endpointName(), span.peer(), duration),
                        List.of(span.segmentId() + "#" + span.spanId())));
            }
        }
    }

    private void evaluatePoolWait(List<Finding> findings, List<SpanView> spans, long traceDuration) {
        long poolWaitTotal = spans.stream()
                .filter(span -> TraceGraphBuilder.kindOf(span) == NodeKind.POOL_WAIT)
                .mapToLong(span -> span.endTime() - span.startTime()).sum();
        if (poolWaitTotal * 10 >= traceDuration) {
            findings.add(new Finding("R-POOL-WAIT", "warning",
                    "连接池等待占比 %.1f%%".formatted(poolWaitTotal * 100.0 / traceDuration),
                    "连接池等待合计 %dms，建议检查池大小与归还路径（T03）".formatted(poolWaitTotal),
                    List.of()));
        }
    }

    /** T04：仅对具备数据库会话证据的锁等待产出诊断。 */
    private void evaluateLockWait(List<Finding> findings, List<SpanView> spans) {
        for (SpanView span : spans) {
            LockWaitDetector.detect(span)
                    .filter(LockWaitDetector.LockWait::verified)
                    .filter(wait -> wait.waitMs() >= LOCK_WAIT_MS)
                    .ifPresent(wait -> findings.add(new Finding("R-LOCK-WAIT", "critical",
                            "数据库锁等待 %dms".formatted(wait.waitMs()),
                            "会话 %s 锁类型 %s（T04：存在数据库会话证据）".formatted(
                                    wait.sessionId(), wait.lockType()),
                            List.of(span.segmentId() + "#" + span.spanId()))));
        }
    }

    /** T05：仅对具备出队时间证据的异步任务判断排队时长。 */
    private void evaluateAsyncQueue(List<Finding> findings, List<SpanView> spans) {
        for (SpanView span : spans) {
            AsyncSegmentAnalyzer.analyze(span)
                    .filter(AsyncSegmentAnalyzer.AsyncPhases::verified)
                    .filter(phases -> phases.queueWaitMs() >= QUEUE_WAIT_MS)
                    .ifPresent(phases -> findings.add(new Finding("R-ASYNC-QUEUE", "warning",
                            "线程池排队 %dms".formatted(phases.queueWaitMs()),
                            "%s %s 入队 %dms、排队 %dms、执行 %dms（T05）".formatted(
                                    phases.serviceCode(), phases.endpointName(),
                                    phases.enqueueMs(), phases.queueWaitMs(), phases.executeMs()),
                            List.of(span.segmentId() + "#" + span.spanId()))));
        }
    }

    private void evaluateRemote(List<Finding> findings, List<SpanView> spans) {
        for (SpanView span : spans) {
            if (TraceGraphBuilder.kindOf(span) != NodeKind.REMOTE) {
                continue;
            }
            long duration = span.endTime() - span.startTime();
            if (duration >= SLOW_MS) {
                findings.add(new Finding("R-RPC-SLOW", "warning",
                        "远程调用过慢：%dms".formatted(duration),
                        "%s → %s（peer=%s）".formatted(span.serviceCode(), span.endpointName(),
                                span.peer()),
                        List.of(span.segmentId() + "#" + span.spanId())));
            }
        }
    }

    private void evaluateSelfTime(List<Finding> findings, TraceGraphBuilder.TraceGraph graph,
                                  long traceDuration) {
        for (GraphNode root : graph.roots()) {
            collectSelfTime(findings, root, traceDuration);
        }
    }

    private void collectSelfTime(List<Finding> findings, GraphNode node, long traceDuration) {
        if (node.selfTimeMs() * 10 >= traceDuration && node.kind() != NodeKind.DATABASE
                && node.kind() != NodeKind.POOL_WAIT && node.kind() != NodeKind.LOCK_WAIT) {
            findings.add(new Finding("R-CPU-SELF", "warning",
                    "代码自身耗时占比 %.1f%%".formatted(node.selfTimeMs() * 100.0 / traceDuration),
                    "%s %s self time %dms（建议结合 JFR 证据定位热点）".formatted(
                            node.span().serviceCode(), node.span().endpointName(),
                            node.selfTimeMs()),
                    List.of(node.span().segmentId() + "#" + node.span().spanId())));
        }
        for (GraphNode child : node.children()) {
            collectSelfTime(findings, child, traceDuration);
        }
    }

    private void evaluateRepeatedSql(List<Finding> findings, List<SpanView> spans) {
        Map<String, Long> byStatement = new java.util.LinkedHashMap<>();
        for (SpanView span : spans) {
            if (TraceGraphBuilder.kindOf(span) != NodeKind.DATABASE) {
                continue;
            }
            String statement = span.tag("db.statement");
            if (statement != null && !statement.isBlank()) {
                byStatement.merge(statement, 1L, Long::sum);
            }
        }
        for (Map.Entry<String, Long> entry : byStatement.entrySet()) {
            if (entry.getValue() >= 10) {
                findings.add(new Finding("R-SQL-REPEAT", "warning",
                        "重复 SQL %d 次".formatted(entry.getValue()),
                        "模板：%s（T13 建议聚合后抽样）".formatted(entry.getKey()),
                        List.of()));
            }
        }
    }

    private static int severityRank(Finding finding) {
        return switch (finding.severity()) {
            case "critical" -> 0;
            case "warning" -> 1;
            default -> 2;
        };
    }
}
