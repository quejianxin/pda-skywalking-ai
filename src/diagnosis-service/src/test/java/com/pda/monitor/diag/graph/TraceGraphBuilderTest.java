package com.pda.monitor.diag.graph;

import com.pda.monitor.diag.model.SpanView;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/** 关系图构建测试：T03/T06/T13/T14 语义。 */
class TraceGraphBuilderTest {

    private static SpanView span(int spanId, int parentSpanId, long start, long end, String type,
                                 String layer, String component, String endpoint) {
        return new SpanView("trace-1", "seg-1", spanId, parentSpanId, "svc", "inst", endpoint,
                type, layer, component, "peer", start, end, false, Map.of());
    }

    @Test
    @DisplayName("T03：layer=Database 与 jdbc 组件归 DATABASE，业务入口归 ENTRY")
    void kindOf_classifiesDatabaseAndEntry() {
        SpanView database = span(1, 0, 100, 200, "exit", "Database", "postgresql", "SELECT 1");
        SpanView entry = span(2, 0, 100, 200, "entry", "Http", "tomcat", "/orders/audit");
        SpanView local = span(3, 0, 100, 200, "local", "Thread", null, "biz()");
        assertThat(TraceGraphBuilder.kindOf(database)).isEqualTo(NodeKind.DATABASE);
        assertThat(TraceGraphBuilder.kindOf(entry)).isEqualTo(NodeKind.ENTRY);
        assertThat(TraceGraphBuilder.kindOf(local)).isEqualTo(NodeKind.LOCAL);
    }

    @Test
    @DisplayName("T06：跨段无父引用不虚构父子，无父 Span 作根")
    void crossSegmentParentMissingKeepsAsRoot() {
        SpanView entry = span(0, -1, 0, 1000, "entry", "Http", "tomcat", "/api");
        // 另一段的 Span 引用不存在的父（跨段父在 seg-1 中不存在）。
        SpanView orphan = new SpanView("trace-1", "seg-2", 1, 2, "svc", "inst", "biz()",
                "local", "Thread", null, "peer", 100, 200, false, Map.of());
        TraceGraphBuilder.TraceGraph graph = TraceGraphBuilder.build(List.of(entry, orphan));
        assertThat(graph.traceMissing()).isFalse();
        assertThat(graph.roots()).hasSize(2);
        GraphNode entryRoot = graph.roots().get(0);
        assertThat(entryRoot.confidence()).isEqualTo("direct");
        assertThat(entryRoot.children()).isEmpty();
    }

    @Test
    @DisplayName("T14：self time 为时长减去子节点区间并集，并行分支不重复累计")
    void selfTimeExcludesChildUnion() {
        SpanView root = span(0, -1, 0, 1000, "entry", "Http", "tomcat", "/api");
        SpanView childA = span(1, 0, 100, 400, "local", "Thread", null, "a()");
        SpanView childB = span(2, 0, 300, 600, "local", "Thread", null, "b()");
        TraceGraphBuilder.TraceGraph graph = TraceGraphBuilder.build(List.of(root, childA, childB));
        GraphNode rootNode = graph.roots().get(0);
        // 子占用 [100,600] = 500ms，self = 1000 - 500 = 500
        assertThat(rootNode.selfTimeMs()).isEqualTo(500);
        assertThat(rootNode.children()).hasSize(2);
    }

    @Test
    @DisplayName("T14：关键路径沿时长最大子节点传递，且不重复累计 self time")
    void criticalPathFollowsLongestChild() {
        SpanView root = span(0, -1, 0, 1000, "entry", "Http", "tomcat", "/api");
        SpanView shortChild = span(1, 0, 100, 200, "local", "Thread", null, "short()");
        SpanView longChild = span(2, 0, 100, 800, "local", "Thread", null, "long()");
        TraceGraphBuilder.TraceGraph build = TraceGraphBuilder.build(List.of(root, shortChild, longChild));
        GraphNode rootNode = build.roots().get(0);
        GraphNode critical = rootNode.children().stream().filter(GraphNode::criticalPath).findFirst().orElseThrow();
        assertThat(critical.span().endpointName()).isEqualTo("long()");
    }

