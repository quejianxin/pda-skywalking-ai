package io.pda.probe;

/** JSON 转义辅助（Reporter 批次头使用，与 EvidenceEvent 的转义保持一致）。 */
final class EvidenceEventHelper {
  private EvidenceEventHelper() {}

  static String escape(String value) {
    StringBuilder builder = new StringBuilder(value.length() + 8);
    for (int index = 0; index < value.length(); index++) {
      char current = value.charAt(index);
      String replacement = switch (current) {
        case '"' -> "\\\"";
        case '\\' -> "\\\\";
        case '\n' -> "\\n";
        case '\r' -> "\\r";
        case '\t' -> "\\t";
        default -> null;
      };
      if (replacement != null) {
        builder.append(replacement);
      } else {
        builder.append(current);
      }
    }
    return builder.toString();
  }
}
