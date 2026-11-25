package com.pda.monitor.diag.graph;

import com.pda.monitor.diag.model.SpanView;

import java.util.List;
import java.util.Optional;

/**
 * 异步线程池时段拆分（T05）。
 *
 * <p>把异步任务拆为“入队、排队、执行”三段：入队 = 出队前提交耗时，
 * 排队 = 入队到出队，执行 = 出队到 Span 结束。只有存在出队时间证据时
 * {@code verified=true}；缺少证据时排队与执行不可区分，明确标注未验证。</p>
 */
public final class AsyncSegmentAnalyzer {

    /** 异步任务时段；verified=false 表示排队/执行时段未验证。 */
    public record AsyncPhases(String serviceCode, String endpointName, long enqueueMs,
                              long queueWaitMs, long executeMs, boolean verified, String note) {}

    private static final List<String> ASYNC_COMPONENTS =
            List.of("threadpool", "thread.pool", "executor", "forkjoin", "async",
                    "completablefuture");
    private static final List<String> ASYNC_TAGS = List.of("async", "thread.pool.name");
    private static final String SUBMIT_KEYS = "queue.submit.time";
    private static final String ENQUEUE_KEY = "queue.enqueue.time";
    private static final String DEQUEUE_KEY = "queue.dequeue.time";

    private AsyncSegmentAnalyzer() {}

    /** 识别异步 Span 并拆分时段；非异步 Span 返回空。 */
    public static Optional<AsyncPhases> analyze(SpanView span) {
        if (span == null || !isAsync(span)) {
            return Optional.empty();
        }
        long submit = positiveLong(span, SUBMIT_KEYS);
        long enqueue = positiveLong(span, ENQUEUE_KEY);
        long dequeue = positiveLong(span, DEQUEUE_KEY);
        long enqueueMs = submit > 0 && enqueue > 0 ? Math.max(0, enqueue - submit) : 0;
        long queueWaitMs = queueWait(enqueue, dequeue, span.startTime());
        long executeStart = dequeue > 0 ? dequeue : span.startTime();
        long executeMs = Math.max(0, span.endTime() - executeStart);
        boolean verified = dequeue > 0;
        return Optional.of(new AsyncPhases(span.serviceCode(), span.endpointName(), enqueueMs,
                queueWaitMs, executeMs, verified,
                verified ? "存在出队时间证据，排队与执行时段已拆分"
                        : "缺少出队时间证据，排队与执行时段未验证"));
    }

    /** 是否异步任务：组件名或异步标记命中。 */
    static boolean isAsync(SpanView span) {
        String component = span.component() == null ? "" : span.component().toLowerCase();
        if (ASYNC_COMPONENTS.stream().anyMatch(component::contains)) {
            return true;
        }
        for (String key : ASYNC_TAGS) {
            String value = span.tag(key);
            if (value != null && !value.isBlank()) {
                return true;
            }
        }
        return false;
    }

    private static long queueWait(long enqueue, long dequeue, long spanStart) {
        if (enqueue > 0 && dequeue > 0) {
            return Math.max(0, dequeue - enqueue);
        }
        if (enqueue > 0) {
            return Math.max(0, spanStart - enqueue);
        }
        return 0;
    }

    private static long positiveLong(SpanView span, String key) {
        String raw = span.tag(key);
        if (raw == null) {
            return 0;
        }
        try {
            return Math.max(0, Long.parseLong(raw.strip()));
        } catch (NumberFormatException ignored) {
            return 0;
        }
    }
}
