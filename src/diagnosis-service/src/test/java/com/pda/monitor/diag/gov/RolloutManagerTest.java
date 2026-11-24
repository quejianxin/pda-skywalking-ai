package com.pda.monitor.diag.gov;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** 灰度发布测试（T12：失败自动回滚 + 逐 Agent 确认状态）。 */
class RolloutManagerTest {

    @Test
    @DisplayName("T12：全部 Agent 确认后 ACTIVE，逐个确认状态可见")
    void confirmFlowReachesActive() {
        RolloutManager manager = new RolloutManager();
        RolloutManager.Rollout rollout = manager.create(List.of("agent-a", "agent-b"), "config-v2");
        assertThat(rollout.status()).isEqualTo(RolloutManager.STATUS_ROLLOUT);
        rollout = manager.confirm(rollout.rolloutId(), "agent-a");
        assertThat(rollout.status()).isEqualTo(RolloutManager.STATUS_ROLLOUT);
        assertThat(rollout.agents()).anySatisfy(state -> {
            assertThat(state.agentId()).isEqualTo("agent-a");
            assertThat(state.confirmed()).isTrue();
        });
        rollout = manager.confirm(rollout.rolloutId(), "agent-b");
        assertThat(rollout.status()).isEqualTo(RolloutManager.STATUS_ACTIVE);
    }

    @Test
    @DisplayName("T12：健康检查连续失败达阈值自动回滚，回滚原因与状态可见")
    void failureTriggersAutoRollback() {
        RolloutManager manager = new RolloutManager();
        RolloutManager.Rollout rollout = manager.create(List.of("agent-a"), "config-v2");
        rollout = manager.reportFailure(rollout.rolloutId(), "agent-a");
        assertThat(rollout.status()).isEqualTo(RolloutManager.STATUS_ROLLOUT);
        rollout = manager.reportFailure(rollout.rolloutId(), "agent-a");
        assertThat(rollout.status()).isEqualTo(RolloutManager.STATUS_ROLLED_BACK);
        assertThat(rollout.rollbackReason()).contains("回滚");
        assertThat(rollout.agents().get(0).confirmed()).isFalse();
    }
}
