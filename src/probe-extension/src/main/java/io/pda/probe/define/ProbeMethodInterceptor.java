package io.pda.probe.define;

import io.pda.probe.ActiveNodeTable;
import io.pda.probe.ProbeConfig;
import io.pda.probe.ProbeRuntime;
import java.lang.reflect.Method;
import org.apache.skywalking.apm.agent.core.plugin.interceptor.enhance.EnhancedInstance;
import org.apache.skywalking.apm.agent.core.plugin.interceptor.enhance.v2.InstanceMethodsAroundInterceptorV2;
import org.apache.skywalking.apm.agent.core.plugin.interceptor.enhance.v2.MethodInvocationContext;

/**
 * 目标方法拦截器（官方 v2 接口 {@code InstanceMethodsAroundInterceptorV2}）。
 *
 * <p>业务线程只做内存登记与入队（RULE-PROBE-12）：方法进入登记节点（REQ-PROBE-01），
 * 方法离开写 COMPLETED 终态并记录基线样本（RULE-PROBE-13）。SQL 节点按配置取模板（FLD-PROBE-09）。</p>
 */
public class ProbeMethodInterceptor implements InstanceMethodsAroundInterceptorV2 {

  public ProbeMethodInterceptor() {
    // 拦截器由 InterceptorInstanceLoader 在"目标类加载器的扩展 AgentClassLoader"中实例化，
    // 与 beforeMethod/afterMethod 同一加载器视图；运行时必须在此启动，
    // 否则 define 类（默认 AgentClassLoader）启动的线程守着另一份 ProbeRuntime 单例，
    // 事件永远进不了扫描/上报线程可见的队列（跨加载器单例分裂）。
    try {
      if (!ProbeConfig.isLoaded()) {
        ProbeConfig.load();
      }
      ProbeRuntime.start();
    } catch (Throwable throwable) {
      System.err.println("[pda-probe] 采集运行时启动失败，采集停用：" + throwable.getMessage());
    }
  }

  @Override
  public void beforeMethod(
      EnhancedInstance objInst,
      Method method,
      Object[] allArguments,
      Class<?>[] argumentsTypes,
      MethodInvocationContext context) throws Throwable {
    if (!ProbeConfig.isEnabled()) {
      return;
    }
    try {
      String entryKey = method.getDeclaringClass().getName() + "#" + method.getName();
      String nodeType = ProbeConfig.sqlTemplateFor(entryKey) != null ? "SQL" : "方法";
      ActiveNodeTable.ActiveNode node = ProbeRuntime.registerNode(entryKey, nodeType);
      bindNode(objInst, node);
    } catch (Throwable throwable) {
      // 采集异常不影响业务方法。
      System.err.println("[pda-probe] 登记失败：" + throwable.getMessage());
    }
  }

  @Override
  public Object afterMethod(
      EnhancedInstance objInst,
      Method method,
      Object[] allArguments,
      Class<?>[] argumentsTypes,
      Object ret,
      MethodInvocationContext context) throws Throwable {
    try {
      ActiveNodeTable.ActiveNode node = readNode(objInst);
      if (node != null && !node.hasEnd()) {
        String sqlTemplate = ProbeConfig.sqlTemplateFor(
            method.getDeclaringClass().getName() + "#" + method.getName());
        ProbeRuntime.completeNode(node, System.currentTimeMillis(), sqlTemplate);
      }
    } catch (Throwable throwable) {
      System.err.println("[pda-probe] 完成登记失败：" + throwable.getMessage());
    }
    return ret;
  }

  @Override
  public void handleMethodException(
      EnhancedInstance objInst,
      Method method,
      Object[] allArguments,
      Class<?>[] argumentsTypes,
      Throwable t,
      MethodInvocationContext context) {
    // 异常路径仍走 afterMethod 写终态；此处只留痕，不改变业务异常语义。
  }

  private static void bindNode(EnhancedInstance instance, ActiveNodeTable.ActiveNode node) {
    if (instance != null) {
      instance.setSkyWalkingDynamicField(node);
    }
  }

  private static ActiveNodeTable.ActiveNode readNode(EnhancedInstance instance) {
    if (instance == null) {
      return null;
    }
    Object field = instance.getSkyWalkingDynamicField();
    return field instanceof ActiveNodeTable.ActiveNode node ? node : null;
  }
}
