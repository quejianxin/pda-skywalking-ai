package com.pda.monitor.diag.gov;

import com.pda.monitor.diag.model.SpanView;
import com.pda.monitor.diag.rule.RuleEngine;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 规则评测（M4）：用内置黄金样本回归规则引擎，验证关键规则仍能命中。
 *
 * <p>样本覆盖慢 SQL、连接池等待、重复 SQL、异步排队与锁等待五类；
 * 评测是确定性的，不依赖 OAP、模型或外部数据。</p>
 */
@Component
public class EvaluationService {

    /** 单条样本结果。 */
    public record CaseResult(String caseId, String expectedRule, boolean hit, String note) {}

    /** 评测报告。 */
    public record EvaluationReport(int total, int passed, double passRate, long evaluatedAtMs,
                                   List<CaseResult> cases) {}

    private static final String EVAL_SERVICE = "eval-svc";

    private final RuleEngine ruleEngine;

    public EvaluationService(RuleEngine ruleEngine) {
        this.ruleEngine = ruleEngine;
    }

    /** 运行全部样本。 */
    public EvaluationReport run() {
        List<CaseResult> cases = List.of(
                evaluate("slow-sql", "R-DB-SLOW", slowSqlTrace()),
                evaluate("pool-wait", "R-POOL-WAIT", poolWaitTrace()),
                evaluate("repeated-sql", "R-SQL-REPEAT", repeatedSqlTrace()),
                evaluate("async-queue", "R-ASYNC-QUEUE", asyncQueueTrace()),
                evaluate("lock-wait", "R-LOCK-WAIT", lockWaitTrace()));
        int passed = (int) cases.stream().filter(CaseResult::hit).count();
        double passRate = Math.round(passed * 10000.0 / cases.size()) / 100.0;
        return new EvaluationReport(cases.size(), passed, passRate,
                System.currentTimeMillis(), cases);
    }

    private CaseResult evaluate(String caseId, String ruleId, List<SpanView> spans) {
        boolean hit = ruleEngine.evaluate("eval-" + caseId, spans).findings().stream()
                .anyMatch(finding -> ruleId.equals(finding.ruleId()));
        return new CaseResult(caseId, ruleId, hit, hit ? "命中预期规则" : "未命中预期规则");
    }

    private static List<SpanView> slowSqlTrace() {
        return List.of(
                entry(0, 0, 2000),
                span(1, "executeQuery", "Exit", "Database", "postgresql", 100, 900,
                        Map.of("db.statement", "SELECT 1 FROM orders")));
    }

    private static List<SpanView> poolWaitTrace() {
        return List.of(
                entry(0, 0, 1000),
                span(1, "getConnection", "Local", null, "HikariCP", 0, 300, Map.of()));
    }

    private static List<SpanView> repeatedSqlTrace() {
        List<SpanView> spans = new ArrayList<>();
        spans.add(entry(0, 0, 2000));
        for (int index = 0; index < 10; index++) {
            long start = 100L + index * 20L;
            spans.add(span(index + 1, "executeQuery", "Exit", "Database", "postgresql",
                    start, start + 10, Map.of("db.statement", "SELECT * FROM t WHERE id = ?")));
        }
        return spans;
    }

    private static List<SpanView> asyncQueueTrace() {
        return List.of(
                entry(0, 0, 2000),
                span(1, "submitTask", "Local", null, "ThreadPoolExecutor", 1300, 1600,
                        Map.of("queue.submit.time", "900", "queue.enqueue.time", "1000",
                                "queue.dequeue.time", "1300")));
    }

    private static List<SpanView> lockWaitTrace() {
        return List.of(
                entry(0, 0, 2000),
                span(1, "SELECT ... FOR UPDATE", "Exit", "Database", "postgresql", 100, 800,
                        Map.of("db.session.id", "session-42", "db.lock.type", "row")));
    }

    private static SpanView entry(int spanId, long start, long end) {
        return span(spanId, "GET:/eval", "Entry", null, "tomcat", start, end, Map.of());
    }

    private static SpanView span(int spanId, String endpoint, String type, String layer,
                                 String component, long start, long end,
                                 Map<String, String> tags) {
        return new SpanView("eval-trace", "eval-seg", spanId, -1, EVAL_SERVICE,
                "eval-inst", endpoint, type, layer, component, "eval-peer",
                start, end, false, tags);
    }
}
