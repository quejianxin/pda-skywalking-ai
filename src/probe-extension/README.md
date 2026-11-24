# 证据采集扩展（PDA-PROBE）

以 SkyWalking Java Agent 插件形态实现的证据采集扩展：活跃执行表登记、超阈值本地触发、JFR 证据包导出与异步上报。规格见 `交付输出/业务单元/证据采集Agent/spec.md`（PDA-PROBE@0.2.4）。

## 形态与基座

- 以 **SkyWalking Agent 插件**（`skywalking-plugin.def` 注册点）实现，装入 Agent 插件目录即可生效，回滚即移除 JAR；复用 SkyWalking 公开上下文 API（`ContextManager`）读取 traceId/spanId，证据与标准链路同源。
- 不修改 OAP、BanyanDB、Horizon 与既有插件行为；业务线程只做内存登记与入队，JFR 导出、对象上传与批次上报在独立线程执行。
- 出站对接证据接入服务 `PDA-INGEST`：先 `PUT /evidence/objects/{objectKey}?checksum=` 上传证据包取得对象键，再 `POST /evidence/batches` 上报批次。

## 构建与测试

```bash
docker run --rm -v "$PWD/src/probe-extension:/w" -w /w -v ingest-m2:/root/.m2 \
  maven:3.9.12-eclipse-temurin-17 \
  mvn --batch-mode --no-transfer-progress verify
```

单元测试覆盖：队列优先级淘汰、基线 P95 计算、丢失计数与缺口区间、证据包敏感模式扫描、接入侧 HTTP 重试分类。全部使用 JDK 标准库，不依赖外部服务。

## 运行配置（环境变量）

| 变量 | 默认值 | 说明 |
|------|--------|------|
| `PDA_PROBE_ENABLED` | `true` | 采集总开关；运行时可由数据目录下 `collect-disabled` 标记文件关闭 |
| `PDA_PROBE_INSTANCE_ID` | 主机名 | 实例标识，进入事件与对象键 |
| `PDA_PROBE_INGEST_URL` | 空 | 接入服务根地址；为空时只采集与本地缓冲，不上报 |
| `PDA_PROBE_COLLECTOR_TOKEN` | 空 | 上报角色 Bearer 令牌；不写日志、不落盘 |
| `PDA_PROBE_DATA_DIR` | `./pda-probe-data` | 本地数据目录（JFR 仓库、基线落盘、缓冲状态） |
| `PDA_PROBE_TARGETS` | 空 | 插桩目标，`类#方法` 逗号分隔，如 `pda.m0.QueryServlet#doGet,pda.m0.AuditServlet#doGet` |
| `PDA_PROBE_SQL_TEMPLATES` | 空 | SQL 节点模板映射，`类#方法=SQL模板` 逗号分隔，模板含参数占位符、不含参数值 |
| `PDA_PROBE_SCAN_INTERVAL_MS` | `500` | 活跃表扫描周期 |
| `PDA_PROBE_FIXED_THRESHOLD_MS` | `3000` | 固定触发阈值 |
| `PDA_PROBE_BASELINE_FACTOR` | `3` | 基线 P95 乘数；阈值取两者较大值 |
| `PDA_PROBE_UNKNOWN_END_TIMEOUT_MS` | `600000` | 无 END 转未知结束的超时上限 |
| `PDA_PROBE_QUEUE_CAPACITY` | `10000` | 事件队列容量 |
| `PDA_PROBE_MAX_PINS` | `3` | 并发 pin 上限 |
| `PDA_PROBE_PIN_HOLD_MS` | `900000` | pin 持有时限（15 分钟） |
| `PDA_PROBE_JFR_MAX_AGE_MS` | `1800000` | JFR 录制 maxAge（30 分钟） |
| `PDA_PROBE_JFR_MAX_SIZE_BYTES` | `2147483648` | JFR 录制 maxSize（2 GB） |
| `PDA_PROBE_SECOND_DUMP_DELAY_MS` | `60000` | 触发后二次导出延迟 |
| `PDA_PROBE_BATCH_MAX_BYTES` | `5242880` | 单批次体积上限（5 MB） |
| `PDA_PROBE_BUFFER_MS` | `600000` | 断链本地缓冲上限（10 分钟） |
| `PDA_PROBE_OBJECT_MAX_BYTES` | `209715200` | 单证据包上限（200 MB） |

## 插桩边界

插件按 `PDA_PROBE_TARGETS` 配置增强目标方法（公开 SkyWalking 插件注册点，不改既有插件）。真实苍穹 7.0 的请求入口、异步执行模型与插桩点为 `TO_CONFIRM`（规格 `Q-PROBE-02`），进入 G2 前由项目方确认；本地验证使用模拟服务插桩点。

## 兼容性边界

- 本插件按 JDK 17 编译并使用 `jdk.jfr` 标准 API（`Recording.dump` 为 JDK 17+），目标环境以 JDK 17 为主；JDK 8 实例不加载本插件（不采集，规格 `Q-PROBE-01` 将替代方案另立 Unit）。
- JFR 采集范围限定 JDK 17 及以上合成验证；JDK 11–16 与 JDK 8 实例未在本轮验证（`NOT_RUN`）。

## SkyWalking 插件开发要点（实测结论）

以下为本轮 M1 集成中实测排障得出的要点，供后续维护：

1. **必须继承 v2 define 父类**：`ClassInstanceMethodsEnhancePluginDefine`（v1）的 `enhanceInstance()` 只读取 v1 拦截点，v2 拦截点被完全忽略——返回空的 v1 数组会导致"零增强、零错误"。继承 `ClassInstanceMethodsEnhancePluginDefineV2` 后，v1 方法已由父类实现（返回 null），子类只需实现 `enhanceClass()`、`getInstanceMethodsInterceptV2Points()`、`getConstructorsInterceptPoints()`。（官方源码：apache/skywalking-java `apm-sniffer/apm-agent-core`，9.8.0）
2. **bytebuddy 必须 shade relocation**：插件 JAR 中对 `net.bytebuddy` 的引用需 relocation 到 `org.apache.skywalking.apm.dependencies.net.bytebuddy`（Agent fat jar 自带该重定位包），否则 AgentClassLoader 抛 `NoClassDefFoundError`。
3. **跨加载器单例分裂**：`InterceptorInstanceLoader` 为每个目标类加载器新建扩展 AgentClassLoader，插件类会形成两份单例。运行时（扫描/上报线程）必须在拦截器构造器中启动；define 类构造器只做配置加载（`enhanceClass()` 在 premain PluginFinder 阶段即被调用，配置未加载会触发 "match class names is null" 使整个 Agent premain 失败）。
4. **触发与结束分离**：节点"已触发"（终止后续扫描判定）与"已结束"（写终态）是两个标志，复用同一标志会导致触发后无法收敛 COMPLETED 状态。
5. **插件类加载器解析不了 `java.net.http` 模块**：出站 HTTP 用 `HttpURLConnection`。
6. **Agent 日志最可靠**：容器内 jcmd/jstack attach 通常失败；排障优先看 `/skywalking/agent/logs/skywalking-api.log`、`docker logs` 与 `/proc/<pid>/task/*/comm`（真实 java pid 由 `pgrep -f java` 找，pid 1 是 docker-init）。
