---
documentVersion: "2.1"
artifactId: "ART-M1-REQ-PROBE"
documentRole: "需求"
specSetId: "SPECSET-PDA-COSMIC7"
specSetVersion: "0.1.0"
snapshotId: "SNAPSHOT-M1-G1C-2"
snapshotRootHash: "04335bfa3a5c6d167bcd0823e0fb15e133017f59cbe9eb1314b8b19e6a2fb63d"
snapshotStatus: "DRAFT"
snapshotSealedAt: "2026-11-24T07:44:33Z"
unitIds: "PDA-PROBE"
sharedIds: ""
sourceUnitVersions: "PDA-PROBE@0.2.0"
sourceUnitHashes: "80cad30033088b9275b3e8074c6d5b2e2cb2595507b0f1c866f0dfc28699e2c6"
sourceMarkers: "unit:sources,unit:baseline.behaviors,unit:requirement.profile,unit:requirement.objectives,unit:requirement.summary,unit:requirement.rules,unit:requirement.processes,unit:requirement.flowchart,unit:requirement.sequence-diagram,unit:requirement.state-operations,unit:requirement.data,unit:requirement.coding,unit:requirement.field-rules,unit:requirement.field-linkages,unit:requirement.nfr,unit:scenario.bdd,unit:verification.conditions,unit:contract.catalog,unit:contract.operations,unit:contract.fields,unit:contract.errors,unit:domain.metadata"
reviewStatus: "DRAFT"
confirmedBy: ""
confirmedAt: ""
generatedAt: "2026-11-24T07:45:13Z"
---

# 客户化需求设计说明书 · 证据采集 Agent 侧

> 本文档用于确认客户目标、标品与本地实现差异、业务规则和验收口径。正文由当前统一交付规格生成；评审批注若改变业务事实，需先更新统一交付规格再重新生成本文档。
>
> 状态为 `DRAFT` 评审稿：来源候选 `SNAPSHOT-M1-G1C-2`（`DRAFT`），项目方已于 2026-11-24 答复 18 项确认清单，G1 评审结论仍为 `NOT_EVALUATED`。目标环境以 JDK 17 为主、少量 JDK 8，JFR 采集范围限定 JDK 11 及以上；真实苍穹入口与部署形态未确认，凡涉及目标环境的结论均标注为待确认。

<!-- GENERATED:START source=SPECSET-PDA-COSMIC7@0.1.0 snapshot=SNAPSHOT-M1-G1C-2 units=PDA-PROBE section=requirement -->
## 1. 文档目的与评审范围

本文档把 M1 采集侧（`PDA-PROBE`）的客户目标、业务规则、数据与接口边界、验收判据集中说明，供项目方确认需求时逐项核对。本文档只覆盖采集侧，接入侧（`PDA-INGEST`）另有一份说明书；两者通过证据批次上报与证据包上传两个接口成对衔接。

| 纳入业务单元 | 公共规则 | 跨单元流程 | 排除范围 | 来源文档 |
|---|---|---|---|---|
| `PDA-PROBE` v0.2.0（SHA256 `80cad30033088b9275b3e8074c6d5b2e2cb2595507b0f1c866f0dfc28699e2c6`） | 无 Shared；项目公共信息只作为生成依据，不进入客户正文 | 证据批次上报 `CTR-PROBE-01` 对 `CTR-INGEST-01`；证据包上传 `CTR-PROBE-02` 对 `CTR-INGEST-03` | `PDA-INGEST` 内部处理、执行关系图（M2）、规则与 AI 诊断（M3）、权限审计台（M4）、OAP 与 BanyanDB 改造 | `业务单元/证据采集Agent/spec.md` |

本说明书不构成 G1 通过；项目方已于 2026-11-24 答复确认清单（答复记录见 `项目级材料/M1业务确认回复记录.md`），仍有真实苍穹入口、部署形态与认证方式待确认。

## 2. 业务背景、目标、范围与非范围

| 目标ID | 需求ID | 需求名称 | 目标来源 | 目标类型 | 当前问题与影响 | 目标结果 | 现状基线 | 目标值/判定标准 | 测量口径/环境/时间窗 | 范围内 | 范围外 | 确认状态 |
|---|---|---|---|---|---|---|---|---|---|---|---|---|
| OBJ-PROBE-01 | REQ-PROBE-01 | 活跃执行表登记 | SRC-M1-SPEC | 可观测性 | 无法看到进行中请求，卡顿时只能等请求结束再看链路 | 慢请求进行中即可查到节点状态 | 无活跃表 | 慢请求进行中时活跃表存在该节点且状态为 RUNNING | 本地合成服务注入慢调用，触发后 1 秒内查询 | 活跃表与状态 | 执行图与关联分析 | 已确认 |
| OBJ-PROBE-02 | REQ-PROBE-02 | 超阈值本地触发 | SRC-M1-SPEC | 时效性 | 卡顿只能事后发现，故障窗口证据缺失 | 请求未结束时本地判定并触发 | 无触发器 | 请求耗时达到判定阈值时触发记录时间早于请求结束时间 | 本地合成慢 3 秒请求，观察触发与结束时间戳 | 本地触发判定 | 生产误报率调优 | 已确认 |
| OBJ-PROBE-03 | REQ-PROBE-03 | JFR 滚动录制与导出 | SRC-M1-SPEC | 证据完整性 | 无卡顿前运行数据，无法回看故障前状态 | 导出证据包覆盖触发前后窗口 | 无 JFR 管理 | 同一证据包两次导出合起来覆盖触发前不少于 10 分钟、触发后不少于 60 秒，且标注缺口 | 本地合成触发后解析导出文件时间范围 | 滚动录制与导出 | 跨实例冻结命令 | 已确认 |
| OBJ-PROBE-04 | REQ-PROBE-04 | 有界事件流与丢失可见 | SRC-M1-SPEC | 稳定性 | 事件洪峰可能积压，采集反过来拖慢业务 | 队列有界且丢弃可见 | 无事件流 | 注入事件量超过队列容量（初值 10000 条）时业务请求成功率不变，丢失计数与覆盖区间可读出 | 本地合成注入洪峰，比对业务成功率与计数 | 队列与计数 | 全量事件无损 | 已确认 |
| OBJ-PROBE-05 | REQ-PROBE-05 | 断链本地保留与幂等补传 | SRC-M1-SPEC | 连续性 | 断链会丢证据，故障期证据缺失 | 断链期间业务不受影响，保留期内证据恢复后补齐 | 无上报 | 断开接入侧 5 分钟后恢复，业务成功率不变，接入侧按 `eventId` 无重复；达到缓冲上限时按限额丢弃且计数一致 | 本地断开接入端并恢复，核对记录数与业务成功率 | 本地补传 | 跨机房容灾 | 已确认 |
| OBJ-PROBE-06 | REQ-PROBE-06 | Trace 关联与缺失标注 | SRC-M1-SPEC | 可追溯性 | 证据与标准链路对不上，无法定位到具体链路 | 证据可按 `traceId` 对齐，缺失时标注 | 无关联 | 有上下文时证据含 `traceId`；上下文缺失时标注 TRACE_MISSING 且不写入编造值 | 本地合成有上下文与无上下文两种请求 | Trace 关联 | OAP 侧改造 | 已确认 |
| OBJ-PROBE-07 | REQ-PROBE-07 | 参数与文件脱敏 | SRC-M1-SPEC | 安全合规 | 事件与 JFR 可能带参数明文，存在敏感数据外泄风险 | 参数不进入事件，证据包不含凭据与参数明文 | 无脱敏逻辑 | 含敏感值的请求在事件、导出证据包与接入侧均无明文 | 本地注入敏感参数，扫描事件与证据包字节 | 事件与证据包脱敏 | 数据库侧审计 | 已确认 |
| OBJ-PROBE-08 | REQ-PROBE-08 | 采集降级开关 | SRC-M1-SPEC | 可控性 | 无关闭手段，排障期间无法止损 | 可关闭采集且不影响业务与 Trace | 无开关 | 关闭后不再产生新证据，业务成功率与 Trace 上报不变 | 本地切换开关后重复请求 | 本地开关 | 远程集中配置 | 已确认 |
| OBJ-PROBE-09 | REQ-PROBE-09 | 异步上报线程归属 | SRC-M1-SPEC | 性能隔离 | 上报若在业务线程会拖慢请求，采集成为故障源 | 上传与重试不在业务线程执行 | 无上报线程 | 业务线程无网络调用栈；上报与上传线程独立且有界 | 本地线程栈抽样与接入侧断开观察 | 线程归属 | 系统级调优 | 已确认 |
| OBJ-PROBE-10 | REQ-PROBE-10 | 未完成节点状态与迟到补齐 | SRC-M1-SPEC | 证据完整性 | 无 END 的节点无法判定终态，长事务被当成已完成 | 超时节点标记未知结束，迟到 END 可补齐 | 无状态收敛 | 超时无 END 的节点为 UNKNOWN_END；迟到 END 后最新状态为 COMPLETED 且历史行保留 | 本地人为缺失 END 与延迟发送 END | 节点状态收敛 | 长事务语义调优 | 已确认 |

## 3. 当前现状与目标流程

### 3.1 当前业务与系统现状

本地 M0 基线（`API-PDA-MONITOR` v0.1.0）只验证了标准 Trace 上报与本地监控栈运行：请求结束后可以在 SkyWalking 与 OAP 上看到链路，但请求进行中没有可查询的结构化视图，也没有卡顿发生前一段时间的运行数据。运维值班人员在业务变慢时只能等请求结束再看链路，或依赖事后指标判断，故障发生瞬间的现场（线程、锁、GC、慢 SQL）无法回看。

采集侧当前没有任何本地留存与上报通道：没有活跃执行表、没有本地触发判定、没有 JFR 管理与证据包、没有事件队列与补传缓冲。真实苍穹的请求入口与异步执行模型尚未取得，属于待确认项（`Q-PROBE-02`）；目标 JDK 已确认为以 JDK 17 为主、少量 JDK 8，JFR 采集范围限定 JDK 11 及以上（`Q-PROBE-01`）；因此本说明书中凡涉及目标环境的事实都只是需求判据，不是已核实的现场行为。

M0 已冻结的 Trace 通道保持不变：本 Unit 在其上新增采集扩展，不修改 OAP、BanyanDB、Horizon 与既有插件行为。

