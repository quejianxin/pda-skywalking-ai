package com.pda.monitor.diag.analysis;

import com.pda.monitor.diag.gov.ConfigRegistry;
import com.pda.monitor.diag.gov.QuotaGuard;
import com.pda.monitor.diag.gov.SqlSanitizer;
import com.pda.monitor.diag.graph.AsyncSegmentAnalyzer;
import com.pda.monitor.diag.graph.LockWaitDetector;
import com.pda.monitor.diag.graph.NodeKind;
import com.pda.monitor.diag.graph.SqlAggregator;
import com.pda.monitor.diag.graph.TraceGraphBuilder;
import com.pda.monitor.diag.model.SpanView;
import com.pda.monitor.diag.rule.RuleEngine;
import com.pda.monitor.diag.source.OapClient;
import org.springframework.stereotype.Service;

import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/**
 * 异步诊断分析（M3）：提交后立即返回任务号，后台串起关系图、规则、异步时段、
 * 锁等待与受限模型调查，产出报告并登记 critical 告警。
 *
 * <p>模型不可用时报告照常产出（T09）；任务状态 QUEUED/RUNNING/SUCCEEDED/FAILED
 * 可查询，人工反馈按任务登记。</p>
 */
@Service
public class AnalysisService {

    /** 诊断报告。 */
    public record DiagnosisReport(String traceId, boolean traceMissing, String note,
                                  RuleEngine.RuleReport ruleReport, long entryCount,
                                  long databaseCount, long inferredCount,
                                  List<AsyncSegmentAnalyzer.AsyncPhases> asyncPhases,
                                  List<LockWaitDetector.LockWait> lockWaits,
                                  ModelInvestigator.Investigation investigation) {}

    /** 异步分析任务。 */
    public record AnalysisJob(String jobId, String tenant, String traceId, String status,
                              long createdAtMs, long finishedAtMs, DiagnosisReport report,
                              String error) {}

    /** 人工反馈。 */
    public record Feedback(String jobId, String tenant, String rating, String comment,
                           long createdAtMs) {}

    public static final String STATUS_QUEUED = "QUEUED";
    public static final String STATUS_RUNNING = "RUNNING";
    public static final String STATUS_SUCCEEDED = "SUCCEEDED";
    public static final String STATUS_FAILED = "FAILED";

    private static final Set<String> RATINGS = Set.of("useful", "not_useful");
    private static final int MAX_SQL_SAMPLES = 10;
    private static final int MAX_LISTED_JOBS = 100;
    private static final int MAX_TRACE_ID_LENGTH = 256;
    /** 内存中保留的任务上限，超出时按创建时间淘汰最旧任务。 */
    private static final int MAX_STORED_JOBS = 500;
    /** 分析队列上限，超出后快速拒绝，避免任务无界堆积。 */
    private static final int MAX_QUEUED_JOBS = 200;
    private static final String TRACE_ID_PATTERN = "[0-9A-Za-z._-]+";

    private final OapClient oapClient;
    private final RuleEngine ruleEngine;
    private final ModelInvestigator modelInvestigator;
    private final AlertStore alertStore;
    private final SqlSanitizer sqlSanitizer;
    private final QuotaGuard quotaGuard;
    private final ConfigRegistry configRegistry;
    private final ExecutorService executor = new ThreadPoolExecutor(2, 2, 0L, TimeUnit.MILLISECONDS,
            new ArrayBlockingQueue<>(MAX_QUEUED_JOBS), runnable -> {
                Thread thread = new Thread(runnable, "pda-diagnosis-analysis");
                thread.setDaemon(true);
                return thread;
            }, new ThreadPoolExecutor.AbortPolicy());
    private final Map<String, AnalysisJob> jobs = new ConcurrentHashMap<>();
    private final Map<String, Feedback> feedback = new ConcurrentHashMap<>();

    public AnalysisService(OapClient oapClient, RuleEngine ruleEngine,
                           ModelInvestigator modelInvestigator, AlertStore alertStore,
                           SqlSanitizer sqlSanitizer, QuotaGuard quotaGuard,
                           ConfigRegistry configRegistry) {
        this.oapClient = oapClient;
        this.ruleEngine = ruleEngine;
        this.modelInvestigator = modelInvestigator;
        this.alertStore = alertStore;
        this.sqlSanitizer = sqlSanitizer;
        this.quotaGuard = quotaGuard;
        this.configRegistry = configRegistry;
    }

    /** 提交分析任务，立即返回 QUEUED；配额用尽或队列已满时拒绝。 */
    public AnalysisJob start(String traceId, String tenant) {
        if (traceId == null || traceId.isBlank()) {
            throw new IllegalArgumentException("traceId 不能为空");
        }
        if (traceId.length() > MAX_TRACE_ID_LENGTH) {
            throw new IllegalArgumentException("traceId 超过 " + MAX_TRACE_ID_LENGTH + " 个字符");
        }
        if (!traceId.matches(TRACE_ID_PATTERN)) {
            throw new IllegalArgumentException("traceId 含非法字符");
        }
        if (!quotaGuard.tryAcquireRun(tenant)) {
            throw new IllegalStateException("当日诊断运行配额已用尽");
        }
        AnalysisJob queued = new AnalysisJob(UUID.randomUUID().toString(), tenant, traceId,
                STATUS_QUEUED, System.currentTimeMillis(), 0, null, null);
        ConfigRegistry.DiagRun run = configRegistry.createRun(traceId);
        jobs.put(queued.jobId(), queued);
        pruneJobs();
        try {
            executor.submit(() -> runJob(queued, run.frozen(), tenant));
        } catch (RejectedExecutionException exception) {
            jobs.remove(queued.jobId());
            throw new IllegalStateException("分析队列已满，请稍后重试");
        }
        return queued;
    }

