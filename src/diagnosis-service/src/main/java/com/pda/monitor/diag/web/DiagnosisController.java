package com.pda.monitor.diag.web;

import com.pda.monitor.diag.evidence.IngestClient;
import com.pda.monitor.diag.evidence.ToolGateway;
import com.pda.monitor.diag.graph.AsyncSegmentAnalyzer;
import com.pda.monitor.diag.graph.GraphNode;
import com.pda.monitor.diag.graph.LockWaitDetector;
import com.pda.monitor.diag.graph.NodeKind;
import com.pda.monitor.diag.graph.SqlAggregate;
import com.pda.monitor.diag.graph.SqlAggregator;
import com.pda.monitor.diag.graph.ThreadAssociator;
import com.pda.monitor.diag.graph.TraceGraphBuilder;
import com.pda.monitor.diag.gov.BuildShaMapper;
import com.pda.monitor.diag.gov.ConfigRegistry;
import com.pda.monitor.diag.gov.RolloutManager;
import com.pda.monitor.diag.gov.SqlSanitizer;
import com.pda.monitor.diag.model.SpanView;
import com.pda.monitor.diag.rule.RuleEngine;
import com.pda.monitor.diag.source.OapClient;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/**
 * 关系图只读接口（M2）：
 * - GET /diagnosis/traces/{traceId}/waterfall   代码瀑布（含 T03 数据库分类、T14 关键路径）
 * - GET /diagnosis/traces/{traceId}/sql        SQL 模板聚合（T13）
 * - GET /diagnosis/traces/{traceId}/summary    摘要（T06/T08：Trace 缺失与未关联标记）
 *
 * OAP 不可用时返回 503 + traceMissing 标记，不虚构数据。
 */
@RestController
public class DiagnosisController {

    private static final int MAX_ROLLOUT_AGENTS = 50;

    private final OapClient oapClient;
    private final RuleEngine ruleEngine;
    private final IngestClient ingestClient;
    private final ToolGateway toolGateway;
    private final ConfigRegistry configRegistry;
    private final RolloutManager rolloutManager;
    private final BuildShaMapper buildShaMapper;
    private final SqlSanitizer sqlSanitizer;

    public DiagnosisController(OapClient oapClient, RuleEngine ruleEngine,
                               IngestClient ingestClient, ToolGateway toolGateway,
                               ConfigRegistry configRegistry, RolloutManager rolloutManager,
                               BuildShaMapper buildShaMapper, SqlSanitizer sqlSanitizer) {
        this.oapClient = oapClient;
        this.ruleEngine = ruleEngine;
        this.ingestClient = ingestClient;
        this.toolGateway = toolGateway;
        this.configRegistry = configRegistry;
        this.rolloutManager = rolloutManager;
        this.buildShaMapper = buildShaMapper;
        this.sqlSanitizer = sqlSanitizer;
    }

    /** 存活探针：只确认服务在跑，不探 OAP（OAP 不可用由各接口 traceMissing 标记）。 */
    @GetMapping("/diagnosis/health")
    public java.util.Map<String, String> health() {
        return java.util.Map.of("status", "UP");
    }

    /** 规则诊断（M3/T09）：确定性规则产出诊断报告，不依赖模型可用性。 */
    @GetMapping("/diagnosis/traces/{traceId}/rule-report")
    public RuleEngine.RuleReport ruleReport(@PathVariable String traceId) {
        List<SpanView> spans = fetchSpans(traceId);
        return ruleEngine.evaluate(traceId, spans);
    }

    /** 证据校验（M3/T10）：拒绝不存在或越界的证据 ID。 */
    @GetMapping("/diagnosis/evidence/{eventId}/check")
    public IngestClient.EvidenceCheck evidenceCheck(@PathVariable String eventId) {
        return ingestClient.checkEvent(eventId);
    }

    /** 只读工具网关（M3/T11）：白名单工具 + 显式参数，证据文本不参与路由。 */
    @PostMapping("/diagnosis/tools/invoke")
    public ToolGateway.ToolResult toolInvoke(@RequestBody Map<String, String> request) {
        String toolName = request == null ? null : request.get("tool");
        return toolGateway.invoke(toolName, request);
    }

    /** 工具清单（只读）。 */
    @GetMapping("/diagnosis/tools")
    public List<ToolGateway.ToolSpec> tools() {
        return toolGateway.listTools();
    }

    // ---- M4 治理 ----

    /** 诊断运行（T17）：创建即冻结当前配置版本，切换只影响新运行。 */
    @PostMapping("/diagnosis/gov/runs")
    public ConfigRegistry.DiagRun createRun(@RequestBody Map<String, String> request) {
        String traceId = request == null ? null : request.get("traceId");
        return configRegistry.createRun(traceId == null ? "" : traceId);
    }

    /** 路由/模型切换（T17）：只影响后续新运行。 */
    @PostMapping("/diagnosis/gov/route")
    public Map<String, String> switchRoute(@RequestBody Map<String, String> request) {
        configRegistry.switchRoute(request.get("route"), request.get("model"));
        return Map.of("route", configRegistry.currentRoute(), "model", configRegistry.currentModel());
    }

