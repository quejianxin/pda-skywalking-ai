package io.pda.probe;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import java.io.OutputStream;

/**
 * 证据包生成（RULE-PROBE-14、COD-PROBE-04）：同一导出包标识下的两次 dump 归并为一个
 * ZIP 包后上传；包内只含 JFR 数据，不含参数与凭据。
 */
final class JfrPackageWriter {
  private JfrPackageWriter() {}

  /** 把两次 dump 归并为一个 ZIP 证据包。 */
  static void merge(List<Path> dumps, Path target) throws IOException {
    try (OutputStream outputStream = Files.newOutputStream(target);
        ZipOutputStream zip = new ZipOutputStream(outputStream)) {
      for (int index = 0; index < dumps.size(); index++) {
        Path dump = dumps.get(index);
        if (!Files.exists(dump)) {
          continue;
        }
        zip.putNextEntry(new ZipEntry("window-" + (index + 1) + ".jfr"));
        Files.copy(dump, zip);
        zip.closeEntry();
      }
    }
  }
}