    /** 查询任务；跨租户返回 null（由调用方映射为 404）。 */
    public AnalysisJob get(String jobId, String tenant, boolean allTenants) {
        AnalysisJob job = jobs.get(jobId);
        if (job == null || (!allTenants && !job.tenant().equals(tenant))) {
            return null;
        }
        return job;
    }

    /** 最近任务，按创建时间倒序；管理员可跨租户。 */
    public List<AnalysisJob> list(String tenant, boolean allTenants) {
        return jobs.values().stream()
                .filter(job -> allTenants || job.tenant().equals(tenant))
                .sorted(Comparator.comparingLong(AnalysisJob::createdAtMs).reversed())
                .limit(MAX_LISTED_JOBS)
                .toList();
    }

    /** 登记人工反馈；任务不存在、跨租户或评价非法直接拒绝。 */
    public Feedback feedback(String jobId, String rating, String comment, String tenant,
                             boolean allTenants) {
        AnalysisJob job = get(jobId, tenant, allTenants);
        if (job == null) {
            throw new IllegalArgumentException("分析任务不存在：" + jobId);
        }
        if (rating == null || !RATINGS.contains(rating)) {
            throw new IllegalArgumentException("评价取值须为 useful 或 not_useful");
        }
        Feedback entry = new Feedback(jobId, job.tenant(), rating, comment,
                System.currentTimeMillis());
        feedback.put(jobId, entry);
        return entry;
    }

    public List<Feedback> feedbackList(String tenant, boolean allTenants) {
        return feedback.values().stream()
                .filter(entry -> allTenants || entry.tenant().equals(tenant))
                .sorted(Comparator.comparingLong(Feedback::createdAtMs).reversed())
                .toList();
    }

    private void runJob(AnalysisJob queued, ConfigRegistry.FrozenConfig frozen, String tenant) {
        jobs.put(queued.jobId(), new AnalysisJob(queued.jobId(), queued.tenant(), queued.traceId(),
                STATUS_RUNNING, queued.createdAtMs(), 0, null, null));
        try {
            DiagnosisReport report = buildReport(queued.traceId(), tenant, frozen);
            jobs.put(queued.jobId(), new AnalysisJob(queued.jobId(), queued.tenant(), queued.traceId(),
                    STATUS_SUCCEEDED, queued.createdAtMs(), System.currentTimeMillis(),
                    report, null));
            alertStore.record(queued.jobId(), queued.tenant(), report.ruleReport());
        } catch (Exception exception) {
            jobs.put(queued.jobId(), new AnalysisJob(queued.jobId(), queued.tenant(), queued.traceId(),
                    STATUS_FAILED, queued.createdAtMs(), System.currentTimeMillis(), null,
                    "分析失败：" + exception.getMessage()));
        }
    }

    private DiagnosisReport buildReport(String traceId, String tenant,
                                        ConfigRegistry.FrozenConfig frozen) {
        List<SpanView> spans = fetchSpans(traceId);
        TraceGraphBuilder.TraceGraph graph = TraceGraphBuilder.build(spans);
        RuleEngine.RuleReport ruleReport = ruleEngine.evaluate(traceId, spans);
        List<String> templates = SqlAggregator.aggregate(spans, MAX_SQL_SAMPLES).stream()
                .map(aggregate -> sqlSanitizer.sanitize(aggregate.template()).sanitized())
                .toList();
        List<AsyncSegmentAnalyzer.AsyncPhases> asyncPhases = spans.stream()
                .map(AsyncSegmentAnalyzer::analyze).flatMap(Optional::stream).toList();
        List<LockWaitDetector.LockWait> lockWaits = spans.stream()
                .map(LockWaitDetector::detect).flatMap(Optional::stream).toList();
        ModelInvestigator.Investigation investigation =
                modelInvestigator.investigate(tenant, ruleReport, templates, frozen);
        String note = graph.traceMissing()
                ? "OAP 不可用或该 Trace 不存在，报告仅含缺失说明" : null;
        return new DiagnosisReport(traceId, graph.traceMissing(), note, ruleReport,
                TraceGraphBuilder.countKind(spans, NodeKind.ENTRY),
                TraceGraphBuilder.countKind(spans, NodeKind.DATABASE),
                TraceGraphBuilder.countInferred(graph.roots()), asyncPhases, lockWaits,
                investigation);
    }

    private List<SpanView> fetchSpans(String traceId) {
        try {
            return oapClient.fetchSpans(traceId);
        } catch (OapClient.OapUnavailableException exception) {
            // T08：OAP 不可用不虚构数据，报告标注缺失。
            return List.of();
        }
    }

    /** 淘汰超出上限的最旧任务，同步清理其反馈，避免内存无界增长。 */
    private void pruneJobs() {
        while (jobs.size() > MAX_STORED_JOBS) {
            String oldest = jobs.values().stream()
                    .min(Comparator.comparingLong(AnalysisJob::createdAtMs))
                    .map(AnalysisJob::jobId)
                    .orElse(null);
            if (oldest == null || jobs.remove(oldest) == null) {
                return;
            }
            feedback.remove(oldest);
        }
    }
}
