package com.pda.monitor.diag.gov;

import com.pda.monitor.diag.model.SpanView;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * SQL 敏感参数脱敏（M4 / T16）：SQL 语句默认不保存绑定参数。
 *
 * <p>规则：ingest 侧只存 sqlTemplate（占位符语句，不含绑定值，M1 已实现——
 * 采集 Agent 不上报绑定参数）；本组件对可能混入语句文本的字面量做二次脱敏校验，
 * 并提供样本级验证：输入样本 SQL，输出脱敏后的形态供人工比对。</p>
 */
@Component
public class SqlSanitizer {

    public record SanitizeResult(String original, String sanitized, boolean changed,
                                 List<String> removedLiterals) {}

    /** 对单条 SQL 文本脱敏：字符串/数字字面量替换为占位符。 */
    public SanitizeResult sanitize(String sql) {
        if (sql == null || sql.isBlank()) {
            return new SanitizeResult(sql, sql, false, List.of());
        }
        List<String> removed = new java.util.ArrayList<>();
        StringBuilder builder = new StringBuilder(sql.length());
        int index = 0;
        while (index < sql.length()) {
            char current = sql.charAt(index);
            if (current == '\'') {
                int close = findStringClose(sql, index);
                removed.add(sql.substring(index, Math.min(close + 1, sql.length())));
                builder.append("'?'");
                index = close + 1;
            } else if (Character.isDigit(current)
                    && (index == 0 || !Character.isJavaIdentifierPart(sql.charAt(index - 1)))) {
                int end = index;
                while (end < sql.length() && (Character.isDigit(sql.charAt(end)) || sql.charAt(end) == '.')) {
                    end++;
                }
                removed.add(sql.substring(index, end));
                builder.append('?');
                index = end;
            } else {
                builder.append(current);
                index++;
            }
        }
        String sanitized = builder.toString();
        return new SanitizeResult(sql, sanitized, !sanitized.equals(sql), List.copyOf(removed));
    }

    /** 批量校验 Trace 中的 SQL 模板样本（T16 样本验证入口）。 */
    public List<SanitizeResult> verifySamples(List<SpanView> spans) {
        return spans.stream()
                .filter(span -> span.tag("db.statement") != null)
                .map(span -> sanitize(span.tag("db.statement")))
                .collect(Collectors.toList());
    }

    private static int findStringClose(String sql, int open) {
        int index = open + 1;
        while (index < sql.length()) {
            char current = sql.charAt(index);
            if (current == '\'' && index + 1 < sql.length() && sql.charAt(index + 1) == '\'') {
                index += 2;
                continue;
            }
            if (current == '\'') {
                return index;
            }
            index++;
        }
        return sql.length();
    }
}
