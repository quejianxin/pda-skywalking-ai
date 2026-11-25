package com.pda.monitor.diag.graph;

import com.pda.monitor.diag.model.SpanView;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/** T15：线程键含 JVM 实例，Pod 重启后复用线程 ID 不并入旧 JVM。 */
class ThreadAssociatorTest {

    private static SpanView span(String instance, long start, long end,
                                 Map<String, String> tags) {
        return new SpanView("t", "s", 1, 0, "svc", instance, "GET:/api",
                "entry", "Http", "tomcat", "peer", start, end, false, tags);
    }

    @Test
    @DisplayName("T15：不同实例复用相同线程 ID 不合并")
    void sameThreadIdDifferentInstanceNotMerged() {
        List<ThreadAssociator.ThreadGroup> groups = ThreadAssociator.associate(List.of(
                span("pod-a", 0, 100, Map.of("thread.id", "17")),
                span("pod-b", 0, 100, Map.of("thread.id", "17"))));
        assertThat(groups).hasSize(2);
        assertThat(groups).extracting(ThreadAssociator.ThreadGroup::threadKey)
                .containsExactlyInAnyOrder("pod-a/id:17", "pod-b/id:17");
    }

    @Test
    @DisplayName("T15：同实例同线程合并并累计耗时")
    void sameInstanceAndThreadMerged() {
        List<ThreadAssociator.ThreadGroup> groups = ThreadAssociator.associate(List.of(
                span("pod-a", 0, 100, Map.of("thread.id", "17", "thread.name", "http-nio-1")),
                span("pod-a", 200, 250, Map.of("thread.id", "17", "thread.name", "http-nio-1"))));
        assertThat(groups).hasSize(1);
        assertThat(groups.get(0).spanCount()).isEqualTo(2);
        assertThat(groups.get(0).totalMs()).isEqualTo(150);
        assertThat(groups.get(0).maxMs()).isEqualTo(100);
        assertThat(groups.get(0).threadName()).isEqualTo("http-nio-1");
    }

    @Test
    @DisplayName("T15：缺少服务实例时不参与关联，避免跨 JVM 误并")
    void missingInstanceExcluded() {
        List<ThreadAssociator.ThreadGroup> groups = ThreadAssociator.associate(List.of(
                span(null, 0, 100, Map.of("thread.id", "17")),
                span(" ", 0, 100, Map.of("thread.id", "18"))));
        assertThat(groups).isEmpty();
    }

    @Test
    @DisplayName("线程名可作为线程标识回退")
    void threadNameFallback() {
        List<ThreadAssociator.ThreadGroup> groups = ThreadAssociator.associate(List.of(
                span("pod-a", 0, 100, Map.of("thread.name", "worker-1"))));
        assertThat(groups).hasSize(1);
        assertThat(groups.get(0).threadKey()).isEqualTo("pod-a/name:worker-1");
    }

    @Test
    @DisplayName("无线程标识的 Span 不参与关联")
    void missingThreadExcluded() {
        assertThat(ThreadAssociator.associate(List.of(span("pod-a", 0, 100, Map.of()))))
                .isEmpty();
    }
}