### 3.2 目标业务流程

| 流程ID | 需求ID | 类型 | 触发 | 角色动作 | 系统处理 | 状态变化 | 下游影响 | 可观察结果 |
|---|---|---|---|---|---|---|---|---|
| FLOW-PROBE-01 | REQ-PROBE-01 | 采集 | 请求进入被增强的方法 | 无 | 登记节点并起算耗时 | 无到 RUNNING | 活跃表可查 | 活跃表出现节点 |
| FLOW-PROBE-02 | REQ-PROBE-02 | 判定 | 扫描周期到达 | 无 | 按基线与固定阈值判定，并维护操作基线 | RUNNING 保持 | 无 | 触发记录产生，基线值可读 |
| FLOW-PROBE-03 | REQ-PROBE-03 | 导出 | 触发命中 | 无 | 申请 pin、导出、60 秒后二次导出、上传证据包 | RUNNING 保持 | 本地磁盘与对象存储写入 | 证据包与对象键产生 |
| FLOW-PROBE-04 | REQ-PROBE-05 | 补传 | 上报或上传失败 | 无 | 本地保留、退避、补传 | 缓冲状态变化 | 接入侧记录补齐 | 无重复记录 |
| FLOW-PROBE-05 | REQ-PROBE-10 | 收敛 | 请求结束、超时或迟到 END | 无 | 置终态或追加更新行 | RUNNING 到 COMPLETED 或 UNKNOWN_END；UNKNOWN_END 到 COMPLETED | 接入侧按节点键更新 | 最新状态可查且历史行保留 |
| FLOW-PROBE-06 | REQ-PROBE-07 | 脱敏 | 事件写入前与证据包上传前 | 无 | 保留模板、过滤事件类型、扫描敏感模式 | 无状态变化 | 命中即拒绝上传并计数 | 事件与证据包无明文 |

### 3.3 整体流程图

```mermaid
flowchart TD
    A["请求进入 REQ-PROBE-01"] --> B["登记节点 RUNNING RULE-PROBE-01"]
    B --> C{"扫描周期到达 RULE-PROBE-02"}
    C -->|未超阈值| C
    C -->|超阈值| D{"申请 pin 未达上限 RULE-PROBE-03"}
    D -->|达到上限 BDD-PROBE-04| E["拒绝并计数"]
    D -->|成功| F["导出并 60 秒后二次导出 RULE-PROBE-04"]
    F --> G{"敏感模式扫描 RULE-PROBE-09"}
    G -->|命中 ERR-PROBE-07| H["拒绝上传并计数"]
    G -->|通过| I["上传证据包取得对象键 RULE-PROBE-14"]
    I --> J["元数据入队 RULE-PROBE-12"]
    J --> K{"队列有容量 RULE-PROBE-06"}
    K -->|否| L["按优先级丢弃并更新计数与区间 RULE-PROBE-06"]
    K -->|是| M["独立线程上报 REQ-PROBE-05"]
    M --> N{"接入侧响应"}
    N -->|成功或部分失败| O["更新接收计数或重试失败项 RULE-PROBE-07"]
    N -->|400 或 401 ERR-PROBE-01| P["丢弃并计数"]
    N -->|429 或 503 ERR-PROBE-05| Q{"未超缓冲上限 RULE-PROBE-07"}
    Q -->|是| M
    Q -->|否| L
    B --> R{"请求结束"}
    R -->|有 END BDD-PROBE-01| S["状态 COMPLETED ST-PROBE-02"]
    R -->|超时无 END RULE-PROBE-10| T["状态 UNKNOWN_END 并上报 ST-PROBE-03"]
    T -->|迟到 END BDD-PROBE-12| U["追加 COMPLETED 更新行 ST-PROBE-04"]
    O --> V["结束"]
    P --> V
    L --> V
    S --> V
    U --> V
```

流程说明：主链路从请求进入开始，业务线程只做内存登记（`REQ-PROBE-01`）。扫描命中后依次经过 pin 申请（`RULE-PROBE-03`）、两次导出（`RULE-PROBE-04`）、脱敏扫描（`RULE-PROBE-09`）、证据包上传（`RULE-PROBE-14`）、元数据入队（`RULE-PROBE-12`）与独立线程上报（`REQ-PROBE-05`）。上报结果分三类：成功或部分失败时更新计数或重试失败项；`400`/`401` 直接丢弃并计数；`429`/`503` 在缓冲上限内重试、超限按优先级丢弃。节点状态支线独立推进：有 END 转 `COMPLETED`，超时无 END 转 `UNKNOWN_END`，迟到 END 追加 `COMPLETED` 更新行。

### 3.4 跨系统业务时序图

```mermaid
sequenceDiagram
    participant B as 业务线程
    participant C as 采集与扫描线程
    participant E as 导出与上传线程
    participant S as 对象存储
    participant N as 上报线程
    participant I as 接入侧
    B->>C: REQ-PROBE-01 登记节点并入队
    C->>C: RULE-PROBE-01 每 500 毫秒扫描并判定阈值
    C->>E: RULE-PROBE-02 触发并申请 pin
    E->>E: RULE-PROBE-04 触发时导出并按需在 60 秒后二次导出
    E->>S: RULE-PROBE-14 上传证据包（对象键与校验和）
    alt BDD-PROBE-15 上传成功
        S-->>E: 对象键与校验和
    else ERR-PROBE-06 或 ERR-PROBE-07 或 ERR-PROBE-08 校验失败、过大或未认证
        S-->>E: 400、413 或 401，丢弃并计数
    else ERR-PROBE-09 过载或存储不可用
        S-->>E: 429 或 503，退避重试
    end
    E->>N: RULE-PROBE-12 证据元数据入队
    N->>I: REQ-PROBE-05 上报批次
    alt BDD-PROBE-06 落库成功
        I-->>N: PERSISTED 与已接收计数
    else BDD-PROBE-05 部分失败
        I-->>N: PARTIAL 与失败事件列表
        N->>I: RULE-PROBE-07 重试失败项
    else ERR-PROBE-01 或 ERR-PROBE-02 校验失败或未认证
        I-->>N: 400 或 401，丢弃并计数
    else ERR-PROBE-04 或 ERR-PROBE-05 过载或存储不可用
        I-->>N: 429 或 503，退避重试
        N->>N: RULE-PROBE-07 本地保留，超过缓冲上限后按限额丢弃并计数
    end
```

## 4. 适用角色与权限

| 角色ID | 角色 | 可执行操作 | 权限边界 |
|---|---|---|---|
| ROLE-OPS | 运维值班人员 | 查看活跃表与触发记录、查看证据包与接入侧查询结果、判断是否需要排障 | 只读；不修改采集配置，不接触业务数据 |
| ROLE-MAINT | 监控工程维护方 | 安装与升级扩展、调整阈值/窗口/容量等可调初值、切换采集降级开关 | 只能通过本地配置文件与安装目录操作；权限边界受目标环境运维制度约束（待确认，`Q-PROBE-06`） |

采集侧无界面，角色操作均通过配置文件、日志与接入侧查询间接体现；本 Unit 不提供页面级权限控制。

## 5. 用户故事与业务规则

| 需求ID | 故事ID | 场景 | 角色ID | 规则引用 | 验收场景引用 | 技术设计引用 | 接口约定引用 |
|---|---|---|---|---|---|---|---|
| REQ-PROBE-01 | STORY-PROBE-01 | 慢请求进行中可查到活跃节点 | ROLE-OPS | RULE-PROBE-01 | BDD-PROBE-01 | 待设计 | N/A |
| REQ-PROBE-02 | STORY-PROBE-02 | 请求未结束即本地触发 | ROLE-OPS | RULE-PROBE-02、RULE-PROBE-13 | BDD-PROBE-02 | 待设计 | N/A |
| REQ-PROBE-03 | STORY-PROBE-03 | 导出卡顿前后窗口证据包 | ROLE-OPS | RULE-PROBE-03、RULE-PROBE-04、RULE-PROBE-05、RULE-PROBE-14 | BDD-PROBE-03、BDD-PROBE-04、BDD-PROBE-14、BDD-PROBE-15 | 待设计 | CTR-PROBE-02 |
| REQ-PROBE-04 | STORY-PROBE-04 | 洪峰丢弃可见且不阻塞业务 | ROLE-OPS | RULE-PROBE-06 | BDD-PROBE-05 | 待设计 | N/A |
| REQ-PROBE-05 | STORY-PROBE-05 | 断链保留与恢复后补传 | ROLE-OPS | RULE-PROBE-07 | BDD-PROBE-06 | 待设计 | CTR-PROBE-01 |
| REQ-PROBE-06 | STORY-PROBE-06 | 证据与标准链路对齐 | ROLE-OPS | RULE-PROBE-08 | BDD-PROBE-07、BDD-PROBE-08、BDD-PROBE-13 | 待设计 | N/A |
| REQ-PROBE-07 | STORY-PROBE-07 | 事件与证据包不含参数明文 | ROLE-OPS | RULE-PROBE-09 | BDD-PROBE-09 | 待设计 | N/A |
| REQ-PROBE-08 | STORY-PROBE-08 | 排障期间可关闭采集 | ROLE-MAINT | RULE-PROBE-11 | BDD-PROBE-10 | 待设计 | N/A |
| REQ-PROBE-09 | STORY-PROBE-09 | 上报不占用业务线程 | ROLE-OPS | RULE-PROBE-12 | BDD-PROBE-11 | 待设计 | N/A |
| REQ-PROBE-10 | STORY-PROBE-10 | 未完成节点终态可判定并补齐 | ROLE-OPS | RULE-PROBE-10 | BDD-PROBE-12 | 待设计 | N/A |

### 5.1 需求逐项说明

#### 5.1.1 REQ-PROBE-01 活跃执行表登记

**背景与目的**：目前请求进行中没有任何结构化视图，运维只能等请求结束。本项要求在目标 JVM 内维护活跃执行表，使“现在哪个请求、哪个方法、哪个 SQL 还在跑、已经跑了多久”可以被查到。范围只到登记与查询，不做执行关系分析与图形化展示。

