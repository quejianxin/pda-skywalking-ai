package com.pda.monitor.diag.graph;

import com.pda.monitor.diag.model.SpanView;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

/** T04 锁等待与 T05 异步时段测试。 */
class LockWaitAndAsyncTest {

    private static SpanView span(String component, long start, long end,
                                 Map<String, String> tags) {
        return new SpanView("t", "s", 1, 0, "svc", "inst", "SELECT ... FOR UPDATE",
                "exit", "Database", component, "db", start, end, false, tags);
    }

    @Test
    @DisplayName("T04：同时具备锁信号与数据库会话证据才 verified")
    void lockWaitVerifiedWithSessionEvidence() {
        SpanView span = span("postgresql", 100, 900,
                Map.of("db.lock.type", "row", "db.session.id", "session-42",
                        "db.lock.wait.ms", "650"));
        Optional<LockWaitDetector.LockWait> wait = LockWaitDetector.detect(span);
        assertThat(wait).isPresent();
        assertThat(wait.get().verified()).isTrue();
        assertThat(wait.get().sessionId()).isEqualTo("session-42");
        assertThat(wait.get().waitMs()).isEqualTo(650);
    }

    @Test
    @DisplayName("T04：只有锁信号没有会话证据时不建立明确锁等待")
    void lockWaitUnverifiedWithoutSession() {
        SpanView span = span("postgresql", 100, 900, Map.of("db.lock.mode", "exclusive"));
        Optional<LockWaitDetector.LockWait> wait = LockWaitDetector.detect(span);
        assertThat(wait).isPresent();
        assertThat(wait.get().verified()).isFalse();
        assertThat(wait.get().waitMs()).isEqualTo(800);
    }

    @Test
    @DisplayName("T04：显式 0 等待时长不回退为 Span 时长")
    void lockWaitExplicitZeroStaysZero() {
        SpanView span = span("postgresql", 100, 900,
                Map.of("db.lock.type", "row", "db.session.id", "session-42",
                        "db.lock.wait.ms", "0"));
        Optional<LockWaitDetector.LockWait> wait = LockWaitDetector.detect(span);
        assertThat(wait).isPresent();
        assertThat(wait.get().waitMs()).isZero();
    }

    @Test
    @DisplayName("T04：无锁信号返回空")
    void noLockSignal() {
        assertThat(LockWaitDetector.detect(span("postgresql", 0, 10, Map.of()))).isEmpty();
    }

    @Test
    @DisplayName("T05：存在出队时间时拆出入队、排队与执行三段")
    void asyncPhasesVerified() {
        SpanView span = span("ThreadPoolExecutor", 1300, 1600,
                Map.of("queue.submit.time", "900", "queue.enqueue.time", "1000",
                        "queue.dequeue.time", "1300"));
        Optional<AsyncSegmentAnalyzer.AsyncPhases> phases = AsyncSegmentAnalyzer.analyze(span);
        assertThat(phases).isPresent();
        assertThat(phases.get().enqueueMs()).isEqualTo(100);
        assertThat(phases.get().queueWaitMs()).isEqualTo(300);
        assertThat(phases.get().executeMs()).isEqualTo(300);
        assertThat(phases.get().verified()).isTrue();
    }

    @Test
    @DisplayName("T05：缺少出队时间时不虚构排队与执行分界")
    void asyncPhasesUnverifiedWithoutDequeue() {
        SpanView span = span("executor", 0, 1000, Map.of("queue.enqueue.time", "200"));
        Optional<AsyncSegmentAnalyzer.AsyncPhases> phases = AsyncSegmentAnalyzer.analyze(span);
        assertThat(phases).isPresent();
        assertThat(phases.get().verified()).isFalse();
        assertThat(phases.get().queueWaitMs()).isZero();
    }

    @Test
    @DisplayName("T05：非异步 Span 不产生异步时段")
    void nonAsyncSpanIgnored() {
        assertThat(AsyncSegmentAnalyzer.analyze(span("tomcat", 0, 100, Map.of()))).isEmpty();
    }

    @Test
    @DisplayName("T05：异步标记标签也能识别")
    void asyncTagRecognized() {
        SpanView span = span("custom", 0, 100, Map.of("async", "true"));
        assertThat(AsyncSegmentAnalyzer.analyze(span)).isPresent();
    }

    @Test
    @DisplayName("图节点类型：验证通过的锁等待归 LOCK_WAIT")
    void graphKindUsesLockWait() {
        SpanView span = span("postgresql", 0, 100,
                Map.of("db.lock.type", "row", "db.session.id", "s-1"));
        assertThat(TraceGraphBuilder.kindOf(span)).isEqualTo(NodeKind.LOCK_WAIT);
        assertThat(TraceGraphBuilder.countKind(List.of(span), NodeKind.LOCK_WAIT)).isEqualTo(1);
    }
}