    /** 运行查询（T17 验证冻结快照）。 */
    @GetMapping("/diagnosis/gov/runs/{runId}")
    public ConfigRegistry.DiagRun getRun(@PathVariable String runId) {
        return configRegistry.getRun(runId);
    }

    /** 运行列表（T17）：按冻结时间倒序。 */
    @GetMapping("/diagnosis/gov/runs")
    public List<ConfigRegistry.DiagRun> listRuns() {
        return configRegistry.listRuns();
    }

    /** 灰度发布（T12）：创建/确认/失败上报/查询。 */
    @PostMapping("/diagnosis/gov/rollouts")
    public RolloutManager.Rollout createRollout(@RequestBody Map<String, Object> request) {
        List<String> agentIds = parseAgentIds(request.get("agentIds"));
        String version = (String) request.get("configVersion");
        return rolloutManager.create(agentIds, version == null ? "unversioned" : version);
    }

    @PostMapping("/diagnosis/gov/rollouts/{rolloutId}/confirm/{agentId}")
    public RolloutManager.Rollout confirmRollout(@PathVariable String rolloutId,
                                                 @PathVariable String agentId) {
        try {
            return rolloutManager.confirm(rolloutId, agentId);
        } catch (IllegalArgumentException exception) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, exception.getMessage());
        }
    }

    @PostMapping("/diagnosis/gov/rollouts/{rolloutId}/failure/{agentId}")
    public RolloutManager.Rollout reportRolloutFailure(@PathVariable String rolloutId,
                                                       @PathVariable String agentId) {
        try {
            return rolloutManager.reportFailure(rolloutId, agentId);
        } catch (IllegalArgumentException exception) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, exception.getMessage());
        }
    }

    /** 解析 agentIds：只接受字符串数组，元素非空且数量受限。 */
    private static List<String> parseAgentIds(Object raw) {
        if (raw == null) {
            return List.of();
        }
        if (!(raw instanceof List<?> values)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "agentIds 须为字符串数组");
        }
        if (values.size() > MAX_ROLLOUT_AGENTS) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "agentIds 超过 " + MAX_ROLLOUT_AGENTS + " 个");
        }
        List<String> agentIds = new java.util.ArrayList<>(values.size());
        for (Object value : values) {
            if (!(value instanceof String agentId) || agentId.isBlank()) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                        "agentIds 元素须为非空字符串");
            }
            agentIds.add(agentId);
        }
        return List.copyOf(agentIds);
    }

    @GetMapping("/diagnosis/gov/rollouts/{rolloutId}")
    public RolloutManager.Rollout getRollout(@PathVariable String rolloutId) {
        return rolloutManager.get(rolloutId);
    }

    /** 灰度发布列表（T12）：展示每个 Agent 的确认状态。 */
    @GetMapping("/diagnosis/gov/rollouts")
    public List<RolloutManager.Rollout> listRollouts() {
        return rolloutManager.list();
    }

    /** 构建 SHA 映射（T18）。 */
    @GetMapping("/diagnosis/gov/build-info")
    public BuildShaMapper.BuildInfo buildInfo() {
        return buildShaMapper.current("diagnosis-service");
    }

    /** SQL 脱敏样本验证（T16）：对 Trace 中带 db.statement 的 Span 做脱敏校验。 */
    @GetMapping("/diagnosis/gov/sql-sanitize/{traceId}")
    public List<SqlSanitizer.SanitizeResult> sqlSanitize(@PathVariable String traceId) {
        return sqlSanitizer.verifySamples(fetchSpans(traceId));
    }

    @GetMapping("/diagnosis/traces/{traceId}/waterfall")
    public WaterfallResponse waterfall(@PathVariable String traceId) {
        List<SpanView> spans = fetchSpans(traceId);
        TraceGraphBuilder.TraceGraph graph = TraceGraphBuilder.build(spans);
        return new WaterfallResponse(traceId, graph.traceMissing(),
                graph.roots().stream().map(DiagnosisController::toView).toList());
    }

    @GetMapping("/diagnosis/traces/{traceId}/sql")
    public SqlResponse sql(@PathVariable String traceId,
                           @RequestParam(defaultValue = "5") int samples) {
        List<SpanView> spans = fetchSpans(traceId);
        TraceGraphBuilder.TraceGraph graph = TraceGraphBuilder.build(spans);
        if (graph.traceMissing()) {
            return new SqlResponse(traceId, true, List.of());
        }
        List<SqlAggregate> aggregates = SqlAggregator.aggregate(spans, Math.min(samples, 20));
        return new SqlResponse(traceId, false, aggregates);
    }

    @GetMapping("/diagnosis/traces/{traceId}/summary")
    public SummaryResponse summary(@PathVariable String traceId) {
        List<SpanView> spans = fetchSpans(traceId);
        TraceGraphBuilder.TraceGraph graph = TraceGraphBuilder.build(spans);
        if (graph.traceMissing()) {
            return new SummaryResponse(traceId, true, "OAP 无该 Trace 或查询失败，关系图标明 Trace 缺失",
                    0, 0, 0, 0, 0);
        }
        long entryCount = TraceGraphBuilder.countKind(spans, NodeKind.ENTRY);
        long databaseCount = TraceGraphBuilder.countKind(spans, NodeKind.DATABASE);
        long lockWaitCount = spans.stream()
                .map(LockWaitDetector::detect)
                .flatMap(Optional::stream)
                .filter(LockWaitDetector.LockWait::verified).count();
        long asyncCount = spans.stream()
                .map(AsyncSegmentAnalyzer::analyze)
                .flatMap(Optional::stream).count();
        return new SummaryResponse(traceId, false, null, entryCount, databaseCount,
                TraceGraphBuilder.countInferred(graph.roots()), lockWaitCount, asyncCount);
    }

    /** 锁等待明细（T04）：只有同时具备锁信号与数据库会话证据才标记 verified。 */
    @GetMapping("/diagnosis/traces/{traceId}/locks")
    public LocksResponse locks(@PathVariable String traceId) {
        List<SpanView> spans = fetchSpans(traceId);
        TraceGraphBuilder.TraceGraph graph = TraceGraphBuilder.build(spans);
        if (graph.traceMissing()) {
            return new LocksResponse(traceId, true, List.of());
        }
        List<LockWaitDetector.LockWait> waits = spans.stream()
                .map(LockWaitDetector::detect).flatMap(Optional::stream).toList();
        return new LocksResponse(traceId, false, waits);
    }

    /** 异步时段明细（T05）：入队、排队、执行三段；仅出队时间证据才 verified。 */
    @GetMapping("/diagnosis/traces/{traceId}/async")
    public AsyncResponse async(@PathVariable String traceId) {
        List<SpanView> spans = fetchSpans(traceId);
        TraceGraphBuilder.TraceGraph graph = TraceGraphBuilder.build(spans);
        if (graph.traceMissing()) {
            return new AsyncResponse(traceId, true, List.of());
        }
        List<AsyncSegmentAnalyzer.AsyncPhases> phases = spans.stream()
                .map(AsyncSegmentAnalyzer::analyze).flatMap(Optional::stream).toList();
        return new AsyncResponse(traceId, false, phases);
    }

    /** 线程关联（T15）：线程键含服务实例，Pod 重启后复用线程 ID 不会并入旧 JVM。 */
    @GetMapping("/diagnosis/traces/{traceId}/threads")
    public ThreadsResponse threads(@PathVariable String traceId) {
        List<SpanView> spans = fetchSpans(traceId);
        TraceGraphBuilder.TraceGraph graph = TraceGraphBuilder.build(spans);
        if (graph.traceMissing()) {
            return new ThreadsResponse(traceId, true, List.of());
        }
        return new ThreadsResponse(traceId, false, ThreadAssociator.associate(spans));
    }

    private List<SpanView> fetchSpans(String traceId) {
        try {
            return oapClient.fetchSpans(traceId);
        } catch (OapClient.OapUnavailableException exception) {
            // T08：OAP 不可用时保留 traceMissing 标记，不抛 500，让前端能渲染缺失说明。
            return List.of();
        }
    }

    private static NodeView toView(GraphNode node) {
        return new NodeView(
                node.span().serviceCode(), node.span().endpointName(), node.kind().name(),
                node.span().component(), node.span().peer(),
                node.startMs(), node.endMs(), node.selfTimeMs(), node.criticalPath(),
                node.confidence(),
                node.children().stream().map(DiagnosisController::toView).toList(),
                LockWaitDetector.detect(node.span()).orElse(null),
                AsyncSegmentAnalyzer.analyze(node.span()).orElse(null));
    }

    /** 瀑布节点响应形态。 */
    public record NodeView(String serviceCode, String endpointName, String kind,
                           String component, String peer,
                           long startMs, long endMs, long selfTimeMs, boolean criticalPath,
                           String confidence, List<NodeView> children,
                           LockWaitDetector.LockWait lockWait,
                           AsyncSegmentAnalyzer.AsyncPhases asyncPhases) {}

    public record WaterfallResponse(String traceId, boolean traceMissing, List<NodeView> roots) {}

    public record SqlResponse(String traceId, boolean traceMissing, List<SqlAggregate> aggregates) {}

    public record SummaryResponse(String traceId, boolean traceMissing, String note,
                                  long entryCount, long databaseCount, long inferredCount,
                                  long lockWaitCount, long asyncCount) {}

    public record LocksResponse(String traceId, boolean traceMissing,
                                List<LockWaitDetector.LockWait> waits) {}

    public record AsyncResponse(String traceId, boolean traceMissing,
                                List<AsyncSegmentAnalyzer.AsyncPhases> phases) {}

    public record ThreadsResponse(String traceId, boolean traceMissing,
                                  List<ThreadAssociator.ThreadGroup> threads) {}
}
