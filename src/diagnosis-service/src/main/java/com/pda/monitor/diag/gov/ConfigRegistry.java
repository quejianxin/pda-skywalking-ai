package com.pda.monitor.diag.gov;

import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicReference;

/**
 * 配置注册表（M4 / T17）：诊断运行冻结所引用版本。
 *
 * <p>规则：每次诊断运行创建时冻结当时的路由/模型/采集策略版本快照；
 * 运行进行中的配置切换不改动冻结快照，新运行采用新路由。</p>
 */
@Component
public class ConfigRegistry {

    /** 冻结的配置快照。 */
    public record FrozenConfig(String route, String model, String collectStrategy, long frozenAt) {}

    /** 诊断运行（带冻结配置）。 */
    public record DiagRun(String runId, String traceId, FrozenConfig frozen) {}

    private static final int MAX_RUNS = 500;

    private final AtomicReference<String> currentRoute = new AtomicReference<>("default-rule-route");
    private final AtomicReference<String> currentModel = new AtomicReference<>("none");
    private final AtomicReference<String> currentCollectStrategy = new AtomicReference<>("v1");
    private final Map<String, DiagRun> runs = new ConcurrentHashMap<>();

    /** 切换路由/模型（只影响新运行）；与创建运行互斥，避免冻结出混合快照。 */
    public synchronized void switchRoute(String route, String model) {
        if (route != null && !route.isBlank()) {
            currentRoute.set(route);
        }
        if (model != null && !model.isBlank()) {
            currentModel.set(model);
        }
    }

    /** 创建诊断运行：冻结当前版本（T17）；只保留最近 MAX_RUNS 条。 */
    public synchronized DiagRun createRun(String traceId) {
        String runId = UUID.randomUUID().toString();
        FrozenConfig frozen = new FrozenConfig(currentRoute.get(), currentModel.get(),
                currentCollectStrategy.get(), System.currentTimeMillis());
        DiagRun run = new DiagRun(runId, traceId, frozen);
        runs.put(runId, run);
        while (runs.size() > MAX_RUNS) {
            runs.values().stream()
                    .min(Comparator.comparingLong((DiagRun item) -> item.frozen().frozenAt()))
                    .map(DiagRun::runId)
                    .ifPresent(runs::remove);
        }
        return run;
    }

    /** 运行开始后路由再切换，冻结快照不变（T17 断言用）。 */
    public DiagRun getRun(String runId) {
        return runs.get(runId);
    }

    public String currentRoute() {
        return currentRoute.get();
    }

    public String currentModel() {
        return currentModel.get();
    }

    public String currentCollectStrategy() {
        return currentCollectStrategy.get();
    }

    public List<DiagRun> listRuns() {
        List<DiagRun> all = new ArrayList<>(runs.values());
        all.sort(Comparator.comparingLong((DiagRun run) -> run.frozen().frozenAt()).reversed());
        return List.copyOf(all);
    }
}
