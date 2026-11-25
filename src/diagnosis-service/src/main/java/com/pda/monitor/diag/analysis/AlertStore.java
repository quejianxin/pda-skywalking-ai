package com.pda.monitor.diag.analysis;

import com.pda.monitor.diag.rule.RuleEngine;
import org.springframework.stereotype.Component;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.UUID;

/**
 * 告警存储（M3）：诊断报告中的 critical 结论转为告警，支持确认。
 *
 * <p>内存环形缓冲，最多保留 {@value #MAX_ALERTS} 条；确认只改状态，不删除历史。</p>
 */
@Component
public class AlertStore {

    /** 告警。 */
    public record Alert(String alertId, String jobId, String tenant, String traceId, String ruleId,
                        String severity, String title, String detail, long createdAtMs,
                        boolean acknowledged) {}

    private static final int MAX_ALERTS = 500;

    private final Deque<Alert> alerts = new ArrayDeque<>();

    /** 记录报告中的 critical 结论，返回新增告警；告警继承任务租户。 */
    public synchronized List<Alert> record(String jobId, String tenant,
                                           RuleEngine.RuleReport report) {
        List<Alert> created = new ArrayList<>();
        for (RuleEngine.Finding finding : report.findings()) {
            if (!"critical".equals(finding.severity())) {
                continue;
            }
            Alert alert = new Alert(UUID.randomUUID().toString(), jobId, tenant, report.traceId(),
                    finding.ruleId(), finding.severity(), finding.title(), finding.detail(),
                    System.currentTimeMillis(), false);
            alerts.addFirst(alert);
            created.add(alert);
        }
        while (alerts.size() > MAX_ALERTS) {
            alerts.removeLast();
        }
        return List.copyOf(created);
    }

    /** 告警列表：管理员可跨租户，其他主体只看本租户。 */
    public synchronized List<Alert> list(String tenant, boolean allTenants, int limit) {
        int size = Math.max(1, Math.min(limit, MAX_ALERTS));
        List<Alert> visible = alerts.stream()
                .filter(alert -> allTenants || alert.tenant().equals(tenant))
                .limit(size)
                .toList();
        return List.copyOf(visible);
    }

    /** 确认告警；已确认时原样返回（幂等），不存在或跨租户返回 null。 */
    public synchronized Alert acknowledge(String alertId, String tenant, boolean allTenants) {
        List<Alert> rebuilt = new ArrayList<>(alerts.size());
        Alert matched = null;
        for (Alert alert : alerts) {
            if (alert.alertId().equals(alertId)
                    && (allTenants || alert.tenant().equals(tenant))) {
                matched = alert.acknowledged() ? alert
                        : new Alert(alert.alertId(), alert.jobId(), alert.tenant(),
                        alert.traceId(), alert.ruleId(), alert.severity(), alert.title(),
                        alert.detail(), alert.createdAtMs(), true);
                rebuilt.add(matched);
                continue;
            }
            rebuilt.add(alert);
        }
        if (matched == null) {
            return null;
        }
        alerts.clear();
        alerts.addAll(rebuilt);
        return matched;
    }
}
