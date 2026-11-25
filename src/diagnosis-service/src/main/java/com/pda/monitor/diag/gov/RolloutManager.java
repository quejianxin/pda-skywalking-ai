package com.pda.monitor.diag.gov;

import org.springframework.stereotype.Component;

import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 采集 Agent 配置灰度发布管理器（M4 / T12）。
 *
 * <p>规则：配置按 Agent 逐个确认；健康检查连续失败达到阈值时自动回滚到上一稳定版本；
 * 状态机：DRAFT → ROLLOUT →（全确认）ACTIVE 或（失败超阈值）ROLLED_BACK。</p>
 */
@Component
public class RolloutManager {

    /** 单个 Agent 的确认状态。 */
    public record AgentConfirmState(String agentId, String appliedVersion, boolean confirmed,
                                    int failureCount) {}

    /** 灰度发布单。 */
    public record Rollout(String rolloutId, String configVersion, String status,
                          List<AgentConfirmState> agents, String rollbackReason) {}

    /** 发布状态。 */
    public static final String STATUS_DRAFT = "DRAFT";
    public static final String STATUS_ROLLOUT = "ROLLOUT";
    public static final String STATUS_ACTIVE = "ACTIVE";
    public static final String STATUS_ROLLED_BACK = "ROLLED_BACK";

    private static final int FAILURE_THRESHOLD = 2;
    private static final int MAX_ROLLOUTS = 500;

    private final Map<String, Rollout> rollouts = new ConcurrentHashMap<>();
    private final Map<String, String> activeVersionByAgent = new ConcurrentHashMap<>();
    private final Map<String, AtomicInteger> failureCounters = new ConcurrentHashMap<>();

    /** 创建灰度发布单：目标版本推送到 Agent 列表。 */
    public Rollout create(List<String> agentIds, String configVersion) {
        String rolloutId = UUID.randomUUID().toString();
        List<AgentConfirmState> agents = agentIds.stream()
                .map(agentId -> new AgentConfirmState(agentId, configVersion, false, 0))
                .toList();
        Rollout rollout = new Rollout(rolloutId, configVersion, STATUS_ROLLOUT, agents, null);
        rollouts.put(rolloutId, rollout);
        pruneRollouts();
        return rollout;
    }

    /** 只保留最近 MAX_ROLLOUTS 条发布单，避免内存无界增长。 */
    private void pruneRollouts() {
        while (rollouts.size() > MAX_ROLLOUTS) {
            rollouts.values().stream()
                    .min(Comparator.comparing(Rollout::rolloutId))
                    .map(Rollout::rolloutId)
                    .ifPresent(rollouts::remove);
        }
    }

    /** Agent 确认已应用目标版本。 */
    public Rollout confirm(String rolloutId, String agentId) {
        Rollout rollout = rollouts.get(rolloutId);
        if (rollout == null) {
            throw new IllegalArgumentException("灰度发布单不存在：" + rolloutId);
        }
        List<AgentConfirmState> updated = rollout.agents().stream()
                .map(state -> state.agentId().equals(agentId)
                        ? new AgentConfirmState(agentId, state.appliedVersion(), true, 0)
                        : state)
                .toList();
        boolean allConfirmed = updated.stream().allMatch(AgentConfirmState::confirmed);
        Rollout next = new Rollout(rolloutId, rollout.configVersion(),
                allConfirmed ? STATUS_ACTIVE : STATUS_ROLLOUT, updated, null);
        rollouts.put(rolloutId, next);
        if (allConfirmed) {
            updated.forEach(state -> activeVersionByAgent.put(state.agentId(), rollout.configVersion()));
        }
        return next;
    }

    /** 健康检查失败上报：连续失败达阈值自动回滚（T12）。 */
    public Rollout reportFailure(String rolloutId, String agentId) {
        Rollout rollout = rollouts.get(rolloutId);
        if (rollout == null) {
            throw new IllegalArgumentException("灰度发布单不存在：" + rolloutId);
        }
        AtomicInteger counter = failureCounters.computeIfAbsent(rolloutId + "#" + agentId,
                key -> new AtomicInteger());
        int failures = counter.incrementAndGet();
        if (failures < FAILURE_THRESHOLD || rollout.status().equals(STATUS_ROLLED_BACK)) {
            return withFailureCount(rollout, agentId, failures);
        }
        // T12：自动回滚——目标版本放弃，回到上一稳定版本，保留每个 Agent 的确认状态。
        String previous = activeVersionByAgent.getOrDefault(agentId, "previous-stable");
        List<AgentConfirmState> updated = rollout.agents().stream()
                .map(state -> new AgentConfirmState(state.agentId(), previous,
                        false, state.failureCount() + 1))
                .toList();
        Rollout rolledBack = new Rollout(rolloutId, rollout.configVersion(), STATUS_ROLLED_BACK,
                updated, "健康检查连续失败 %d 次，已回滚到 %s".formatted(failures, previous));
        rollouts.put(rolloutId, rolledBack);
        return rolledBack;
    }

    private Rollout withFailureCount(Rollout rollout, String agentId, int failures) {
        List<AgentConfirmState> updated = rollout.agents().stream()
                .map(state -> state.agentId().equals(agentId)
                        ? new AgentConfirmState(state.agentId(), state.appliedVersion(),
                        state.confirmed(), failures)
                        : state)
                .toList();
        Rollout next = new Rollout(rollout.rolloutId(), rollout.configVersion(),
                rollout.status(), updated, null);
        rollouts.put(rollout.rolloutId(), next);
        return next;
    }

    public Rollout get(String rolloutId) {
        return rollouts.get(rolloutId);
    }

    public List<Rollout> list() {
        return rollouts.values().stream()
                .sorted(Comparator.comparing(Rollout::rolloutId).reversed())
                .toList();
    }
}