    @Test
    @DisplayName("T06 推断挂载：同段无父候选按时间包含挂到根，且只挂一次")
    void inferredMountOncePerRoot() {
        SpanView root = span(0, -1, 0, 1000, "entry", "Http", "tomcat", "/api");
        SpanView explicitChild = span(1, 0, 100, 900, "local", "Thread", null, "a()");
        SpanView unparented = span(2, -1, 200, 300, "local", "Thread", null, "jdbc-local()");
        TraceGraphBuilder.TraceGraph graph = TraceGraphBuilder.build(List.of(root, explicitChild, unparented));
        assertThat(graph.roots()).hasSize(1);
        GraphNode rootNode = graph.roots().get(0);
        assertThat(rootNode.children()).hasSize(2);
        GraphNode inferredNode = rootNode.children().stream()
                .filter(node -> "jdbc-local()".equals(node.span().endpointName()))
                .findFirst().orElseThrow();
        assertThat(inferredNode.confidence()).isEqualTo("inferred");
    }

    @Test
    @DisplayName("T03：hikaricp 等连接池组件归 POOL_WAIT，与 DATABASE 区分")
    void poolWaitComponentClassifiesAsPoolWait() {
        SpanView pool = span(4, 0, 100, 150, "local", null, "HikariCP", "connection.waitFor");
        assertThat(TraceGraphBuilder.kindOf(pool)).isEqualTo(NodeKind.POOL_WAIT);
        SpanView sql = span(5, 0, 150, 300, "exit", "Database", "postgresql", "SELECT 1");
        assertThat(TraceGraphBuilder.kindOf(sql)).isEqualTo(NodeKind.DATABASE);
    }

    @Test
    @DisplayName("T13：相同 SQL 模板聚合并按 count 降序，抽样数受 maxSamples 限制")
    void sqlAggregatorGroupsAndSortsByCount() {
        SpanView sql1 = new SpanView("t", "s", 1, 0, "svc", "inst", "SELECT * FROM orders",
                "exit", "Database", "postgresql", "db:5432", 0, 100, false,
                Map.of("db.statement", "SELECT * FROM orders"));
        SpanView sql2 = new SpanView("t", "s", 2, 0, "svc", "inst", "SELECT * FROM orders",
                "exit", "Database", "postgresql", "db:5432", 200, 300, false,
                Map.of("db.statement", "SELECT * FROM orders"));
        SpanView sql3 = new SpanView("t", "s", 3, 0, "svc", "inst", "UPDATE orders SET x=1",
                "exit", "Database", "postgresql", "db:5432", 400, 500, false,
                Map.of("db.statement", "UPDATE orders SET x=1"));
        List<SqlAggregate> result = SqlAggregator.aggregate(List.of(sql1, sql2, sql3), 5);
        assertThat(result).hasSize(2);
        assertThat(result.get(0).count()).isEqualTo(2);
        assertThat(result.get(0).template()).isEqualTo("SELECT * FROM orders");
        assertThat(result.get(0).totalMs()).isEqualTo(200);
        assertThat(result.get(0).minMs()).isEqualTo(100);
        assertThat(result.get(0).maxMs()).isEqualTo(100);
        assertThat(result.get(0).samples()).hasSize(2);
        assertThat(result.get(1).count()).isEqualTo(1);
    }

    @Test
    @DisplayName("T13：无 db.statement 时回退 endpointName 聚合")
    void sqlAggregatorFallsBackToEndpointName() {
        SpanView sql = span(1, 0, 0, 100, "exit", "Database", "jdbc", "SELECT 1");
        List<SqlAggregate> result = SqlAggregator.aggregate(List.of(sql), 5);
        assertThat(result).hasSize(1);
        assertThat(result.get(0).template()).isEqualTo("SELECT 1");
    }
}
