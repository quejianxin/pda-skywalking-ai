package com.pda.monitor.diag.graph;

import com.pda.monitor.diag.model.SpanView;

import java.util.List;
import java.util.Optional;

/**
 * 数据库锁等待判定（T04）。
 *
 * <p>规则：只有同时具备“锁等待信号”和“数据库会话证据”时，才允许建立明确的锁等待边。
 * 仅有锁信号而没有会话证据时返回 {@code verified=false}，调用方不得据此建立锁关系，
 * 只能标注“未验证”。</p>
 */
public final class LockWaitDetector {

    /** 锁等待证据；sessionId 为空表示缺少数据库会话证据。 */
    public record LockWait(String sessionId, String lockType, long waitMs, boolean verified,
                           String note) {}

    private static final List<String> SESSION_KEYS =
            List.of("db.session.id", "db.session", "pg_backend_pid", "db.connection.id");
    private static final List<String> LOCK_TYPE_KEYS = List.of("db.lock.type", "db.lock.mode");
    private static final String WAIT_EVENT_KEY = "db.wait.event";
    private static final String WAIT_MS_KEY = "db.lock.wait.ms";

    private LockWaitDetector() {}

    /** 识别锁等待；无锁信号时返回空。 */
    public static Optional<LockWait> detect(SpanView span) {
        if (span == null) {
            return Optional.empty();
        }
        String lockType = firstValue(span, LOCK_TYPE_KEYS);
        if (lockType == null) {
            String waitEvent = span.tag(WAIT_EVENT_KEY);
            if (waitEvent != null && waitEvent.toLowerCase().contains("lock")) {
                lockType = waitEvent;
            }
        }
        if (lockType == null) {
            return Optional.empty();
        }
        String sessionId = firstValue(span, SESSION_KEYS);
        boolean verified = sessionId != null;
        long waitMs = waitMs(span);
        return Optional.of(new LockWait(sessionId, lockType, waitMs, verified,
                verified ? "存在数据库会话证据，可建立锁等待边"
                        : "缺少数据库会话证据，锁等待未验证"));
    }

    private static long waitMs(SpanView span) {
        String raw = span.tag(WAIT_MS_KEY);
        if (raw != null) {
            try {
                // 显式 0 表示无等待，不能被当作缺失而回退到 Span 时长。
                return Math.max(0, Long.parseLong(raw.strip()));
            } catch (NumberFormatException ignored) {
                // 非法等待时长回退到 Span 时长。
            }
        }
        return Math.max(0, span.endTime() - span.startTime());
    }

    private static String firstValue(SpanView span, List<String> keys) {
        for (String key : keys) {
            String value = span.tag(key);
            if (value != null && !value.isBlank()) {
                return value;
            }
        }
        return null;
    }
}
