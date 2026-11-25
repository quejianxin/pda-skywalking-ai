package com.pda.monitor.diag.graph;

import com.pda.monitor.diag.model.SpanView;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Trace → 执行图（代码瀑布）构建器（M2）。
 *
 * <p>规则：</p>
 * <ul>
 *   <li>父子关系按 (segmentId, parentSpanId) 精确匹配；段内无显式父的 Span
 *       按时间包含关系推断层级（confidence=inferred），不虚构跨段父子（T06）。</li>
 *   <li>数据库 Span 标 DATABASE，与业务方法区分（T03：连接池等待与 SQL 执行
 *       依赖组件级拆分标签，见 {@link #kindOf}）。</li>
 *   <li>self time = 节点时长 − 直接子节点占用区间的并集（T14，不重复累计）。</li>
 *   <li>关键路径：每层时长最大的直接子节点独享 critical 传递。</li>
 * </ul>
 */
public final class TraceGraphBuilder {

    private static final int MAX_DEPTH = 4;

    private TraceGraphBuilder() {}

    /** 构建结果：根列表 + Trace 缺失标记（T08）。 */
    public record TraceGraph(List<GraphNode> roots, boolean traceMissing) {}

    public static TraceGraph build(List<SpanView> spans) {
        if (spans == null || spans.isEmpty()) {
            return new TraceGraph(List.of(), true);
        }
        Map<String, List<SpanView>> bySegment = new HashMap<>();
        for (SpanView span : spans) {
            bySegment.computeIfAbsent(span.segmentId(), key -> new ArrayList<>()).add(span);
        }
        Map<String, SpanView> byKey = new HashMap<>();
        for (SpanView span : spans) {
            byKey.put(span.segmentId() + "#" + span.spanId(), span);
        }
        Map<SpanView, List<SpanView>> children = new HashMap<>();
        List<SpanView> roots = new ArrayList<>();
        for (SpanView span : spans) {
            children.put(span, new ArrayList<>());
        }
        for (SpanView span : spans) {
            SpanView parent = span.parentSpanId() < 0
                    ? null : byKey.get(span.segmentId() + "#" + span.parentSpanId());
            if (parent == null) {
                roots.add(span);
            } else {
                children.get(parent).add(span);
            }
        }
        // 根级吸收：同段内被更大根时间包含的无父 Span 不作为独立根（交给推断挂载）。
        Set<SpanView> absorbed = new HashSet<>();
        roots.sort(Comparator.comparingLong(SpanView::startTime));
        List<SpanView> trueRoots = new ArrayList<>();
        for (SpanView root : roots) {
            if (absorbed.contains(root)) {
                continue;
            }
            trueRoots.add(root);
            for (SpanView other : roots) {
                if (other != root && other.segmentId().equals(root.segmentId())
                        && other.parentSpanId() < 0
                        && other.startTime() >= root.startTime()
                        && other.endTime() <= root.endTime()) {
                    absorbed.add(other);
                }
            }
        }
        // 推断挂载登记表：同一无父候选只允许挂到一个父级下，防重复挂载。
        Set<SpanView> inferred = new HashSet<>();
        List<GraphNode> graphRoots = new ArrayList<>();
        for (SpanView root : trueRoots) {
            graphRoots.add(buildTree(root, bySegment, children, inferred, true, 0));
        }
        return new TraceGraph(graphRoots, false);
    }

    private static GraphNode buildTree(SpanView span, Map<String, List<SpanView>> bySegment,
                                       Map<SpanView, List<SpanView>> children,
                                       Set<SpanView> inferred, boolean onCriticalPath, int depth) {
        List<SpanView> childSpans = depth < MAX_DEPTH
                ? appendInferred(span, bySegment, children, inferred, children.get(span)) : List.of();
        List<GraphNode> childNodes = new ArrayList<>();
        for (SpanView child : childSpans) {
            childNodes.add(buildTree(child, bySegment, children, inferred, false, depth + 1));
        }
        childNodes.sort(Comparator.comparingLong(GraphNode::startMs));
        return withCriticalFlags(span, childNodes, inferred, onCriticalPath);
    }

    /** 关键路径：时长最大的直接子节点独享 critical 传递（T14）。 */
    private static GraphNode withCriticalFlags(SpanView span, List<GraphNode> childNodes,
                                               Set<SpanView> inferred, boolean onCriticalPath) {
        GraphNode criticalChild = null;
        for (GraphNode child : childNodes) {
            if (criticalChild == null || childDuration(child) > childDuration(criticalChild)) {
                criticalChild = child;
            }
        }
        List<GraphNode> rebuilt = new ArrayList<>();
        for (GraphNode child : childNodes) {
            boolean critical = child == criticalChild;
            rebuilt.add(new GraphNode(child.span(), child.kind(), child.segment(), child.startMs(),
                    child.endMs(), child.selfTimeMs(), critical, child.confidence(),
                    child.children()));
        }
        return new GraphNode(span, kindOf(span), span.segmentId(), span.startTime(),
                span.endTime(), selfTime(span, rebuilt), onCriticalPath,
                inferred.contains(span) ? "inferred" : "direct",
                List.copyOf(rebuilt));
    }

    /**
     * 同段内无父引用的 Span（如 JDBC 本地 Span）：按时间包含推断为当前节点子级；
     * 只在候选未被挂载过时挂载（T06：不虚构跨段父子）。
     */
    private static List<SpanView> appendInferred(SpanView parent, Map<String, List<SpanView>> bySegment,
                                                 Map<SpanView, List<SpanView>> children,
                                                 Set<SpanView> inferred, List<SpanView> explicit) {
        List<SpanView> merged = new ArrayList<>(explicit);
        for (SpanView candidate : bySegment.getOrDefault(parent.segmentId(), List.of())) {
            if (candidate == parent || merged.contains(candidate) || inferred.contains(candidate)
                    || candidate.parentSpanId() >= 0) {
                continue;
            }
            if (candidate.startTime() >= parent.startTime()
                    && candidate.endTime() <= parent.endTime()) {
                merged.add(candidate);
                inferred.add(candidate);
            }
        }
        return merged;
    }

    /** 节点类型判定（T03）：layer=Database 或 component 含 jdbc/psql 归 DATABASE。 */
    public static NodeKind kindOf(SpanView span) {
        String layer = lower(span.layer());
        String component = lower(span.component());
        String type = lower(span.type());
        // T04：锁等待必须先有数据库会话证据，未验证的锁信号不建立锁等待边。
        if (LockWaitDetector.detect(span)
                .filter(LockWaitDetector.LockWait::verified).isPresent()) {
            return NodeKind.LOCK_WAIT;
        }
        // 连接池等待先于 DATABASE 判定（T03）：hikaricp 等池组件标记为 POOL_WAIT。
        if (component != null && (component.contains("hikari") || component.contains("dbcp")
                || component.contains("druid"))) {
            return NodeKind.POOL_WAIT;
        }
        if (isDatabase(layer, component)) {
            return NodeKind.DATABASE;
        }
        if ("entry".equals(type)) {
            return NodeKind.ENTRY;
        }
        if ("exit".equals(type)) {
            return NodeKind.REMOTE;
        }
        if ("local".equals(type)) {
            return NodeKind.LOCAL;
        }
        return NodeKind.UNKNOWN;
    }

    private static boolean isDatabase(String layer, String component) {
        return layer != null && layer.contains("database")
                || component != null && (component.contains("jdbc") || component.contains("postgresql"));
    }

    /** self time = 时长 − 直接子节点占用区间的并集（T14：并行分支不重复累计）。 */
    static long selfTime(SpanView span, List<GraphNode> childNodes) {
        long total = span.endTime() - span.startTime();
        List<long[]> occupied = new ArrayList<>();
        for (GraphNode child : childNodes) {
            occupied.add(new long[]{Math.max(child.startMs(), span.startTime()),
                    Math.min(child.endMs(), span.endTime())});
        }
        occupied.sort(Comparator.comparingLong(interval -> interval[0]));
        long covered = 0;
        long currentEnd = Long.MIN_VALUE;
        for (long[] interval : occupied) {
            if (interval[1] <= currentEnd) {
                continue;
            }
            covered += interval[1] - Math.max(interval[0], currentEnd);
            currentEnd = interval[1];
        }
        return Math.max(0, total - covered);
    }

    private static long childDuration(GraphNode node) {
        return node.endMs() - node.startMs();
    }

    /** 统计指定类型的 Span 数（摘要与诊断报告共用）。 */
    public static long countKind(List<SpanView> spans, NodeKind kind) {
        return spans.stream().filter(span -> kindOf(span) == kind).count();
    }

    /** 统计推断挂载节点数（confidence=inferred）。 */
    public static long countInferred(List<GraphNode> roots) {
        long count = 0;
        List<GraphNode> queue = new ArrayList<>(roots);
        while (!queue.isEmpty()) {
            GraphNode node = queue.remove(queue.size() - 1);
            if ("inferred".equals(node.confidence())) {
                count++;
            }
            queue.addAll(node.children());
        }
        return count;
    }

    private static String lower(String value) {
        return value == null ? null : value.toLowerCase();
    }
}
