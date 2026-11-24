package io.pda.probe.define;

import io.pda.probe.ProbeConfig;
import io.pda.probe.ProbeRuntime;
import java.util.List;
import org.apache.skywalking.apm.agent.core.plugin.interceptor.ConstructorInterceptPoint;
import org.apache.skywalking.apm.agent.core.plugin.interceptor.enhance.v2.ClassInstanceMethodsEnhancePluginDefineV2;
import org.apache.skywalking.apm.agent.core.plugin.interceptor.v2.InstanceMethodsInterceptV2Point;
import org.apache.skywalking.apm.agent.core.plugin.interceptor.v2.StaticMethodsInterceptV2Point;
import org.apache.skywalking.apm.agent.core.plugin.match.ClassMatch;
import org.apache.skywalking.apm.agent.core.plugin.match.MultiClassNameMatch;
import org.apache.skywalking.apm.agent.core.plugin.match.NameMatch;
import net.bytebuddy.description.method.MethodDescription;
import net.bytebuddy.matcher.ElementMatcher;
import net.bytebuddy.matcher.ElementMatchers;

/**
 * SkyWalking Agent 插件定义类（官方插件开发指南标准结构）。
 *
 * <p>按 {@code PDA_PROBE_TARGETS} 配置增强目标方法（`类#方法` 逗号分隔），注册到 Agent 插件目录
 * 即生效，移除 JAR 即回滚（BASE-M1-PROBE-01）。只新增本插件的拦截器，不改既有插件行为。
 * <p>注意：v2 拦截点（{@code getInstanceMethodsInterceptV2Points}）只被 v2 体系父类
 * {@code ClassInstanceMethodsEnhancePluginDefineV2} 消费；非 V2 父类
 * {@code ClassInstanceMethodsEnhancePluginDefine} 走 v1 增强链，v2 点会被直接忽略
 * （9.8.0 官方源码 {@code ClassEnhancePluginDefine#enhanceInstance} 只读 v1 点）。</p>
 */
public class ProbeInstrumentation extends ClassInstanceMethodsEnhancePluginDefineV2 {
  private static final String INTERCEPTOR = "io.pda.probe.define.ProbeMethodInterceptor";
  // 类加载早于构造器中的 ProbeConfig.load()，目标解析必须惰性执行。
  private volatile Targets targets;

  public ProbeInstrumentation() {
    // define 类在默认 AgentClassLoader 加载，enhanceClass() 在 premain 的 PluginFinder 阶段
    // 即被调用，因此这里必须先加载配置；运行时启动已移至 ProbeMethodInterceptor 构造器
    // （define 侧启动的线程会守着另一份 ProbeRuntime 单例，跨加载器不互通）。
    try {
      if (!ProbeConfig.isLoaded()) {
        ProbeConfig.load();
      }
    } catch (Throwable throwable) {
      System.err.println("[pda-probe] 配置加载失败，采集停用：" + throwable.getMessage());
    }
  }

  @Override
  protected ClassMatch enhanceClass() {
    List<String> classes = targets().classes();
    if (classes.size() == 1) {
      return NameMatch.byName(classes.get(0));
    }
    return MultiClassNameMatch.byMultiClassMatch(classes.toArray(new String[0]));
  }

  private Targets targets() {
    Targets local = targets;
    if (local == null) {
      synchronized (this) {
        if (targets == null) {
          targets = Targets.parse(ProbeConfig.targets());
        }
        local = targets;
      }
    }
    return local;
  }

  /** v2 实例方法拦截点：增强链实际消费的接口。 */
  @Override
  public InstanceMethodsInterceptV2Point[] getInstanceMethodsInterceptV2Points() {
    return new InstanceMethodsInterceptV2Point[] {
        new InstanceMethodsInterceptV2Point() {
          @Override
          public ElementMatcher<MethodDescription> getMethodsMatcher() {
            return ElementMatchers.namedOneOf(targets().methods().toArray(new String[0]));
          }

          @Override
          public String getMethodsInterceptorV2() {
            return INTERCEPTOR;
          }

          @Override
          public boolean isOverrideArgs() {
            return false;
          }
        }
    };
  }

  @Override
  public StaticMethodsInterceptV2Point[] getStaticMethodsInterceptV2Points() {
    return new StaticMethodsInterceptV2Point[0];
  }

  @Override
  public ConstructorInterceptPoint[] getConstructorsInterceptPoints() {
    return new ConstructorInterceptPoint[0];
  }

  @Override
  protected String[] witnessClasses() {
    return new String[0];
  }
}