**入口与前置**：扩展安装并启用后自动生效，无人工入口。前置是扩展已加载（`ST-PROBE-01`）；若扩展关闭则不登记（`ST-PROBE-01` 的禁止结果）。真实苍穹的请求入口与插桩点尚未确认（`Q-PROBE-02`），本项只约定“被增强方法进入即登记”这一行为。

**完整过程**：请求进入被增强的方法时，采集侧在内存登记一个节点，记录实例标识、事件类型、开始时间与节点键，状态为 `RUNNING`（`RULE-PROBE-01`）。请求继续执行期间，节点一直保留在活跃表中；定时扫描每 500 毫秒读取一次活跃节点并计算已耗时。请求结束时按 `ST-PROBE-02` 转 `COMPLETED`；无 END 时按 `REQ-PROBE-10` 收敛。下游影响是接入侧可以获得同一节点键的后续状态事件。

**规则与边界**：节点键由实例、入口标识、节点类型与开始时刻组成，是接入侧更新同一节点的依据；扫描周期 500 毫秒与节点状态枚举均为可调初值。空值处理：链路标识与片段标识缺失时写哨兵值 `TRACE_MISSING`（见 `REQ-PROBE-06`）。

**数据**：`FLD-PROBE-04` 实例标识（64 字符，必填）、`FLD-PROBE-05` 事件类型（六类枚举）、`FLD-PROBE-06` 节点状态（`RUNNING`/`COMPLETED`/`UNKNOWN_END`）、`FLD-PROBE-07` 开始时间（毫秒）、`FLD-PROBE-13` 节点键（128 字符）、`FLD-PROBE-14` 事件发生时间。全部只读生成，不允许人工编辑。

**状态、权限与异常**：无权限分支；扩展关闭时不登记且不产生证据。活跃表本身只存在内存，进程重启后丢失，这一点在范围外说明中单列。

**验收口径**：慢请求进行中查询活跃表，应存在该节点且状态为 `RUNNING`（`TCOND-PROBE-01`）；请求结束后状态转 `COMPLETED`；节点缺失或状态错误即判失败。判定环境为本地合成服务，时间窗为触发后 1 秒内。

#### 5.1.2 REQ-PROBE-02 超阈值本地触发

**背景与目的**：卡顿如果只在请求结束后才被发现，就失去了“事前现场”。本项要求在请求仍然进行时由本地判定是否超阈值并立即触发，减少对人工观察与事后指标的依赖。

**入口与前置**：随扫描周期自动执行，无人工入口。前置是活跃表可用且节点未结束。

**完整过程**：扫描周期到达时，对每个未结束节点计算已耗时，与判定阈值比较：阈值取“操作基线 P95 × 系数（初值 3）”与“固定阈值 3 秒”中的较大值；基线样本不足或缺失时只用固定阈值（`RULE-PROBE-02`）。命中后生成触发记录，触发时间必须早于请求结束时间。

**规则与边界**：操作基线按“操作类型 + 入口标识”维护，窗口为最近 24 小时滑动，样本下限 100 条，每 5 分钟重算并落本地文件；冷启动无基线时只用固定阈值，样本达标后自动启用基线阈值（`RULE-PROBE-13`）。系数、固定阈值、窗口与样本下限均为可调初值。

**数据**：`FLD-PROBE-08` 已耗时（整数，毫秒）为扫描时计算的中间值，不持久化；基线值与启停状态落本地文件供核对。

**状态、权限与异常**：无权限分支。节点在扫描间隔内结束属于正常竞争，此时以“是否已产生触发记录”与“触发时间是否早于结束时间”判定；未触发即视为该请求未命中阈值。

**验收口径**：以固定阈值 3 秒、基线样本不足为前置，发起耗时 3 秒且未结束的请求，应产生触发记录且早于结束时间（`TCOND-PROBE-02`）；样本达到 100 条后按基线阈值触发；触发缺失或晚于结束即失败。测量环境为本地合成慢调用，观察时间戳。

#### 5.1.3 REQ-PROBE-03 JFR 滚动录制与导出

**背景与目的**：故障现场需要触发前一段时间的运行数据，且必须能一起带回接入侧。本项要求以滚动录制方式保留最近一段时间的事件数据，在触发时导出，并在触发后 60 秒再导出一次，两次导出归为同一证据包。

**入口与前置**：录制随扩展启动，磁盘可写为前提；导出由触发驱动，无人工入口。跨实例并发导出上限为 1。

**完整过程**：录制写入磁盘仓库，`maxAge` 初值 30 分钟、`maxSize` 初值 2 GB（`RULE-PROBE-04`）。触发命中后先申请 pin（上限 3 个、持有上限 15 分钟，`RULE-PROBE-03`），再在触发时刻导出一次、在触发后 60 秒于同一证据包内再导出一次，两次合起来覆盖触发前不少于 10 分钟、触发后不少于 60 秒。证据包生成后先做敏感扫描，再上传取得对象键与校验和，最后才把对象引用写入事件（`RULE-PROBE-14`）。并发触发时第二个导出排队或拒绝并计数（`RULE-PROBE-05`）。

**规则与边界**：`maxAge` 决定可回溯时长，必须覆盖证据窗口加扫描延迟；`maxSize` 超限时淘汰最旧 chunk 并在证据包中记录缺口；二次导出失败时标注尾部缺口。pin 达到上限时拒绝新导出并计数，不得中断已有导出。

**数据**：`FLD-PROBE-15` 对象键（512 字符）、`FLD-PROBE-16` 对象校验和（64 字符）、`FLD-PROBE-17` 导出包标识（36 字符，同一证据包两次导出共用一个）。对象键按实例、日期与导出包标识拼接（`COD-PROBE-04`），按实例每日分目录。

**状态、权限与异常**：导出失败路径：校验和不符回 `ERR-PROBE-06`、对象超过 200 MB 回 `ERR-PROBE-07`、未认证回 `ERR-PROBE-08`，均丢弃并计数；过载或存储不可用回 `ERR-PROBE-09`，退避重试。关闭采集开关时若存在进行中导出，先中断并标注缺口（`RULE-PROBE-11`）。

**接口与约束**：对象上传走 `CTR-PROBE-02`（`PUT /evidence/objects/{objectKey}`），连接超时 5 秒、读取超时 60 秒，可重试错误最多 3 次，单对象上限 200 MB。

**验收口径**：录制已启动且磁盘可写时触发一次并等待 60 秒，同一证据包应覆盖触发前不少于 10 分钟、触发后不少于 60 秒并标注缺口（`TCOND-PROBE-03`）；第 4 个 pin 应被拒绝并计数（`TCOND-PROBE-04`）；同时导出数不超过 1（`TCOND-PROBE-13`）；对象上传成功后才上报引用（`TCOND-PROBE-14`）。

#### 5.1.4 REQ-PROBE-04 有界事件流与丢失可见

**背景与目的**：采集中断时会产生事件洪峰，如果队列无界或阻塞，采集本身就会拖慢业务。本项要求队列有界、溢出时按优先级丢弃，并且丢弃可被读出。

**入口与前置**：事件产生即入队，队列容量初值 10000 条。

**完整过程**：队列达到容量且新事件到达时，按优先级丢弃：故障事件（触发、导出、状态收敛）最高，入口与方法事件其次，SQL 事件最低；从队列头部淘汰最旧的低优先级事件（`RULE-PROBE-06`）。每次丢弃都更新丢失计数与覆盖区间，计数单调递增不重置（`FRULE-PROBE-03`），覆盖区间只扩大不缩小（`LINK-PROBE-02`）。

**规则与边界**：队列满时故障事件不得被普通事件挤掉；丢失计数与覆盖区间随批次上报，供接入侧对账。

**数据**：`FLD-PROBE-10` 丢失计数、`FLD-PROBE-11` 覆盖区间（ISO 8601）。

**状态、权限与异常**：无权限分支。上报线程不可用时按断链规则处理，不在本项重复定义。

**验收口径**：持续注入超过容量的普通事件后，业务请求成功率不变，低优先级事件先被丢弃，丢失计数与覆盖区间可读出（`TCOND-PROBE-05`）；队列恰满时先丢 SQL 事件，故障事件保留。

#### 5.1.5 REQ-PROBE-05 断链本地保留与幂等补传

**背景与目的**：接入侧不可用或网络中断时不能丢证据，也不能拖慢业务，恢复后必须能补齐且不产生重复。

**入口与前置**：接入侧地址已配置；上报在独立线程执行。

**完整过程**：上报或上传失败时进入指数退避重试（`RULE-PROBE-07`）。本地保留未超过缓冲上限（5 至 10 分钟可配，初值 10 分钟）时继续重试；超过保留上限、重试耗尽或被判定不可重试（`400`、`401`、`413`）时丢弃并计数。恢复后按 `eventId` 补传；接入侧对重复 `eventId` 直接跳过，因此补传不产生重复记录。

**规则与边界**：每条事件带唯一 `eventId`（UUID v4，无流水、不重置，`COD-PROBE-01`）；每个批次带 `batchId`（`COD-PROBE-02`）。每个丢弃路径同时更新丢失计数与覆盖区间。业务请求本身不因上报失败而重试。

**数据**：`FLD-PROBE-01` 事件幂等键、`FLD-PROBE-12` 批次标识。

**状态、权限与异常**：`429` 与 `503` 退避重试；`400`、`401`、`413` 不重试直接计数。异常分支均不向业务调用方抛出。

**接口与约束**：批次上报走 `CTR-PROBE-01`（`POST /evidence/batches`），连接超时 5 秒、读取超时 45 秒（大于服务端 30 秒处理上限），可重试错误最多 3 次，批次上限 5 MB。

**验收口径**：断开接入侧触发证据并等待 5 分钟后恢复，业务成功率不变，接入侧按 `eventId` 无重复（`TCOND-PROBE-06`）；断链达到 10 分钟缓冲上限时按限额丢弃且计数一致。

#### 5.1.6 REQ-PROBE-06 Trace 关联与缺失标注

**背景与目的**：证据必须能和 SkyWalking 标准链路对上，否则只能看到孤立的采集数据。

**入口与前置**：事件生成时读取 SkyWalking 上下文快照（`ContextManager`）。

**完整过程**：上下文可捕获时写入 `traceId` 与 `spanId`；不可用时写入哨兵值 `TRACE_MISSING`，不生成替代值（`RULE-PROBE-08`、`FRULE-PROBE-02`）。OAP 不可用时证据仍本地保留并标注缺失，业务成功率不受影响。

