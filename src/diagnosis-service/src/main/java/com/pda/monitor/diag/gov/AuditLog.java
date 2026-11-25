package com.pda.monitor.diag.gov;

import org.springframework.stereotype.Component;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;

/**
 * 审计日志（M4）：记录每次诊断接口调用的主体、角色、租户、环境与结果。
 *
 * <p>内存环形缓冲，最多保留 {@value #MAX_ENTRIES} 条；不记录请求体、令牌与密钥。</p>
 */
@Component
public class AuditLog {

    /** 审计条目。 */
    public record Entry(long atMs, String method, String path, String principal, String role,
                        String tenant, String env, int status, long durationMs) {}

    private static final int MAX_ENTRIES = 1000;

    private final Deque<Entry> entries = new ArrayDeque<>();

    public synchronized void record(Entry entry) {
        entries.addLast(entry);
        while (entries.size() > MAX_ENTRIES) {
            entries.removeFirst();
        }
    }

    /** 最近 limit 条，按时间倒序。 */
    public synchronized List<Entry> list(int limit) {
        int size = Math.max(1, Math.min(limit, MAX_ENTRIES));
        List<Entry> all = new ArrayList<>(entries);
        List<Entry> tail = all.subList(Math.max(0, all.size() - size), all.size());
        List<Entry> reversed = new ArrayList<>(tail);
        java.util.Collections.reverse(reversed);
        return List.copyOf(reversed);
    }
}
