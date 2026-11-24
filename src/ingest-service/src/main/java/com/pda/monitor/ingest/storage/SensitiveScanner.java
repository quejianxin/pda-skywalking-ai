package com.pda.monitor.ingest.storage;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;

/**
 * 证据包字节的敏感模式扫描。逐块扫描并保留尾部，避免整体读入内存。
 */
public class SensitiveScanner {

    private static final List<String> PATTERNS = List.of("password", "passwd", "pwd", "token", "secret", "jdbc:");
    private static final int MAX_PATTERN_LENGTH = PATTERNS.stream().mapToInt(String::length).max().orElse(1);

    private String tail = "";

    /**
     * 扫描当前数据块，命中任一敏感模式返回 true。
     */
    public boolean hasSensitive(byte[] data, int length) {
        String chunk = new String(data, 0, length, StandardCharsets.ISO_8859_1).toLowerCase(Locale.ROOT);
        String window = head() + chunk;
        for (String pattern : PATTERNS) {
            if (window.contains(pattern)) {
                return true;
            }
        }
        int keep = Math.min(window.length(), MAX_PATTERN_LENGTH - 1);
        tail = window.substring(window.length() - keep);
        return false;
    }

    private String head() {
        return tail.length() <= MAX_PATTERN_LENGTH - 1
                ? tail
                : tail.substring(tail.length() - (MAX_PATTERN_LENGTH - 1));
    }
}