**规则与边界**：`traceId` 长度 32 至 64 字符、`spanId` 16 至 32 字符，或为哨兵值；不写入编造值。

**数据**：`FLD-PROBE-02` 链路标识、`FLD-PROBE-03` 片段标识。

**状态、权限与异常**：不修改标准 Trace 上报行为；缺失只影响证据的可关联性，不影响采集继续进行。

**验收口径**：有上下文时证据含 `traceId` 且与标准链路一致（`TCOND-PROBE-07`）；无上下文或 OAP 不可用时标注 `TRACE_MISSING` 且无编造值（`TCOND-PROBE-08`）。

#### 5.1.7 REQ-PROBE-07 参数与文件脱敏

**背景与目的**：事件与 JFR 证据包都可能带出 SQL 参数、请求参数与凭据，必须先脱敏再留存与上传。

**入口与前置**：事件写入前与证据包上传前各执行一次。

**完整过程**：事件只保留 SQL 模板，参数一律不写入（`FRULE-PROBE-01`）；JFR 启用事件白名单，排除携带 SQL 文本、HTTP 头与连接串的事件类型；上传前对证据包字节做敏感模式扫描（`password`、`passwd`、`pwd`、`token`、`secret`、`jdbc` 连接串），命中即拒绝上传并计数（`RULE-PROBE-09`、`FRULE-PROBE-05`）。

**规则与边界**：敏感扫描针对证据包字节而不只是元数据；命中后证据包不进入对象存储，后续批次不受影响。

**数据**：`FLD-PROBE-09` SQL 模板（2048 字符，不含参数值）。

**状态、权限与异常**：拒绝属正常业务分支，需留痕并可核对计数；不提供“强制上传”旁路。

**验收口径**：含敏感参数的请求在事件、证据包与接入侧均无明文（`TCOND-PROBE-09`）；证据包命中敏感模式时拒绝上传并计数。

#### 5.1.8 REQ-PROBE-08 采集降级开关

**背景与目的**：排障或兼容性异常时需要能立即止损，且关闭采集不能影响业务与标准 Trace。

**入口与前置**：监控工程维护方通过本地配置切换（`ST-PROBE-05`、`ST-PROBE-06`）。

**完整过程**：置为关闭后停止新证据生成与上报；进行中的导出先中断并在证据包标注缺口；已有缓冲按限额保留；Trace 上报不受影响（`RULE-PROBE-11`）。重新开启后恢复正常采集。

**规则与边界**：关闭不因存在进行中导出而被拒绝；配置无效时保持关闭状态。

**状态、权限与异常**：开关状态只允许两态，切换留痕；远程集中配置不在本轮范围。

**验收口径**：关闭后重复请求无新证据且业务与 Trace 正常（`TCOND-PROBE-10`）；再开启后恢复采集。

#### 5.1.9 REQ-PROBE-09 异步上报线程归属

**背景与目的**：采集不能成为故障源，所有序列化、网络调用与重试必须离开业务线程。

**入口与前置**：证据入队后由独立线程消费。

**完整过程**：业务线程只做内存登记与入队；序列化、对象上传、网络上报与重试均在独立线程执行（`RULE-PROBE-12`）。上报线程满时按队列规则丢弃，不阻塞业务线程。

**规则与边界**：同负载开闭对比，业务 p99 耗时增幅不超过 5%（可调初值，`NFR-PROBE-01`）。

**验收口径**：抽样业务线程栈应无网络调用，上报在独立线程（`TCOND-PROBE-11`）。

#### 5.1.10 REQ-PROBE-10 未完成节点状态与迟到补齐

**背景与目的**：长事务或异常退出会产生没有 END 的节点，如果不收敛，接入侧无法判断“到底结束了没有”。

**入口与前置**：节点登记后自动推进。

**完整过程**：节点耗时超过超时上限（初值 10 分钟，独立配置且小于录制 `maxAge`）仍无 END 记录时转 `UNKNOWN_END`（`ST-PROBE-03`）。其后收到迟到 END 时写入 `COMPLETED` 更新行，原 `UNKNOWN_END` 行保留为历史（`ST-PROBE-04`、`FRULE-PROBE-04`）；接入侧按节点键取最新状态。

**规则与边界**：状态只按时间向前推进，不出现 `COMPLETED` 回退为 `RUNNING`；超时上限必须小于 `maxAge`，保证补齐窗口内仍可更新。

**数据**：`FLD-PROBE-06` 节点状态；`LINK-PROBE-01` 状态转 `UNKNOWN_END` 时停止耗时累加并保留终态标记。

**状态、权限与异常**：未到超时上限不得置 `UNKNOWN_END`；迟到 END 不得改写历史行。

**验收口径**：超时无 END 的节点为 `UNKNOWN_END`，补发 END 后最新状态为 `COMPLETED` 且历史行保留（`TCOND-PROBE-12`）；迟到 END 被丢弃或产生两条节点即失败。

### 5.2 业务规则

| 规则ID | 需求ID | 规则类别 | 触发与条件 | 输入 | 计算/判断规则 | 结果/状态变化 | 错误提示 | 可观察结果 |
|---|---|---|---|---|---|---|---|---|
| RULE-PROBE-01 | REQ-PROBE-01 | 计算 | 方法进入或离开，扩展已启用 | `traceId`、`spanId`、方法标识、时间戳 | 登记节点并记录开始时间；扫描周期 500 毫秒；节点键由实例、入口标识、节点类型与开始时刻组成 | 节点进入活跃表 | 无 | 活跃表出现 `RUNNING` 节点 |
| RULE-PROBE-02 | REQ-PROBE-02 | 计算 | 扫描周期到达且节点未结束 | 节点耗时、操作基线 | 阈值取“基线 P95 × 3”与“固定 3 秒”中的较大值；基线不足时只用固定阈值 | 命中则生成触发记录 | 无 | 触发时间戳早于请求结束时间 |
| RULE-PROBE-03 | REQ-PROBE-03 | 计算 | 触发命中 | 节点标识、缓存窗口 | pin 上限 3 个、持有上限 15 分钟；超出拒绝并计数；持有超时释放 | pin 持有集合变化 | 计数递增 | pin 计数不超过 3 |
| RULE-PROBE-04 | REQ-PROBE-03 | 计算 | 录制启动与触发，磁盘可写 | `maxAge`、`maxSize` | 录制写磁盘仓库；触发时导出一次，60 秒后同包再导出；超限淘汰最旧数据并记录缺口 | 证据包生成 | 二次导出失败标注尾部缺口 | 覆盖触发前 10 分钟、触发后 60 秒 |
| RULE-PROBE-05 | REQ-PROBE-03 | 计算 | 导出请求到达且已有导出进行中 | 导出任务标识 | 跨实例并发上限 1，其余排队或拒绝并计数 | 导出状态变化 | 拒绝写入日志 | 同时导出数不超过 1 |
| RULE-PROBE-06 | REQ-PROBE-04 | 计算 | 队列达到容量且新事件到达 | 事件类型与优先级 | 故障事件最高、入口与方法其次、SQL 最低；从头部淘汰最旧低优先级事件 | 计数与区间更新 | 无 | 丢失计数与注入量可核对 |
| RULE-PROBE-07 | REQ-PROBE-05 | 计算 | 上报或上传失败 | 事件批次、`eventId` | 指数退避；超缓冲上限、重试耗尽或不可重试时丢弃并计数；恢复后按 `eventId` 补传 | 本地缓冲与接入侧记录变化 | 无 | 接入侧无重复记录，丢弃可核对 |
| RULE-PROBE-08 | REQ-PROBE-06 | 计算 | 事件生成 | 上下文快照 | 可捕获时写入 `traceId` 与 `spanId`；不可用时写 `TRACE_MISSING` | 事件字段赋值 | 无 | 两种请求分别带 `traceId` 或 `TRACE_MISSING` |
| RULE-PROBE-09 | REQ-PROBE-07 | 计算 | 事件写入前与证据包上传前 | SQL 模板、参数值、证据包字节 | 事件只保留模板；JFR 启用事件白名单；上传前扫描敏感模式，命中拒绝上传并计数 | 事件与证据包裁剪或拒绝 | 拒绝写入日志 | 无参数与凭据明文 |
| RULE-PROBE-10 | REQ-PROBE-10 | 计算 | 超过超时上限仍无 END | 开始时间、超时上限 | 转 `UNKNOWN_END`；其后 END 写 `COMPLETED` 更新行并保留历史行 | 节点状态迁移 | 无 | 迟到 END 后最新状态为 `COMPLETED` |
| RULE-PROBE-11 | REQ-PROBE-08 | 计算 | 开关置为关闭 | 开关状态 | 停止新证据与上报；进行中导出中断并标注缺口；缓冲按限额保留；Trace 不受影响 | 采集状态变化 | 无 | 关闭后无新证据，Trace 正常 |
| RULE-PROBE-12 | REQ-PROBE-09 | 计算 | 证据入队 | 事件批次 | 业务线程只入队；序列化、网络与重试在独立线程 | 线程归属固定 | 无 | 业务线程栈无网络调用 |
| RULE-PROBE-13 | REQ-PROBE-02 | 计算 | 节点完成后的基线维护 | 完成节点耗时样本 | 操作键取操作类型与入口标识；近 24 小时滑动窗；样本下限 100；每 5 分钟重算 P95 | 基线值更新 | 无 | 基线值与启停状态可读出 |
| RULE-PROBE-14 | REQ-PROBE-03 | 计算 | 证据包生成完成且脱敏通过 | 证据包字节、校验和 | 先上传对象取得对象键，再写事件批次；上传失败按 `RULE-PROBE-07` 重试，超限丢弃并计数 | 对象键写入事件 | 上传失败计入丢弃 | 接入侧可按对象键取回且校验和一致 |

### 5.3 单据、页面与操作要求

不适用。采集侧运行在业务 JVM 内，没有单据、页面、按钮或平台元数据；人机交互只有配置文件与日志。对应分区 `unit:domain.metadata` 已标注“无平台元数据变更”。

### 5.4 状态与操作要求

