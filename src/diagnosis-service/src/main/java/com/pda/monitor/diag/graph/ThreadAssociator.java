package com.pda.monitor.diag.graph;

import com.pda.monitor.diag.model.SpanView;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 线程关联（T15）：线程键 = 服务实例 + 线程标识。
 *
 * <p>服务实例标识 JVM 进程，Pod 重启后实例变化；即使新 JVM 复用了相同线程 ID，
 * 线程键也不同，不会与旧 JVM 的 Span 合并。缺少服务实例或线程标识的 Span 不参与关联。
 * 时间只取 Span 自身起止时间，不跨进程使用单调时钟。</p>
 */
public final class ThreadAssociator {

    /** 线程分组；threadKey 已包含服务实例，可直接作为跨 JVM 的唯一键。 */
    public record ThreadGroup(String serviceInstance, String threadKey, String threadName,
                              int spanCount, long totalMs, long maxMs) {}

    private static final List<String> THREAD_ID_KEYS = List.of("thread.id", "thread.id.long");
    private static final List<String> THREAD_NAME_KEYS = List.of("thread.name", "thread");
    private static final String ID_PREFIX = "id:";
    private static final String NAME_PREFIX = "name:";

    private ThreadAssociator() {}

    /** 按服务实例 + 线程标识分组，按总耗时倒序。 */
    public static List<ThreadGroup> associate(List<SpanView> spans) {
        if (spans == null || spans.isEmpty()) {
            return List.of();
        }
        Map<String, Accumulator> groups = new LinkedHashMap<>();
        for (SpanView span : spans) {
            String instance = blankToNull(span.serviceInstanceName());
            String threadKey = threadKey(span);
            if (instance == null || threadKey == null) {
                continue;
            }
            groups.computeIfAbsent(instance + "|" + threadKey,
                            ignored -> new Accumulator(instance, threadKey, threadName(span)))
                    .add(Math.max(0, span.endTime() - span.startTime()));
        }
        List<ThreadGroup> result = new ArrayList<>(groups.size());
        for (Accumulator accumulator : groups.values()) {
            result.add(accumulator.toGroup());
        }
        result.sort(Comparator.comparingLong(ThreadGroup::totalMs).reversed());
        return List.copyOf(result);
    }

    private static String threadKey(SpanView span) {
        String id = firstValue(span, THREAD_ID_KEYS);
        if (id != null) {
            return ID_PREFIX + id;
        }
        String name = firstValue(span, THREAD_NAME_KEYS);
        return name == null ? null : NAME_PREFIX + name;
    }

    private static String threadName(SpanView span) {
        return firstValue(span, THREAD_NAME_KEYS);
    }

    private static String firstValue(SpanView span, List<String> keys) {
        for (String key : keys) {
            String value = span.tag(key);
            if (value != null && !value.isBlank()) {
                return value.strip();
            }
        }
        return null;
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.strip();
    }

    /** 分组累加器；分组键已含实例，避免跨 JVM 合并。 */
    private static final class Accumulator {
        private final String instance;
        private final String threadKey;
        private final String threadName;
        private int spanCount;
        private long totalMs;
        private long maxMs;

        private Accumulator(String instance, String threadKey, String threadName) {
            this.instance = instance;
            this.threadKey = threadKey;
            this.threadName = threadName;
        }

        private void add(long durationMs) {
            spanCount++;
            totalMs += durationMs;
            maxMs = Math.max(maxMs, durationMs);
        }

        private ThreadGroup toGroup() {
            return new ThreadGroup(instance, instance + "/" + threadKey, threadName,
                    spanCount, totalMs, maxMs);
        }
    }
}
