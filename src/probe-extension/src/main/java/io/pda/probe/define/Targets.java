package io.pda.probe.define;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;

/** 插桩目标解析：`类#方法` 逗号分隔（PDA_PROBE_TARGETS）。 */
final class Targets {
  private final List<String> classes;
  private final List<String> methods;

  private Targets(List<String> classes, List<String> methods) {
    this.classes = classes;
    this.methods = methods;
  }

  static Targets parse(String config) {
    LinkedHashSet<String> classes = new LinkedHashSet<>();
    LinkedHashSet<String> methods = new LinkedHashSet<>();
    if (config != null) {
      for (String entry : config.split(",")) {
        String item = entry.trim();
        int hash = item.indexOf('#');
        if (hash <= 0 || hash == item.length() - 1) {
          continue;
        }
        classes.add(item.substring(0, hash));
        methods.add(item.substring(hash + 1));
      }
    }
    return new Targets(List.copyOf(classes), List.copyOf(methods));
  }

  List<String> classes() {
    return classes;
  }

  List<String> methods() {
    return methods;
  }
}