| 状态规则ID | 需求ID | 当前状态 | 操作 | 允许角色 | 前置条件 | 目标状态 | 禁止/异常结果 | 审计要求 |
|---|---|---|---|---|---|---|---|---|
| ST-PROBE-01 | REQ-PROBE-01 | 无 | 方法进入 | 系统 | 扩展启用 | `RUNNING` | 扩展关闭时不登记 | 事件留痕 |
| ST-PROBE-02 | REQ-PROBE-01 | `RUNNING` | 请求完成 | 系统 | 有 END 记录 | `COMPLETED` | 无 END 不得直接置 `COMPLETED` | 事件留痕 |
| ST-PROBE-03 | REQ-PROBE-10 | `RUNNING` | 超过超时上限 10 分钟仍无 END | 系统 | 无 END 且超时上限小于 `maxAge` | `UNKNOWN_END` | 未到上限不得置 `UNKNOWN_END` | 事件留痕 |
| ST-PROBE-04 | REQ-PROBE-10 | `UNKNOWN_END` | 迟到 END 到达 | 系统 | END 时间晚于超时判定 | `COMPLETED` | 不得改写既有 `UNKNOWN_END` 历史行 | 事件留痕 |
| ST-PROBE-05 | REQ-PROBE-08 | 采集中 | 关闭开关 | 监控工程维护方 | 配置有效 | 已关闭 | 存在进行中导出时先中断并标注缺口，不因导出拒绝关闭 | 开关变更留痕 |
| ST-PROBE-06 | REQ-PROBE-08 | 已关闭 | 开启开关 | 监控工程维护方 | 配置有效 | 采集中 | 配置无效时保持关闭 | 开关变更留痕 |

### 5.5 字段与列表要求

| 字段ID | 需求ID | 变更类型 | 业务对象 | 位置 | 中文名称 | 业务含义 | 类型/精度 | 值域/长度 | 是否必填 | 默认值 | 来源 |
|---|---|---|---|---|---|---|---|---|---|---|---|
| FLD-PROBE-01 | REQ-PROBE-05 | 新增 | 证据事件 | 事件头 | 事件幂等键 | 唯一标识一条事件用于传输去重 | 字符串 UUID | 36 字符 | 是 | 无 | 生成时 |
| FLD-PROBE-02 | REQ-PROBE-06 | 新增 | 证据事件 | 事件头 | 链路标识 | 关联标准 Trace | 字符串 | 32 至 64 字符或 `TRACE_MISSING` | 否 | `TRACE_MISSING` | SkyWalking 上下文 |
| FLD-PROBE-03 | REQ-PROBE-06 | 新增 | 证据事件 | 事件头 | 片段标识 | 关联 Span | 字符串 | 16 至 32 字符或 `TRACE_MISSING` | 否 | `TRACE_MISSING` | SkyWalking 上下文 |
| FLD-PROBE-04 | REQ-PROBE-01 | 新增 | 证据事件 | 事件头 | 实例标识 | 标识采集实例 | 字符串 | 64 字符 | 是 | 无 | 配置 |
| FLD-PROBE-05 | REQ-PROBE-01 | 新增 | 证据事件 | 事件头 | 事件类型 | 区分入口、方法、SQL、触发、导出与状态收敛 | 枚举 | 六个取值 | 是 | 无 | 生成时 |
| FLD-PROBE-06 | REQ-PROBE-10 | 新增 | 活跃执行节点 | 节点状态 | 节点状态 | 标识进行中或终态 | 枚举 | `RUNNING`、`COMPLETED`、`UNKNOWN_END` | 是 | `RUNNING` | 状态迁移时 |
| FLD-PROBE-07 | REQ-PROBE-01 | 新增 | 活跃执行节点 | 时间 | 开始时间 | 节点开始时刻 | 时间戳 | 毫秒 | 是 | 无 | 生成时 |
| FLD-PROBE-08 | REQ-PROBE-02 | 新增 | 活跃执行节点 | 时间 | 已耗时 | 距开始的毫秒数 | 整数 | 0 至 2^53 | 否 | 0 | 扫描时 |
| FLD-PROBE-09 | REQ-PROBE-07 | 新增 | 证据事件 | SQL 节点 | SQL 模板 | 不含参数值的 SQL 语句 | 字符串 | 2048 字符 | 否 | 无 | SQL 探针 |
| FLD-PROBE-10 | REQ-PROBE-04 | 新增 | 证据事件 | 批次 | 丢失计数 | 累计丢弃事件数 | 整数 | 0 至 2^53 | 否 | 0 | 丢弃时 |
| FLD-PROBE-11 | REQ-PROBE-04 | 新增 | 证据事件 | 批次 | 覆盖区间 | 数据覆盖的时间范围 | 时间区间 | ISO 8601 | 否 | 无 | 上报时 |
| FLD-PROBE-12 | REQ-PROBE-05 | 新增 | 证据批次 | 批次头 | 批次标识 | 标识一次上报用于幂等短路 | 字符串 UUID | 36 字符 | 是 | 无 | 每次上报时 |
| FLD-PROBE-13 | REQ-PROBE-10 | 新增 | 证据事件 | 事件头 | 节点键 | 标识同一活跃节点，供接入侧更新状态 | 字符串 | 128 字符 | 是 | 无 | 节点登记时 |
| FLD-PROBE-14 | REQ-PROBE-01 | 新增 | 证据事件 | 事件头 | 事件发生时间 | 事件在采集侧的发生时刻 | 时间戳 | 毫秒 | 是 | 无 | 生成时 |
| FLD-PROBE-15 | REQ-PROBE-03 | 新增 | 证据事件 | 对象引用 | 对象键 | 定位已上传的证据包 | 字符串 | 512 字符 | 否 | 无 | 上传成功后 |
| FLD-PROBE-16 | REQ-PROBE-07 | 新增 | 证据事件 | 对象引用 | 对象校验和 | 校验证据包完整性 | 字符串 | 64 字符 | 否 | 无 | 上传前计算 |
| FLD-PROBE-17 | REQ-PROBE-03 | 新增 | 证据元数据 | 证据包 | 导出包标识 | 标识一次触发对应的证据包 | 字符串 UUID | 36 字符 | 是 | 无 | 触发时 |

#### 5.5.1 字段控制与业务影响

| 字段ID | 是否可见 | 是否可编辑 | 编辑时点 | 数据范围/权限 | 参与计算 | 参与流程判断 | 持久化/历史要求 | 下游影响 | 规则/联动引用 | 依据状态 |
|---|---|---|---|---|---|---|---|---|---|---|
| FLD-PROBE-01 | 是 | 否 | 生成时 | 实例范围 | 否 | 是 | 本地缓冲与接入侧同键 | 接入侧去重 | `COD-PROBE-01` | 规格 |
| FLD-PROBE-02 | 是 | 否 | 生成时 | 实例范围 | 否 | 是 | 不持久化敏感信息 | 证据检索 | `RULE-PROBE-08` | 官方文档 |
| FLD-PROBE-03 | 是 | 否 | 生成时 | 实例范围 | 否 | 是 | 与链路标识一致 | 证据检索 | `RULE-PROBE-08` | 官方文档 |
| FLD-PROBE-04 | 是 | 否 | 启动时 | 实例范围 | 否 | 是 | 持久化 | 接入侧分组 | `RULE-PROBE-01` | 规格 |
| FLD-PROBE-05 | 是 | 否 | 生成时 | 实例范围 | 否 | 是 | 持久化 | 分类与优先级 | `RULE-PROBE-06` | 规格 |
| FLD-PROBE-06 | 是 | 否 | 状态迁移时 | 实例范围 | 否 | 是 | 终态保留，更新行追加 | 证据状态 | `RULE-PROBE-10` | 规格 |
| FLD-PROBE-07 | 是 | 否 | 生成时 | 实例范围 | 是 | 是 | 持久化 | 耗时计算 | `RULE-PROBE-01` | 规格 |
| FLD-PROBE-08 | 是 | 否 | 扫描时 | 实例范围 | 是 | 是 | 不持久化 | 触发判定 | `RULE-PROBE-02` | 规格 |
| FLD-PROBE-09 | 是 | 否 | 生成时 | 实例范围 | 否 | 否 | 持久化 | 证据展示 | `FRULE-PROBE-01` | 规格 |
| FLD-PROBE-10 | 是 | 否 | 丢弃时 | 实例范围 | 是 | 否 | 持久化 | 缺口呈现 | `FRULE-PROBE-03` | 规格 |
| FLD-PROBE-11 | 是 | 否 | 上报时 | 实例范围 | 否 | 否 | 持久化 | 缺口呈现 | `LINK-PROBE-02` | 规格 |
| FLD-PROBE-12 | 是 | 否 | 每次上报时 | 实例范围 | 否 | 是 | 持久化 | 批次判重 | `COD-PROBE-02` | 规格 |
| FLD-PROBE-13 | 是 | 否 | 节点登记时 | 实例范围 | 否 | 是 | 持久化 | 接入侧更新 | `RULE-PROBE-10` | 规格 |
| FLD-PROBE-14 | 是 | 否 | 生成时 | 实例范围 | 是 | 是 | 持久化 | 时间窗检索与状态比较 | `RULE-PROBE-10` | 规格 |
| FLD-PROBE-15 | 是 | 否 | 上传成功后 | 实例范围 | 否 | 是 | 持久化 | 证据包取回 | `RULE-PROBE-14` | 规格 |
| FLD-PROBE-16 | 是 | 否 | 上传成功后 | 实例范围 | 是 | 否 | 持久化 | 完整性校验 | `RULE-PROBE-14` | 规格 |
| FLD-PROBE-17 | 是 | 否 | 触发时 | 实例范围 | 否 | 是 | 持久化 | 两次导出归并 | `COD-PROBE-03` | 规格 |

#### 5.5.2 编码规则

