package io.pda.probe;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;

/**
 * 敏感模式扫描（RULE-PROBE-09、FRULE-PROBE-05）：事件写入前只保留 SQL 模板；证据包上传前对字节
 * 做敏感模式扫描（password、passwd、pwd、token、secret、jdbc 连接串），命中即拒绝上传并计数。
 */
final class SensitivePatternScanner {
  private static final List<String> PATTERNS = List.of(
      "password", "passwd", "pwd=", "pwd =", "token", "secret", "jdbc:");

  private SensitivePatternScanner() {}

  /** 证据包字节是否命中敏感模式。 */
  static boolean matches(byte[] payload) {
    String text = new String(payload, StandardCharsets.ISO_8859_1).toLowerCase(Locale.ROOT);
    for (String pattern : PATTERNS) {
      if (text.contains(pattern)) {
        return true;
      }
    }
    return false;
  }

  /** SQL 文本是否携带参数值痕迹（简单启发：占位符外的引号包裹值）。 */
  static boolean containsLiteralValue(String sqlTemplate) {
    if (sqlTemplate == null) {
      return false;
    }
    String normalized = sqlTemplate.toLowerCase(Locale.ROOT);
    for (String pattern : PATTERNS) {
      if (normalized.contains(pattern)) {
        return true;
      }
    }
    // 引号包裹的字面量（'...'）视为携带参数值。
    return normalized.indexOf('\'') >= 0;
  }
}
