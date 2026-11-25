package com.pda.monitor.diag.gov;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.time.LocalDate;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 配额与熔断（M4）：按租户限制每日诊断运行数与模型调用数，模型连续失败自动熔断。
 *
 * <p>计数按自然日重置；熔断冷却期内拒绝模型调用，冷却结束进入半开状态（允许试探一次）。</p>
 */
@Component
public class QuotaGuard {

    /** 租户配额状态。 */
    public record State(String tenant, int runsUsed, int runsLimit, int modelCallsUsed,
                        int modelCallsLimit, boolean circuitOpen, String note) {}

    private static final int FAILURE_THRESHOLD = 3;
    private static final long COOLDOWN_MS = 60_000L;

    private final int runsLimit;
    private final int modelCallsLimit;
    private final Map<String, Counter> counters = new ConcurrentHashMap<>();

    public QuotaGuard(@Value("${pda.diag.quota.runs-per-day:100}") int runsLimit,
                      @Value("${pda.diag.quota.model-calls-per-day:50}") int modelCallsLimit) {
        this.runsLimit = Math.max(1, runsLimit);
        this.modelCallsLimit = Math.max(0, modelCallsLimit);
    }

    /** 申请一次诊断运行配额。 */
    public boolean tryAcquireRun(String tenant) {
        Counter counter = counter(tenant);
        synchronized (counter) {
            counter.rollDay();
            if (counter.runs >= runsLimit) {
                return false;
            }
            counter.runs++;
            return true;
        }
    }

    /** 申请一次模型调用配额；熔断或额度用尽返回 false。 */
    public boolean tryAcquireModelCall(String tenant) {
        Counter counter = counter(tenant);
        synchronized (counter) {
            counter.rollDay();
            if (isOpen(counter) || counter.modelCalls >= modelCallsLimit) {
                return false;
            }
            counter.modelCalls++;
            return true;
        }
    }

    public void recordModelSuccess(String tenant) {
        Counter counter = counter(tenant);
        synchronized (counter) {
            counter.failures = 0;
        }
    }

    public void recordModelFailure(String tenant) {
        Counter counter = counter(tenant);
        synchronized (counter) {
            counter.failures++;
            if (counter.failures >= FAILURE_THRESHOLD) {
                counter.openUntilMs = System.currentTimeMillis() + COOLDOWN_MS;
            }
        }
    }

    public boolean isCircuitOpen(String tenant) {
        Counter counter = counter(tenant);
        synchronized (counter) {
            counter.rollDay();
            return isOpen(counter);
        }
    }

    public State state(String tenant) {
        Counter counter = counter(tenant);
        synchronized (counter) {
            counter.rollDay();
            boolean open = isOpen(counter);
            return new State(tenant, counter.runs, runsLimit, counter.modelCalls,
                    modelCallsLimit, open,
                    open ? "模型调用熔断中，冷却后自动半开"
                            : counter.runs >= runsLimit ? "当日诊断运行配额已用尽" : "正常");
        }
    }

    public List<State> listStates() {
        return counters.keySet().stream().sorted(Comparator.naturalOrder())
                .map(this::state).toList();
    }

    private boolean isOpen(Counter counter) {
        if (counter.openUntilMs <= 0) {
            return false;
        }
        if (System.currentTimeMillis() < counter.openUntilMs) {
            return true;
        }
        // 冷却结束：进入半开状态，清零连续失败以便试探。
        counter.openUntilMs = 0;
        counter.failures = 0;
        return false;
    }

    private Counter counter(String tenant) {
        return counters.computeIfAbsent(tenant == null ? "unknown" : tenant,
                key -> new Counter());
    }

    private static final class Counter {
        private LocalDate day = LocalDate.now();
        private int runs;
        private int modelCalls;
        private int failures;
        private long openUntilMs;

        private void rollDay() {
            LocalDate today = LocalDate.now();
            if (!today.equals(day)) {
                day = today;
                runs = 0;
                modelCalls = 0;
                failures = 0;
                openUntilMs = 0;
            }
        }
    }
}