| 编码规则ID | 需求ID | 对象/字段 | 变更类型 | 生成时机 | 格式/前缀 | 流水与重置规则 | 是否允许手工修改 | 业务说明 |
|---|---|---|---|---|---|---|---|---|
| COD-PROBE-01 | REQ-PROBE-05 | FLD-PROBE-01 | 新增 | 事件生成时 | UUID v4 | 无流水，不重置 | 否 | 保证补传幂等 |
| COD-PROBE-02 | REQ-PROBE-05 | FLD-PROBE-12 | 新增 | 每次上报前 | UUID v4，36 字符 | 无流水，不重置 | 否 | 标识一次上报 |
| COD-PROBE-03 | REQ-PROBE-03 | FLD-PROBE-17 | 新增 | 触发时 | UUID v4，36 字符 | 不重置；同一证据包两次导出共用一个标识 | 否 | 归并触发前后两次导出 |
| COD-PROBE-04 | REQ-PROBE-03 | FLD-PROBE-15 | 新增 | 对象上传时 | 实例标识、日期与导出包标识拼接 | 按实例每日分目录，不重置 | 否 | 便于定位与按前缀清理 |

#### 5.5.3 字段业务规则详情

| 字段规则ID | 需求ID | 字段引用 | 规则类别 | 触发时机 | 条件 | 规则说明 | 阻断/提示 | 可观察结果 |
|---|---|---|---|---|---|---|---|---|
| FRULE-PROBE-01 | REQ-PROBE-07 | FLD-PROBE-09 | 脱敏 | 事件写入前 | 含参数或字面量 | 只保留 SQL 模板，参数不进入事件 | 阻断该字段写入 | 事件无参数明文 |
| FRULE-PROBE-02 | REQ-PROBE-06 | FLD-PROBE-02 | 默认值 | 上下文不可用 | 快照获取失败 | 写入 `TRACE_MISSING` | 无 | 字段值为 `TRACE_MISSING` |
| FRULE-PROBE-03 | REQ-PROBE-04 | FLD-PROBE-10 | 累计 | 任意丢弃路径 | 队列已满、重试耗尽或不可重试 | 计数单调递增不重置，同步扩大覆盖区间 | 无 | 计数与区间可读出 |
| FRULE-PROBE-04 | REQ-PROBE-10 | FLD-PROBE-06 | 状态推进 | 收到 END 记录且节点为 `UNKNOWN_END` | 时间晚于超时判定 | 写入 `COMPLETED` 更新行，保留历史行 | 无 | 最新状态为 `COMPLETED` |
| FRULE-PROBE-05 | REQ-PROBE-07 | FLD-PROBE-15 | 阻断写入 | 证据包上传前 | 命中敏感模式 | 拒绝上传并计数 | 阻断上传 | 证据包未进入对象存储 |

#### 5.5.4 字段联动规则

| 联动规则ID | 需求ID | 触发字段 | 触发条件 | 影响字段 | 联动行为 | 失败/循环保护要求 | 可观察结果 |
|---|---|---|---|---|---|---|---|
| LINK-PROBE-01 | REQ-PROBE-10 | FLD-PROBE-06 | 状态转 `UNKNOWN_END` | FLD-PROBE-08 | 停止耗时累加并保留终态标记 | 迟到 END 追加更新行，不改写历史行 | 状态与耗时可核对 |
| LINK-PROBE-02 | REQ-PROBE-04 | FLD-PROBE-10 | 计数递增 | FLD-PROBE-11 | 同批次同步更新覆盖区间 | 区间只扩大不缩小 | 计数与区间一致 |
| LINK-PROBE-03 | REQ-PROBE-03 | FLD-PROBE-17 | 证据包生成 | FLD-PROBE-15 | 两次导出归并为一个证据包后上传，取得对象键与校验和 | 上传失败不生成新证据包，按重试规则处理 | 对象键与校验和可核对 |

## 6. 客户目标、金蝶标品与本地代码适配差异

| 差异ID | 需求ID | 客户目标 | 目标版本标品能力 | 本地代码/元数据现状 | 差异结论 | 建议方式 | 依据匹配状态 | 差异确认状态 |
|---|---|---|---|---|---|---|---|---|
| GAP-PROBE-01 | REQ-PROBE-01 | 进行中请求可查 | 未取得目标版本资料，未知 | M0 无活跃表 | 需新增 | 新增定制 | 已确认 | 已确认 |
| GAP-PROBE-02 | REQ-PROBE-02 | 请求未结束即触发 | 未取得目标版本资料，未知 | M0 无本地触发与基线 | 需新增 | 新增定制 | 已确认 | 已确认 |
| GAP-PROBE-03 | REQ-PROBE-03 | 卡顿前后窗口证据 | JFR 为 JDK 平台能力，非金蝶标品 | M0 无 JFR 管理与对象上传 | 需新增 | 新增定制 | 已确认 | 已确认 |
| GAP-PROBE-04 | REQ-PROBE-04 | 洪峰不阻塞业务 | 未取得目标版本资料，未知 | M0 无事件流 | 需新增 | 新增定制 | 已确认 | 已确认 |
| GAP-PROBE-05 | REQ-PROBE-05 | 断链不丢证据 | 未取得目标版本资料，未知 | M0 仅验证 Trace 上报中断 | 需新增 | 新增定制 | 已确认 | 已确认 |
| GAP-PROBE-06 | REQ-PROBE-06 | 证据与链路对齐 | SkyWalking 提供上下文传播 API | M0 未做证据关联 | 需新增 | 新增定制 | 已确认 | 已确认 |
| GAP-PROBE-07 | REQ-PROBE-07 | 参数与凭据不外泄 | 未取得目标版本资料，未知 | M0 无脱敏逻辑 | 需新增 | 新增定制 | 已确认 | 已确认 |
| GAP-PROBE-08 | REQ-PROBE-08 | 可关闭采集 | 未取得目标版本资料，未知 | M0 无开关 | 需新增 | 新增定制 | 已确认 | 已确认 |
| GAP-PROBE-09 | REQ-PROBE-09 | 上报不占业务线程 | 未取得目标版本资料，未知 | M0 无上报线程 | 需新增 | 新增定制 | 已确认 | 已确认 |
| GAP-PROBE-10 | REQ-PROBE-10 | 终态可判定并可补齐 | 未取得目标版本资料，未知 | M0 无状态收敛与更新语义 | 需新增 | 新增定制 | 已确认 | 已确认 |

目标版本标品能力未取得金蝶授权资料，全部标注“未知”；依据匹配与差异结论均待项目方确认，不得据此声明标品已支持或需二开。

## 7. 菜单、页面与角色

不适用。采集侧无菜单、页面或表单，角色只有安装维护与只读查看两类，见第 4 章。

## 8. 可验收业务场景

| 场景ID | 需求ID | 规则引用 | 类型 | 角色ID | 前置条件 | 用户动作 | 可观察结果 | 客户确认 |
|---|---|---|---|---|---|---|---|---|
| BDD-PROBE-01 | REQ-PROBE-01 | RULE-PROBE-01 | 正常 | ROLE-OPS | 扩展已启用且服务运行 | 发起一次慢请求 | 请求进行中活跃表存在该节点且状态 `RUNNING` | 已确认 |
| BDD-PROBE-02 | REQ-PROBE-02 | RULE-PROBE-01、RULE-PROBE-02、RULE-PROBE-13 | 正常 | ROLE-OPS | 阈值取 3 秒且基线样本不足 | 发起耗时 3 秒且未结束的请求 | 触发记录时间早于请求结束时间 | 已确认 |
| BDD-PROBE-03 | REQ-PROBE-03 | RULE-PROBE-03、RULE-PROBE-04 | 正常 | ROLE-OPS | 录制已启动且磁盘可写 | 触发一次导出并等待 60 秒 | 同一证据包覆盖触发前不少于 10 分钟、触发后不少于 60 秒 | 已确认 |
| BDD-PROBE-04 | REQ-PROBE-03 | RULE-PROBE-03、RULE-PROBE-05 | 异常 | ROLE-OPS | 已存在 3 个未释放的 pin | 再触发一次导出 | 新请求被拒绝并计数，已有导出不受影响 | 已确认 |
| BDD-PROBE-05 | REQ-PROBE-04 | RULE-PROBE-06 | 边界 | ROLE-OPS | 队列容量为配置值 | 持续注入超过容量的普通事件 | 业务成功率不变，低优先级事件先被丢弃，计数与区间可读出 | 已确认 |
| BDD-PROBE-06 | REQ-PROBE-05 | RULE-PROBE-07 | 异常 | ROLE-OPS | 接入侧断开 | 触发证据并等待 5 分钟后恢复 | 业务成功率不变，接入侧按 `eventId` 无重复 | 已确认 |
| BDD-PROBE-07 | REQ-PROBE-06 | RULE-PROBE-08 | 正常 | ROLE-OPS | 请求带有效上下文 | 触发证据 | 证据含 `traceId` 与 `spanId` | 已确认 |
| BDD-PROBE-08 | REQ-PROBE-06 | RULE-PROBE-08 | 异常 | ROLE-OPS | 请求上下文不可用 | 触发证据 | 证据标 `TRACE_MISSING` 且无编造 `traceId` | 已确认 |
| BDD-PROBE-09 | REQ-PROBE-07 | RULE-PROBE-09 | 异常 | ROLE-OPS | 请求含敏感参数并已生成证据包 | 上报并扫描事件与证据包 | 事件、证据包与接入侧均无参数与凭据明文 | 已确认 |
| BDD-PROBE-10 | REQ-PROBE-08 | RULE-PROBE-11 | 边界 | ROLE-OPS | 采集开关为开启 | 置为关闭后重复请求 | 无新证据产生，业务与 Trace 上报正常 | 已确认 |
| BDD-PROBE-11 | REQ-PROBE-09 | RULE-PROBE-12 | 正常 | ROLE-OPS | 上报线程可用 | 触发证据并抽样业务线程栈 | 业务线程栈无网络调用，上报在独立线程 | 已确认 |
| BDD-PROBE-12 | REQ-PROBE-10 | RULE-PROBE-10 | 异常 | ROLE-OPS | 节点超过超时上限仍无 END | 等待超时后再补发 END | 超时后为 `UNKNOWN_END`；补发后最新状态 `COMPLETED` 且历史行保留 | 已确认 |
| BDD-PROBE-13 | REQ-PROBE-06 | RULE-PROBE-08 | 异常 | ROLE-OPS | OAP 不可用 | 触发证据并上报 | 本地保留证据，证据标 `TRACE_MISSING`，业务成功率不变 | 已确认 |
| BDD-PROBE-14 | REQ-PROBE-03 | RULE-PROBE-05 | 边界 | ROLE-OPS | 已有导出进行中 | 并发触发第二次导出 | 同时导出数不超过 1，第二个排队或拒绝并计数 | 已确认 |
| BDD-PROBE-15 | REQ-PROBE-03 | RULE-PROBE-14 | 正常 | ROLE-OPS | 证据包已生成且脱敏扫描通过 | 上报证据事件 | 先上传对象取得对象键，事件含对象键与校验和；接入侧可取回且校验和一致 | 已确认 |

### 8.1 测试依据与判据

| 测试条件ID | 需求ID | 规则/场景引用 | 风险 | 正常判据 | 异常判据 | 边界判据 | 权限/状态判据 | 自动化候选 |
|---|---|---|---|---|---|---|---|---|
| TCOND-PROBE-01 | REQ-PROBE-01 | RULE-PROBE-01、BDD-PROBE-01 | 活跃表未登记导致无法触发 | 节点可见且 `RUNNING` | 节点缺失即失败 | 极短请求结束后转 `COMPLETED` | 无权限分支 | 是 |
| TCOND-PROBE-02 | REQ-PROBE-02 | RULE-PROBE-02、RULE-PROBE-13、BDD-PROBE-02 | 触发晚于请求结束 | 触发早于结束 | 触发缺失或晚于结束即失败 | 基线缺失按固定阈值；样本达 100 条按基线阈值 | 无权限分支 | 是 |
| TCOND-PROBE-03 | REQ-PROBE-03 | RULE-PROBE-03、RULE-PROBE-04、BDD-PROBE-03 | 窗口不足 | 覆盖前 10 分钟与后 60 秒并标注缺口 | 范围不足即失败 | 磁盘接近上限时淘汰最旧数据并标注缺口 | 无权限分支 | 是 |
| TCOND-PROBE-04 | REQ-PROBE-03 | RULE-PROBE-03、BDD-PROBE-04 | pin 无上限拖垮内存 | 第 4 个 pin 被拒绝并计数 | 未拒绝即失败 | 持有超 15 分钟自动释放 | 无权限分支 | 是 |
| TCOND-PROBE-05 | REQ-PROBE-04 | RULE-PROBE-06、BDD-PROBE-05 | 洪峰阻塞业务 | 成功率不变且计数可核对 | 业务失败或计数缺失即失败 | 队列恰满先丢 SQL 事件，故障事件保留 | 无权限分支 | 是 |
| TCOND-PROBE-06 | REQ-PROBE-05 | RULE-PROBE-07、BDD-PROBE-06 | 断链丢证据或重放重复 | 恢复后记录完整且无重复 | 业务失败或重复记录即失败 | 断链 5 分钟可全部补传；达 10 分钟上限按限额丢弃且计数一致 | 无权限分支 | 是 |
| TCOND-PROBE-07 | REQ-PROBE-06 | RULE-PROBE-08、BDD-PROBE-07 | 关联缺失无法定位 | `traceId` 与标准链路一致 | 不一致即失败 | 无 | 无权限分支 | 是 |
| TCOND-PROBE-08 | REQ-PROBE-06 | RULE-PROBE-08、BDD-PROBE-08、BDD-PROBE-13 | 编造关联误导排查 | 缺失时标 `TRACE_MISSING` | 出现编造 `traceId` 即失败 | OAP 不可用时本地保留并标注缺失 | 无权限分支 | 是 |
| TCOND-PROBE-09 | REQ-PROBE-07 | RULE-PROBE-09、BDD-PROBE-09 | 敏感数据外泄 | 事件与证据包无明文 | 出现明文即失败 | 命中敏感模式拒绝上传并计数 | 无权限分支 | 是 |
| TCOND-PROBE-10 | REQ-PROBE-08 | RULE-PROBE-11、BDD-PROBE-10 | 关闭不生效或影响业务 | 关闭后无新证据且业务正常 | 仍有新证据或业务受影响即失败 | 关闭时进行中导出中断并标注缺口；再开启恢复 | 开关状态切换 | 是 |
| TCOND-PROBE-11 | REQ-PROBE-09 | RULE-PROBE-12、BDD-PROBE-11 | 上报阻塞业务线程 | 业务线程无网络调用 | 出现网络调用即失败 | 上报线程满时按队列规则丢弃 | 无权限分支 | 是 |
| TCOND-PROBE-12 | REQ-PROBE-10 | RULE-PROBE-10、BDD-PROBE-12 | 长事务误判或状态不收敛 | 超时为 `UNKNOWN_END`，补齐后 `COMPLETED` | 迟到 END 被丢弃或产生两条节点即失败 | 超时上限小于 `maxAge`，补齐窗口内可更新 | 无权限分支 | 是 |
| TCOND-PROBE-13 | REQ-PROBE-03 | RULE-PROBE-05、BDD-PROBE-14 | 并发导出让磁盘与 CPU 过载 | 同时导出数不超过 1 | 出现两个同时导出即失败 | 第二个导出排队等待前一个结束 | 无权限分支 | 是 |
| TCOND-PROBE-14 | REQ-PROBE-03 | RULE-PROBE-14、BDD-PROBE-15 | 事件先于对象到达导致证据不可取回 | 对象上传成功后才上报引用 | 引用未上传对象即失败 | 上传失败按重试规则，超限丢弃并计数 | 无权限分支 | 是 |

## 9. 非功能、权限、日志与安全要求

| NFR ID | 需求ID | 类型 | 适用范围/负载 | 指标/边界 | 验证方式 | 责任人 | 依据 |
|---|---|---|---|---|---|---|---|
| NFR-PROBE-01 | REQ-PROBE-01 | 性能 | 全部业务请求 | 业务线程只做内存登记；同负载开闭对比 p99 增幅不超过 5%（可调初值）且无网络调用 | 开闭对比与线程栈抽样 | 监控工程维护方 | SRC-M1-SPEC |
| NFR-PROBE-02 | REQ-PROBE-03 | 容量 | JFR 录制与导出 | 磁盘占用不超过 2 GB（可调初值）；同时导出数不超过 1 | 磁盘水位与文件大小核对 | 监控工程维护方 | SRC-M1-JFR |
| NFR-PROBE-03 | REQ-PROBE-04 | 稳定性 | 事件洪峰 | 队列容量 10000 条（可调初值），满时按优先级丢弃且不阻塞业务 | 洪峰注入 | 监控工程维护方 | SRC-M1-SPEC |
| NFR-PROBE-04 | REQ-PROBE-05 | 连续性 | 接入侧不可用 | 断链 5 分钟内业务成功率与基线一致并恢复后补齐；超限丢弃可核对 | 断开与恢复演练 | 监控工程维护方 | SRC-M1-SPEC |
| NFR-PROBE-05 | REQ-PROBE-07 | 安全 | 全部事件与证据包 | 参数与凭据不以明文进入事件、证据包或接入侧；命中敏感模式拒绝上传 | 敏感值扫描与字节抽样 | 监控工程维护方 | SRC-M1-SPEC |

## 10. 接口需求与联调边界

| Contract ID | Operation ID | 接口名称 | 接口用途 | 调用方向 | 对接方式 | 数据流向 | 调用方 | 提供方 | 认证与授权 | 幂等控制 | 异常处理方案 | 成功条件 | 版本兼容 | 依据 |
|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|
| CTR-PROBE-01 | OP-PROBE-01 | 证据批次上报 | 把证据元数据与对象引用异步送到接入侧 | 出站 | HTTPS 与 JSON 批次 | 采集侧到接入侧单向 | PDA-PROBE | PDA-INGEST | 待确认（`Q-PROBE-04`） | 批次内 `eventId` 幂等，重复键短路 | 失败退避重试，超限丢弃并计数 | 批次校验通过并落库 | v1，新增字段向后兼容 | SRC-M1-SPEC |
| CTR-PROBE-02 | OP-PROBE-02 | 证据包上传 | 上传脱敏后的 JFR 证据包并取得对象键 | 出站 | HTTPS 二进制流 | 采集侧到接入侧单向 | PDA-PROBE | PDA-INGEST | 与 `CTR-PROBE-01` 同一凭据 | 对象键由 `exportId` 决定，同键同校验和不重复写入 | 失败按 `RULE-PROBE-07` 重试，超限丢弃并计数 | 对象写入且校验和一致 | v1，对象键与校验和稳定 | SRC-M1-SPEC |

操作与限额：`OP-PROBE-01` 为 `POST /evidence/batches`，连接超时 5 秒、读取超时 45 秒、可重试错误最多 3 次、批次上限 5 MB；`OP-PROBE-02` 为 `PUT /evidence/objects/{objectKey}`，连接超时 5 秒、读取超时 60 秒、可重试错误最多 3 次、单对象上限 200 MB。

### 10.1 对端字段与本地业务字段映射

| Contract ID | Operation ID | 方向 | 对端字段/路径 | 对端字段含义 | 本地业务对象 | 本地字段ID | 转换/映射规则 | 空值/默认处理 | 异常处理 | 敏感数据处理 | 依据ID |
|---|---|---|---|---|---|---|---|---|---|---|---|
| CTR-PROBE-01 | OP-PROBE-01 | 出站 | `batchId` | 批次标识 | 证据批次 | FLD-PROBE-12 | 原样传递 | 缺失拒绝发送 | 缺失拒绝发送 | 否 | SRC-M1-SPEC |
| CTR-PROBE-01 | OP-PROBE-01 | 出站 | `instanceId` | 实例标识 | 证据批次 | FLD-PROBE-04 | 原样传递 | 缺失拒绝发送 | 缺失拒绝发送 | 否 | SRC-M1-SPEC |
| CTR-PROBE-01 | OP-PROBE-01 | 出站 | `events[].eventId` | 事件幂等键 | 证据事件 | FLD-PROBE-01 | 原样传递 | 缺失拒绝发送 | 缺失拒绝发送 | 否 | SRC-M1-SPEC |
| CTR-PROBE-01 | OP-PROBE-01 | 出站 | `events[].nodeId` | 节点键 | 活跃执行节点 | FLD-PROBE-13 | 原样传递 | 缺失拒绝发送 | 缺失拒绝发送 | 否 | SRC-M1-SPEC |
| CTR-PROBE-01 | OP-PROBE-01 | 出站 | `events[].traceId` | 链路标识 | 证据事件 | FLD-PROBE-02 | 原样传递 | 空值写 `TRACE_MISSING` | 空值写哨兵 | 否 | SRC-M1-SW |
| CTR-PROBE-01 | OP-PROBE-01 | 出站 | `events[].eventType` | 事件类型 | 证据事件 | FLD-PROBE-05 | 原样传递 | 缺失拒绝发送 | 缺失拒绝发送 | 否 | SRC-M1-SPEC |
| CTR-PROBE-01 | OP-PROBE-01 | 出站 | `events[].occurredAt` | 事件发生时间 | 证据事件 | FLD-PROBE-14 | 原样传递（毫秒） | 缺失拒绝发送 | 缺失拒绝发送 | 否 | SRC-M1-SPEC |
| CTR-PROBE-01 | OP-PROBE-01 | 出站 | `events[].status` | 节点状态 | 节点状态 | FLD-PROBE-06 | 原样传递 | 缺失拒绝发送 | 缺失拒绝发送 | 否 | SRC-M1-SPEC |
| CTR-PROBE-01 | OP-PROBE-01 | 出站 | `events[].payloadRef` | 对象存储键 | 证据事件 | FLD-PROBE-15 | 先上传后引用 | 空值省略 | 上传失败不引用 | 否 | SRC-M1-SPEC |
| CTR-PROBE-01 | OP-PROBE-01 | 出站 | `events[].checksum` | 对象校验和 | 证据事件 | FLD-PROBE-16 | 原样传递 | 空值省略 | 上传失败不引用 | 否 | SRC-M1-SPEC |
| CTR-PROBE-01 | OP-PROBE-01 | 出站 | `events[].sqlTemplate` | SQL 模板 | SQL 节点 | FLD-PROBE-09 | 脱敏后传递 | 空值省略 | 空值省略 | 是 | SRC-M1-SPEC |
| CTR-PROBE-01 | OP-PROBE-01 | 出站 | `exportId` | 导出包标识 | 证据元数据 | FLD-PROBE-17 | 原样传递 | 空值省略 | 空值省略 | 否 | SRC-M1-SPEC |
| CTR-PROBE-01 | OP-PROBE-01 | 出站 | `lostCount` | 丢失计数 | 证据批次 | FLD-PROBE-10 | 原样传递 | 空值写 0 | 空值写 0 | 否 | SRC-M1-SPEC |
| CTR-PROBE-01 | OP-PROBE-01 | 出站 | `coverageRange` | 覆盖区间 | 证据批次 | FLD-PROBE-11 | 原样传递（ISO 8601） | 空值省略 | 空值省略 | 否 | SRC-M1-SPEC |
| CTR-PROBE-01 | OP-PROBE-01 | 入站 | `batchId` | 批次标识 | 证据批次 | FLD-PROBE-12 | 原样回显 | 缺失视为响应非法并重试 | 响应非法重试 | 否 | SRC-M1-SPEC |
| CTR-PROBE-01 | OP-PROBE-01 | 入站 | `batchStatus` | 批次状态 | 证据批次 | FLD-PROBE-12 | 原样记录 | 缺失视为响应非法并重试 | 响应非法重试 | 否 | SRC-M1-SPEC |
| CTR-PROBE-01 | OP-PROBE-01 | 入站 | `acceptedCount` | 已接收事件数 | 证据批次 | FLD-PROBE-10 | 用于核对补传结果 | 缺失视为响应非法并重试 | 响应非法重试 | 否 | SRC-M1-SPEC |
| CTR-PROBE-01 | OP-PROBE-01 | 入站 | `rejectedEvents[]` | 失败事件列表 | 证据事件 | FLD-PROBE-01 | `PARTIAL` 时定位失败项 | 空数组表示无失败项 | 按 `eventId` 重试 | 否 | SRC-M1-SPEC |
| CTR-PROBE-02 | OP-PROBE-02 | 出站 | `objectKey` | 对象键 | 证据包 | FLD-PROBE-15 | 路径参数原样传递 | 缺失拒绝上传 | 缺失拒绝上传 | 否 | SRC-M1-SPEC |
| CTR-PROBE-02 | OP-PROBE-02 | 出站 | `checksum` | 对象校验和 | 证据包 | FLD-PROBE-16 | 原样传递 | 缺失拒绝上传 | 缺失拒绝上传 | 否 | SRC-M1-SPEC |
| CTR-PROBE-02 | OP-PROBE-02 | 出站 | `contentLength` | 对象字节数 | 证据包 | FLD-PROBE-16 | 用于限额判断 | 超过 200 MB 拒绝上传 | 超限拒绝 | 否 | SRC-M1-SPEC |

### 10.2 错误码

| 错误ID | 应用编码前缀 | 触发条件 | 用户提示 | 可重试 | 已核验 | 依据ID |
|---|---|---|---|---|---|---|
| ERR-PROBE-01 | 400 `BAD_BATCH` | 批次缺少必填字段或枚举非法 | 批次校验失败 | 否 | 规格约定，接口前缀未核验 | SRC-M1-SPEC |
| ERR-PROBE-02 | 401 `UNAUTHENTICATED` | 凭据缺失或无效 | 未认证 | 否 | 规格约定，认证方式待确认 | SRC-M1-SPEC |
| ERR-PROBE-03 | 413 `BATCH_TOO_LARGE` | 批次超过 5 MB | 批次过大 | 否（拆批后重试一次） | 规格约定 | SRC-M1-SPEC |
| ERR-PROBE-04 | 429 `OVERLOAD` | 接入侧并发或体积超限 | 过载，稍后重试 | 是 | 规格约定 | SRC-M1-SPEC |
| ERR-PROBE-05 | 503 `STORAGE_UNAVAILABLE` | 接入侧存储不可用 | 接入侧暂不可用 | 是 | 规格约定 | SRC-M1-SPEC |
| ERR-PROBE-06 | 400 `CHECKSUM_MISMATCH` | 上传校验和与对象不一致 | 对象校验失败 | 否 | 规格约定 | SRC-M1-SPEC |
| ERR-PROBE-07 | 413 `OBJECT_TOO_LARGE` | 单个证据包超过 200 MB | 证据包过大 | 否 | 规格约定 | SRC-M1-SPEC |
| ERR-PROBE-08 | 401 `UNAUTHENTICATED` | 上传凭据缺失或无效 | 未认证 | 否 | 规格约定 | SRC-M1-SPEC |
| ERR-PROBE-09 | 429 `OVERLOAD` | 对象存储限额触发 | 过载，稍后重试 | 是 | 规格约定 | SRC-M1-SPEC |

错误码的 HTTP 状态与业务码属于本系统自定约定，不套用苍穹应用编码前缀；若后续要求与苍穹统一编码，需另行确认。

## 11. 澄清项、风险与决策

| 问题ID | 影响ID | 严重度 | 问题 | 答案/状态 | 决策人 | 日期 |
|---|---|---|---|---|---|---|
| Q-PROBE-01 | REQ-PROBE-03 | 高 | 目标 JDK 版本是否公开 `jdk.jfr`（JDK 11 起为标准 API） | 已确认：以 JDK 17 为主、少量 JDK 8；JFR 采集范围限定 JDK 11 及以上 | 项目方 | 2026-11-24 |
| Q-PROBE-02 | REQ-PROBE-01 | 高 | 真实苍穹的请求入口、异步执行模型与插桩点 | 未取得授权资料 | 项目方 | 未指定 |
| Q-PROBE-03 | REQ-PROBE-03 | 中 | 目标磁盘容量与导出并发上限 | 已确认：JFR `maxSize` 2 GB、同时导出 1 | 项目方 | 2026-11-24 |
| Q-PROBE-04 | REQ-PROBE-05 | 高 | 接入侧与对象存储的认证方式（单向或双向、凭据来源） | 待确认；G1 前置确认项 | 项目方 | 未指定 |
| Q-PROBE-05 | REQ-PROBE-03 | 中 | 跨 Agent 的 `FREEZE_EVIDENCE` 冻结命令是否属 M1 | 未确认里程碑归属，本轮不实现 | 项目方 | 未指定 |
| Q-PROBE-06 | REQ-PROBE-01 | 中 | 目标环境允许的本地写入目录与权限 | 未提供 | 项目方 | 未指定 |
| Q-PROBE-07 | REQ-PROBE-10 | 中 | 超时上限 10 分钟与长事务业务语义是否冲突 | 未提供，暂用 10 分钟初值 | 项目方 | 未指定 |

## 12. 追溯矩阵

| 来源ID@版本 | 需求 | 规则 | 适配差异 | 验收场景 | 测试条件 | 菜单导航 | 状态 |
|---|---|---|---|---|---|---|---|
| SRC-M1-SPEC@v1 | REQ-PROBE-01、REQ-PROBE-02、REQ-PROBE-04、REQ-PROBE-05、REQ-PROBE-07、REQ-PROBE-08、REQ-PROBE-09、REQ-PROBE-10 | RULE-PROBE-01、RULE-PROBE-02、RULE-PROBE-06、RULE-PROBE-07、RULE-PROBE-09、RULE-PROBE-10、RULE-PROBE-11、RULE-PROBE-12、RULE-PROBE-13 | GAP-PROBE-01、GAP-PROBE-02、GAP-PROBE-04、GAP-PROBE-05、GAP-PROBE-07、GAP-PROBE-08、GAP-PROBE-09、GAP-PROBE-10 | BDD-PROBE-01、02、05、06、09、10、11、12 | TCOND-PROBE-01、02、05、06、09、10、11、12 | N/A | 候选 |
| SRC-M1-JFR@v1 | REQ-PROBE-03 | RULE-PROBE-03、RULE-PROBE-04、RULE-PROBE-05、RULE-PROBE-14 | GAP-PROBE-03 | BDD-PROBE-03、04、14、15 | TCOND-PROBE-03、04、13、14 | N/A | 候选 |
| SRC-M1-SW@v1 | REQ-PROBE-06 | RULE-PROBE-08 | GAP-PROBE-06 | BDD-PROBE-07、08、13 | TCOND-PROBE-07、08 | N/A | 候选 |
<!-- GENERATED:END -->

<!-- MANUAL:START owner=customer -->
## 13. 客户评审批注

| 批注ID | 章节/稳定ID | 批注 | 提出人 | 日期 | 是否形成CHG | CHG ID |
|---|---|---|---|---|---|---|
<!-- MANUAL:END -->
