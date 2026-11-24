---
schemaVersion: "5.0"
specSetId: "SPECSET-PDA-COSMIC7"
specSetVersion: "0.1.0"
unitId: "PDA-PROBE"
unitType: "API"
version: "0.2.4"
previousVersion: "0.2.3"
changeLevel: "PATCH"
status: "DRAFT"
title: "证据采集 Agent 侧"
owner: "监控工程维护方"
acceptanceOwner: "项目方"
contextRef: "CTX-PROJECT"
sharedRefs: "N/A"
baselineState: "N/A"
---

# Spec：证据采集 Agent 侧

> 状态 `DRAFT`。本文件已按 Unit Spec 模板补齐需求分区并登记进 `manifest.md`；G1 经三轮独立需求质检未通过（第三轮 `BLOCKED`），阻断项按项目方 2026-11-24 答复修订为 0.2.3，待新检查 Run。项目方已于 2026-11-24 答复 M1 业务确认清单 18 项：目标环境以 JDK 17 为主、少量 JDK 8，本 Unit 的 JFR 采集范围限定 JDK 11 及以上。本轮 G1 范围仅覆盖本地 Docker 合成（`CONFIRM-M1-04` 与《M1业务确认回复记录》§4）；真实苍穹版本/补丁、部署形态、JVM 启动参数与本地写入目录均为 `TO_CONFIRM`，进入 G2 前由项目方确认，见第 9 章开放问题。G1 范围风险接受记录 `EVD-M1-G1-RISK-ACCEPT` 由控制面登记：批准人项目方、日期 2026-11-24、责任人监控工程维护方、期限 G2 设计评审前、失效条件为目标环境事实变化或进入 G2 设计。接入侧鉴权已由项目方确认（2026-11-24）为 G2 设计输入，`Q-PROBE-04` 在 G2 设计评审前关闭。

| 项目 | 内容来源 |
|---|---|
| 文档 ID、版本、状态 | 本文 frontmatter 的 unitId、version、status |
| 负责人 / 评审人 | 负责人：监控工程维护方；验收负责人：项目方；评审记录见第 10 章 |
| 更新日期 | 2026-11-24（首个候选版本含独立质检修正；同日按项目方确认回填确认字段） |
| 对应计划 | 未生成 `plan.md`；进入设计阶段后派生 |

## 0. 概述与核心逻辑

### 0.1 一句话说明

监控工程维护方在目标 JVM 内安装采集扩展后，系统维护活跃执行表，在请求仍进行但耗时超过判定阈值时本地触发，保护并导出卡顿前 JFR 窗口，把大对象先经接入侧写入对象存储，再把对象引用连同事件元数据经有界非阻塞队列异步上报；接入侧不可用时本地按限额保留并在恢复后幂等补传。本轮新增采集与上报，不改变 SkyWalking 既有 Trace 上报行为。

### 0.2 系统全景

参与方：业务请求方（真实苍穹用户，本轮不接受压测）、目标 JVM 内的业务应用、本扩展、SkyWalking Agent 与 OAP（只读依赖）、证据接入服务 `PDA-INGEST`（本轮新增）、本地磁盘（JFR 与缓冲）、对象存储（由接入侧内部写入，证据包存放）。本轮改动位置是 Agent 插件目录内的扩展与本地磁盘；OAP、BanyanDB、Horizon 为只读依赖，不在本轮修改。

### 0.3 一次业务处理的主流程

1. 请求进入被增强的方法，扩展在内存登记节点（`REQ-PROBE-01`、`RULE-PROBE-01`）。
2. 定时扫描以 500 毫秒（可调初值）周期检查活跃节点；命中“操作基线 + 固定阈值”即判定超阈值（`RULE-PROBE-02`、`RULE-PROBE-13`）。
3. 命中后保护缓存并导出 JFR：触发时刻导出一次，触发后 60 秒再导出一次，两次导出属于同一证据包，合起来覆盖触发前不少于 10 分钟、触发后不少于 60 秒（`RULE-PROBE-03`、`RULE-PROBE-04`）。
4. 证据包上传到接入侧 `PDA-INGEST`，由接入侧写入对象存储并返回对象键与校验和；元数据与对象引用进入有界队列，由独立线程异步上报（`RULE-PROBE-14`、`RULE-PROBE-12`）。
5. 上报失败时本地保留、退避重试，恢复后按事件幂等键补传（`RULE-PROBE-07`）。
6. 请求结束写入终态；超过超时上限仍无 END 记录的节点转 `UNKNOWN_END`，迟到 END 到达后补写 `COMPLETED` 更新行（`RULE-PROBE-10`）。

### 0.4 调用时序

业务线程只做内存登记与入队；JFR 导出、接入侧对象上传与网络上报在独立线程完成，接入侧不可用时的失败不返回给业务调用方。完整时序见附录 A6.3 的 `unit:requirement.sequence-diagram`。

### 0.5 重试与超时规则

上报失败按指数退避重试，重试仅发生在独立上报线程；幂等前提是每条事件带唯一 `eventId`，接入侧重复键直接短路。服务端处理上限为 30 秒，客户端连接超时 5 秒、读取超时 45 秒，因此正常慢批不会被判为失败。`400`、`401`、`403` 不重试，直接计入丢弃；`413` 不自动重试，按 5 MB 上限拆批后重发一次，拆批重发成功不计数，拆批后仍超限则丢弃并计入丢失计数与缺口；`429` 与 `503` 退避重试。接入侧返回 `PARTIAL` 时，成功项不重发，仅按 `rejectedEvents` 中的 `eventId` 重试失败项，计数与失败列表保持一致；重试耗尽或本地缓存达到上限时丢弃并按 `RULE-PROBE-07` 计数。业务请求本身不因上报失败重试。

### 0.6 限流与并发规则

事件队列有界（容量初值 10000 条），满时按事件优先级丢弃并保留故障事件：存在低优先级事件时淘汰最旧的低优先级事件；不存在可淘汰项时拒绝新事件并计入丢失计数与缺口，不阻塞业务线程。每个采集实例内同时导出数不超过 1，其余排队或拒绝并计数；集群级上限另行定义协调机制与范围。pin 数量与持有时间有上限（3 个 / 15 分钟，可调初值，见 `RULE-PROBE-03`）。采集侧出站并发不超过接入侧并发上限 4，`429` 与 `503` 触发全局退避。录制不可用（磁盘不可写或空间不足）时，JFR 不启动或停止并计数，事件标注 `JFR_UNAVAILABLE`，其他采集按配置继续，不阻塞业务。以上均为可调初值。

### 0.7 状态流转与熔断规则

节点状态为 `RUNNING`、`COMPLETED`、`UNKNOWN_END`。`RUNNING` 收到 END 记录转 `COMPLETED`；超过超时上限（初值 10 分钟，独立配置且小于录制 `maxAge`）仍无 END 转 `UNKNOWN_END`；`UNKNOWN_END` 之后收到迟到 END 时写入 `COMPLETED` 更新行，原 `UNKNOWN_END` 行保留为历史，接入侧按节点键更新最新状态。状态只按时间向前推进，不出现 `COMPLETED` 回退为 `RUNNING`。采集降级开关关闭后不产生新证据，已有缓冲按限额保留；关闭时如存在进行中导出，先中断该导出并在证据包标注缺口（`RULE-PROBE-11`）。熔断不适用：本 Unit 无熔断器。

### 0.8 术语表

- 活跃执行表：记录进行中请求与方法节点及开始时间的本地内存结构。
- 节点键：`nodeId`，由实例、入口标识、节点类型与开始时刻组成，是接入侧更新同一节点的依据。
- 操作基线：按操作类型统计的历史耗时参考值（P95），缺失时退回固定阈值。
- pin：触发时对缓存窗口的保护标记，有数量与持有时限。
- 证据：JFR 证据包（对象）与事件元数据的集合。
- 降级开关：人工或配置关闭采集的开关。

## 1. 背景与问题

现状：M0 只验证 SkyWalking 标准 Trace 上报与本地运行，未保存未结束请求的完整历史，也无法在请求结束前导出卡顿前窗口。已核实依据为冻结的 `API-PDA-MONITOR` v0.1.0 与 A-1.0 规格 §2。本轮 G1 范围仅覆盖本地 Docker 合成（`CONFIRM-M1-04` 与《M1业务确认回复记录》§4），范围风险按 `EVD-M1-G1-RISK-ACCEPT` 由控制面登记接受；真实苍穹版本/补丁、部署形态、JVM 启动参数与本地写入目录均为 `TO_CONFIRM`，进入 G2 前由项目方确认。目标 JDK 已确认为以 JDK 17 为主、少量 JDK 8；JDK 8 实例不采集 JFR，其他采集能力照常，证据标注 `JFR_UNSUPPORTED`。

## 2. 目标与非目标

### 2.1 目标

请求未结束即识别超阈值并留痕；证据覆盖故障前与故障后窗口；洪峰与断链下不阻塞业务；证据可按 `traceId` 对齐标准链路；证据不含参数与凭据明文。成功口径见 A2 的 OBJ 表。

### 2.2 非目标

不做执行关系图与关联分析（M2）、规则与 AI 诊断（M3）、权限审计台（M4）；不修改 OAP、BanyanDB、Horizon 与既有插件行为；不在业务线程做序列化、网络重试或文件上传；跨 Agent 的 FREEZE_EVIDENCE 冻结命令是否属 M1 待确认（`Q-PROBE-05`），本轮不实现。

## 3. 用户与场景

角色：运维值班人员（查看触发与证据）、监控工程维护方（安装与调参）。入口：Agent 安装目录与配置；无界面。

## 4. 功能需求

十项需求见 A2 的 `unit:requirement.profile`，逐项展开为规则、场景与测试条件。

## 5. 非功能需求

见 A4 的 `unit:requirement.nfr`：业务线程开销、磁盘与内存上限、断链连续性、脱敏、对象上传失败的可恢复性。

## 6. 接口与数据

### 6.1 接口目录

出站契约 `CTR-PROBE-01`（证据批次上报）与 `CTR-PROBE-02`（证据包上传），对端分别为 `PDA-INGEST` 的 `CTR-INGEST-01` 与 `CTR-INGEST-03`；字段、操作与错误见 A6.3。

### 6.2 字段与数据字典

见 A6.1 的 `unit:requirement.data`。

### 6.3 审计与日志字段

留痕字段：`batchId`、`eventId`、`nodeId`、`instanceId`、`traceId`、`occurredAt`、`eventType`、`nodeStatus`、`exportId`；不记录参数明文与凭据。审计留痕保留期初值 30 天（初值可调；客户确认未取得，见 `Q-PROBE-11`），可按 `eventId` 与 `traceId` 查询。

### 6.4 错误码与异常处理

见 A6.3 的 `unit:contract.errors`。

## 7. 验收标准

见 A3 的 `unit:scenario.bdd` 与 `unit:verification.conditions`；只定义判据，不代表已执行。

## 8. 约束与假设

约束：JFR 采集要求目标 JDK 公开 `jdk.jfr`（JDK 11 起为标准 API）；项目方确认目标环境以 JDK 17 为主，少量 JDK 8 老客户不在 M1 JFR 采集范围，JDK 8 实例不采集 JFR、其他采集能力照常，需替代方案时另立 Unit；真实苍穹版本/补丁、部署形态、JVM 启动参数与本地写入目录未确认，进入 G2 前由项目方确认（责任人：项目方）；采集必须只读，不修改业务数据。假设：目标环境允许在 Agent 目录写入本地文件，并允许扩展通过 HTTPS 访问接入服务（对象存储由接入侧写入，采集侧不直连）。

## 9. 开放问题

见 A4 的 `unit:requirement.clarifications`。

## 10. 变更记录

见 A4 的 `unit:changeHistory`。

## 附录：结构化事实明细

## A1. 背景、目标与边界

#### <a id="spec-unit-identity"></a>明细：unit:identity
<!-- unit:identity -->
| 业务对象 | 触发 | 可观察结果 | 范围 | 非范围 | 事务/数据边界 | 发布/回滚边界 | 回滚组 | 上游Unit | 下游Unit |
|---|---|---|---|---|---|---|---|---|---|
| 活跃执行节点与证据事件 | 请求进入增强方法或定时扫描命中 | 活跃表可查 RUNNING 节点；证据含触发前窗口 | 采集、本地留存、对象上传、异步上报 | 执行图、AI 诊断、权限台 | 只读业务数据；本地文件、内存队列与证据包为自有数据 | 扩展 JAR 与本地配置；停用后回到无采集状态 | M1-PROBE | API-PDA-MONITOR | PDA-INGEST |

#### <a id="spec-unit-sources"></a>明细：unit:sources
<!-- unit:sources -->
| 来源ID | 类型 | 位置/对象 | 版本/Commit | SHA256 | 置信度 | 状态 |
|---|---|---|---|---|---|---|
| SRC-M1-SPEC | SPEC | A-1.0 规格 §2 与 §10.1；原件为客户材料，按约定不入库，仅登记哈希 | A-1.0，sha256 8ebddc99f68d001bde95e77ff92fb30fabff1b528d1922a1b30f8367a3e75cb8 | 8ebddc99f68d001bde95e77ff92fb30fabff1b528d1922a1b30f8367a3e75cb8 | 高 | CONFIRMED |
| SRC-M1-JFR | OFFICIAL | https://docs.oracle.com/en/java/javase/21/docs/api/jdk.jfr/jdk/jfr/Recording.html | 2026-11-24 抓取页面 | 48d3591ea90233f2d50c4f349b0d645c0e0711a330d3e9f177c30fa78fd24ec1 | 高 | CONFIRMED |
| SRC-M1-SW | OFFICIAL | https://skywalking.apache.org/docs/skywalking-java/v9.8.0/en/setup/service-agent/java-agent/java-plugin-development-guide/ | v9.8.0 文档，2026-11-24 抓取页面 | f55cc196220db45ff055d56704addb97771f32c909c62011f5909ccbde5bfb05 | 高 | CONFIRMED |
| SRC-M1-M0 | BASELINE | 交付输出/业务单元/本地原生监控底座/spec.md | API-PDA-MONITOR 0.1.0，SHA256 6b87637f6a93f3c53bcd0ce7a3c8cafba9eedce35350f313b261139b6065c648 | 6b87637f6a93f3c53bcd0ce7a3c8cafba9eedce35350f313b261139b6065c648 | 高 | CONFIRMED |

#### <a id="spec-unit-baseline-behaviors"></a>明细：unit:baseline.behaviors
<!-- unit:baseline.behaviors -->
| Baseline ID | 入口/对象 | 当前行为 | 扩展点 | 依赖 | Evidence ID | 置信度 | 知识缺口 |
|---|---|---|---|---|---|---|---|
| BASE-M1-PROBE-01 | 目标 JVM 与 Agent 安装目录 | 现状只有标准 Trace 上报与本地运行栈，无活跃表、无 JFR 管理、无证据上报 | Agent 插件目录与 `skywalking-plugin.def` 注册点 | SkyWalking Agent v9.8 | SRC-M1-M0 | 高 | 真实苍穹入口与异步执行模型未确认 |

#### <a id="spec-unit-applicability"></a>明细：unit:applicability
<!-- unit:applicability -->
| 分区组 | 适用性 | 依据/理由 |
|---|---|---|
| 字段与数据 | 适用 | 事件字段与本地文件是本 Unit 核心事实 |
| 界面与导航 | 不适用 | 采集侧运行在 JVM 内，无页面、菜单或元数据界面 |
| 状态流转 | 适用 | 节点状态 RUNNING/COMPLETED/UNKNOWN_END 与采集开关状态需要定义 |
| 系统集成 | 适用 | 与 SkyWalking 上下文、接入侧契约、对象存储、本地磁盘交互 |
| 复杂流程 | 适用 | 扫描、触发、导出、断链补传与状态迁移存在多分支 |

## A2. 客户目标、原子需求与业务规则

#### <a id="spec-unit-requirement-profile"></a>明细：unit:requirement.profile
<!-- unit:requirement.profile -->
| 需求ID | 需求名称 | 业务域 | 需求类型 | 原始来源ID/位置 | 提出人 | 适用组织 | 业务角色 | 前置条件 | 负责人 | 验收负责人 | 优先级 |
|---|---|---|---|---|---|---|---|---|---|---|---|
| REQ-PROBE-01 | 活跃执行表登记 | 监控采集 | 功能 | SRC-M1-SPEC §2.2 步骤 1 至 3 | 项目方 | 全部目标实例 | 运维值班人员 | Agent 已安装并启用 | 监控工程维护方 | 项目方 | P0 |
| REQ-PROBE-02 | 超阈值本地触发 | 监控采集 | 功能 | SRC-M1-SPEC §2.2 步骤 3 | 项目方 | 全部目标实例 | 运维值班人员 | 活跃表可用 | 监控工程维护方 | 项目方 | P0 |
| REQ-PROBE-03 | JFR 滚动录制与导出 | 监控采集 | 功能 | SRC-M1-SPEC §2.2 步骤 4 与 §2.4 | 项目方 | 全部目标实例 | 运维值班人员 | JFR 可用且已启用 | 监控工程维护方 | 项目方 | P0 |
| REQ-PROBE-04 | 有界事件流与丢失可见 | 监控采集 | 功能 | SRC-M1-SPEC §2.4 | 项目方 | 全部目标实例 | 运维值班人员 | 队列已启用 | 监控工程维护方 | 项目方 | P0 |
| REQ-PROBE-05 | 断链本地保留与幂等补传 | 监控采集 | 接口 | SRC-M1-SPEC §2.4 | 项目方 | 全部目标实例 | 运维值班人员 | 接入侧地址已配置 | 监控工程维护方 | 项目方 | P0 |
| REQ-PROBE-06 | Trace 关联与缺失标注 | 监控采集 | 功能 | SRC-M1-SPEC §2.2 步骤 2 | 项目方 | 全部目标实例 | 运维值班人员 | SkyWalking 上下文可读 | 监控工程维护方 | 项目方 | P1 |
| REQ-PROBE-07 | 参数与文件脱敏 | 监控采集 | 功能 | SRC-M1-SPEC §10.1 T16 | 项目方 | 全部目标实例 | 运维值班人员 | 事件已产生 | 监控工程维护方 | 项目方 | P0 |
| REQ-PROBE-08 | 采集降级开关 | 监控采集 | 功能 | SRC-M1-SPEC §2.4 降级要求 | 项目方 | 全部目标实例 | 监控工程维护方 | 扩展已加载 | 监控工程维护方 | 项目方 | P1 |
| REQ-PROBE-09 | 异步上报线程归属 | 监控采集 | 功能 | SRC-M1-SPEC §2.4 不阻塞要求 | 项目方 | 全部目标实例 | 运维值班人员 | 证据已入队 | 监控工程维护方 | 项目方 | P0 |
| REQ-PROBE-10 | 未完成节点状态与迟到补齐 | 监控采集 | 功能 | SRC-M1-SPEC §2.2 步骤 6 | 项目方 | 全部目标实例 | 运维值班人员 | 节点已登记 | 监控工程维护方 | 项目方 | P1 |

#### <a id="spec-unit-requirement-objectives"></a>明细：unit:requirement.objectives
<!-- unit:requirement.objectives -->
| 目标ID | 需求ID | 目标类型 | 目标来源ID | 当前问题 | 业务影响 | 目标结果 | 现状基线 | 目标值/判定标准 | 测量口径/环境/时间窗 | 范围内 | 范围外 | 确认状态 |
|---|---|---|---|---|---|---|---|---|---|---|---|---|
| OBJ-PROBE-01 | REQ-PROBE-01 | 可观测性 | SRC-M1-SPEC | 无法看到进行中请求 | 卡顿时只能等请求结束再看链路 | 慢请求进行中即可查到节点状态 | 无活跃表（BASE-M1-PROBE-01） | 慢请求进行中时活跃表存在该节点且状态为 RUNNING | 本地合成服务注入慢调用，触发后 1 秒内查询 | 活跃表与状态 | 执行图与关联分析 | 已确认 |
| OBJ-PROBE-02 | REQ-PROBE-02 | 时效性 | SRC-M1-SPEC | 卡顿只能事后发现 | 故障窗口证据缺失 | 请求未结束时本地判定并触发 | 无触发器（BASE-M1-PROBE-01） | 请求耗时达到判定阈值时触发记录时间早于请求结束时间 | 本地合成慢 3 秒请求，观察触发与结束时间戳 | 本地触发判定 | 生产误报率调优 | 已确认 |
| OBJ-PROBE-03 | REQ-PROBE-03 | 证据完整性 | SRC-M1-SPEC | 无卡顿前运行数据 | 无法回看故障前状态 | 导出证据包覆盖触发前后窗口 | 无 JFR 管理（BASE-M1-PROBE-01） | 同一证据包两次导出合起来覆盖触发前不少于 10 分钟、触发后不少于 60 秒，且标注缺口 | 本地合成触发后解析导出文件时间范围 | 滚动录制与导出 | 跨实例冻结命令 | 已确认 |
| OBJ-PROBE-04 | REQ-PROBE-04 | 稳定性 | SRC-M1-SPEC | 事件洪峰可能积压 | 采集反过来拖慢业务 | 队列有界且丢弃可见 | 无事件流（BASE-M1-PROBE-01） | 注入事件量超过队列容量（初值 10000 条）时，业务请求成功率不低于注入前同负载基线且无请求失败；丢失计数与缺口区间可读出，覆盖区间不包含丢失时段 | 本地合成：注入前同负载基线运行 5 分钟且不少于 1000 请求并记录成功率，注入期间测量窗口同为 5 分钟、样本量不少于 1000 请求 | 队列与计数 | 全量事件无损 | 已确认 |
| OBJ-PROBE-05 | REQ-PROBE-05 | 连续性 | SRC-M1-SPEC | 断链会丢证据 | 故障期证据缺失 | 断链期间业务不受影响，保留期内证据恢复后补齐 | 无上报（BASE-M1-PROBE-01） | 断开接入侧 5 分钟（小于缓冲上限 10 分钟）后恢复，业务成功率不低于注入前同负载基线且无请求失败，接入侧按 eventId 无重复；断链达到缓冲上限时按限额丢弃且计数一致 | 本地断开接入端并恢复，注入前与断链期间同为 5 分钟、各不少于 1000 请求，核对记录数与成功率 | 本地补传 | 跨机房容灾 | 已确认 |
| OBJ-PROBE-06 | REQ-PROBE-06 | 可追溯性 | SRC-M1-SPEC | 证据与标准链路对不上 | 无法定位到具体链路 | 证据可按 traceId 对齐，缺失时标注 | 无关联（BASE-M1-PROBE-01） | 有上下文时证据含 traceId；上下文缺失时标注 TRACE_MISSING 且不写入编造值 | 本地合成有上下文与无上下文两种请求 | Trace 关联 | OAP 侧改造 | 已确认 |
| OBJ-PROBE-07 | REQ-PROBE-07 | 安全合规 | SRC-M1-SPEC | 事件与 JFR 可能带参数明文 | 敏感数据外泄风险 | 参数不进入事件，证据包不含凭据与参数明文 | 无脱敏逻辑（BASE-M1-PROBE-01） | 含敏感值的请求在事件、导出证据包与接入侧均无明文 | 本地注入敏感参数，扫描事件与证据包字节 | 事件与证据包脱敏 | 数据库侧审计 | 已确认 |
| OBJ-PROBE-08 | REQ-PROBE-08 | 可控性 | SRC-M1-SPEC | 无关闭手段 | 排障期间无法止损 | 可关闭采集且不影响业务与 Trace | 无开关（BASE-M1-PROBE-01） | 关闭后不再产生新证据，业务成功率不低于注入前同负载基线且无请求失败，Trace 上报正常 | 本地切换开关后重复请求，切换前后各 5 分钟、各不少于 1000 请求 | 本地开关 | 远程集中配置 | 已确认 |
| OBJ-PROBE-09 | REQ-PROBE-09 | 性能隔离 | SRC-M1-SPEC | 上报若在业务线程会拖慢请求 | 采集成为故障源 | 上传与重试不在业务线程执行 | 无上报线程（BASE-M1-PROBE-01） | 业务线程无网络调用栈；上报与上传线程独立且有界 | 本地线程栈抽样与接入侧断开观察 | 线程归属 | 系统级调优 | 已确认 |
| OBJ-PROBE-10 | REQ-PROBE-10 | 证据完整性 | SRC-M1-SPEC | 无 END 的节点无法判定终态 | 长事务被当成已完成 | 超时节点标记未知结束，迟到 END 可补齐 | 无状态收敛（BASE-M1-PROBE-01） | 超时无 END 的节点为 UNKNOWN_END；迟到 END 后最新状态为 COMPLETED 且历史行保留 | 本地人为缺失 END 与延迟发送 END | 节点状态收敛 | 长事务语义调优 | 已确认 |

#### <a id="spec-unit-requirement-rules"></a>明细：unit:requirement.rules
<!-- unit:requirement.rules -->
| 规则ID | 需求ID | 规则类别 | 来源类型 | 触发 | 条件 | 输入 | 计算/判断规则 | 结果/状态变化 | 错误提示 | 可观察结果 | Evidence ID |
|---|---|---|---|---|---|---|---|---|---|---|---|
| RULE-PROBE-01 | REQ-PROBE-01 | 计算 | 规格 | 方法进入或离开 | 扩展已启用 | traceId、spanId、方法标识、时间戳 | 登记节点并记录开始时间；扫描周期 500 毫秒为可调初值；节点键由实例、入口标识、节点类型与开始时刻组成 | 节点进入活跃表 | 无 | 活跃表出现 RUNNING 节点 | SRC-M1-SPEC |
| RULE-PROBE-02 | REQ-PROBE-02 | 计算 | 规格 | 扫描周期到达 | 节点仍未结束 | 节点耗时、操作基线 | 判定阈值取“操作基线 P95 乘系数（初值 3，可调初值）”与“固定阈值 3 秒（可调初值）”中的较大值；基线样本不足或缺失时只用固定阈值 | 命中则生成触发记录 | 无 | 触发时间戳早于请求结束时间 | SRC-M1-SPEC |
| RULE-PROBE-03 | REQ-PROBE-03 | 计算 | 规格 | 触发命中 | pin 数量未达上限 3 个且持有未超 15 分钟（均为可调初值） | 节点标识、缓存窗口 | 申请 pin；超出上限拒绝并计数；持有超时释放 | pin 持有集合变化 | 计数递增 | pin 计数不超过 3 | SRC-M1-SPEC |
| RULE-PROBE-04 | REQ-PROBE-03 | 计算 | 官方文档 | 录制启动与触发 | 录制可启动；本地磁盘可写时写入 | maxAge 30 分钟、maxSize 2 GB（均为可调初值） | 录制写入磁盘仓库；触发时刻 dump 一次，触发后 60 秒在同一证据包内再 dump 一次；maxAge 决定可回溯时长；maxSize 超限淘汰最旧数据并记录缺口；磁盘不可写或空间不足时 JFR 不启动或停止并计数，事件标注 JFR_UNAVAILABLE，其他采集按配置继续；目标 JDK 为 8 时不启动 JFR，事件标注 JFR_UNSUPPORTED | 证据包生成或 JFR 不可用标注 | 二次导出失败时标注尾部缺口；录制不可用不阻塞业务 | 证据包覆盖触发前不少于 10 分钟、触发后不少于 60 秒；JFR_UNAVAILABLE 与 JFR_UNSUPPORTED 计数可读出 | SRC-M1-JFR |
| RULE-PROBE-05 | REQ-PROBE-03 | 计算 | 规格 | 导出请求到达 | 同一采集实例已有导出进行中 | 导出任务标识 | 每个采集实例内同时导出数不超过 1，其余排队或拒绝并计数；集群级上限另行定义协调机制与范围 | 导出状态变化 | 拒绝提示写入日志 | 同一采集实例内同时导出数不超过 1 | SRC-M1-SPEC |
| RULE-PROBE-06 | REQ-PROBE-04 | 计算 | 规格 | 队列达到容量 | 新事件到达 | 事件类型与优先级 | 优先级为故障事件（触发、导出、状态收敛）最高，入口与方法事件其次，SQL 事件最低；队列满且存在低优先级事件时淘汰最旧的低优先级事件；不存在可淘汰项时拒绝新事件并计入丢失计数与缺口，保留既有故障事件，不阻塞业务线程 | 计数与缺口区间更新 | 无 | 丢失计数与注入量可核对，缺口区间可读出 | SRC-M1-SPEC |
| RULE-PROBE-07 | REQ-PROBE-05 | 计算 | 规格 | 上报或上传失败 | 本地保留未超缓冲上限（5 至 10 分钟区间可配，初值 10 分钟） | 事件批次、eventId、rejectedEvents | 指数退避重试；超出保留上限、重试耗尽或被判定不可重试时丢弃并计数；`413` 不自动重试，按 5 MB 上限拆批后重发一次，拆批重发成功不计数，拆批后仍超限则丢弃并计入丢失计数与缺口；恢复后按 eventId 补传；收到 PARTIAL 时成功项不重发，仅按 rejectedEvents 的 eventId 重试失败项，acceptedCount 与失败列表之和等于本批事件数；每个丢弃路径同时更新丢失计数与缺口区间 | 本地缓冲与接入侧记录变化 | 无 | 接入侧按 eventId 无重复记录，丢弃与缺口可核对 | SRC-M1-SPEC |
| RULE-PROBE-08 | REQ-PROBE-06 | 计算 | 官方文档 | 事件生成 | 上下文可捕获 | ContextManager 快照 | 可用时写入 traceId 与 spanId；不可用时写 TRACE_MISSING，不生成替代值 | 事件字段赋值 | 无 | 有无上下文两种请求分别带 traceId 或 TRACE_MISSING | SRC-M1-SW |
| RULE-PROBE-09 | REQ-PROBE-07 | 计算 | 规格 | 事件写入前与证据包上传前 | 含 SQL 参数、请求参数或凭据模式 | SQL 模板、参数值、证据包字节 | 事件只保留 SQL 模板，参数一律不写入；JFR 启用事件白名单，排除携带 SQL 文本、HTTP 头与连接串的事件类型；上传前对证据包字节做敏感模式扫描（password、passwd、pwd、token、secret、jdbc 连接串），命中即拒绝上传并计数 | 事件与证据包裁剪或拒绝 | 拒绝提示写入日志 | 事件与证据包中无参数与凭据明文 | SRC-M1-SPEC |
| RULE-PROBE-10 | REQ-PROBE-10 | 计算 | 规格 | 节点耗时超过超时上限仍无 END 记录 | 节点无 END 记录 | 节点开始时间、超时上限（初值 10 分钟，独立配置且小于录制 maxAge） | 转 UNKNOWN_END；其后收到 END 时写 COMPLETED 更新行并保留 UNKNOWN_END 历史行 | 节点状态迁移 | 无 | 节点状态为 UNKNOWN_END，迟到 END 后最新状态为 COMPLETED | SRC-M1-SPEC |
| RULE-PROBE-11 | REQ-PROBE-08 | 计算 | 规格 | 开关置为关闭 | 存在进行中节点或导出 | 开关状态 | 停止新证据生成与上报；进行中导出先中断并在证据包标注缺口；已有缓冲按限额保留；Trace 上报不受影响 | 采集状态变化 | 无 | 关闭后无新证据，业务与 Trace 正常 | SRC-M1-SPEC |
| RULE-PROBE-12 | REQ-PROBE-09 | 计算 | 规格 | 证据入队 | 上报线程可用 | 事件批次 | 业务线程只入队；序列化、网络调用与重试在独立线程执行 | 线程归属固定 | 无 | 业务线程栈中无网络调用 | SRC-M1-SPEC |
| RULE-PROBE-13 | REQ-PROBE-02 | 计算 | 规格 | 节点完成后的基线维护 | 操作键已确定 | 完成节点的耗时样本 | 操作键取操作类型与入口标识；窗口为最近 24 小时滑动；样本下限 100 条；每 5 分钟重算 P95 并落本地文件；冷启动无基线时只用固定阈值，样本数达标后自动启用基线阈值 | 基线值更新 | 无 | 基线值与启停状态可读出 | SRC-M1-SPEC |
| RULE-PROBE-14 | REQ-PROBE-03 | 计算 | 规格 | 证据包生成完成 | 脱敏扫描通过 | 证据包字节、校验和 | 先按 CTR-PROBE-02 把证据包上传到接入侧，由接入侧写入对象存储并返回对象键与校验和，再把对象键与校验和写入事件批次；可重试失败按 RULE-PROBE-07 重试；校验和不符（400 `CHECKSUM_MISMATCH`）与超限（413 `OBJECT_TOO_LARGE`）丢弃该证据包并计入丢失计数与缺口，不重试、不自动重建（`CONFIRM-M1-23`、`CONFIRM-M1-24`），不阻塞后续批次 | 对象键写入事件 | 上传失败计入丢弃 | 接入侧可按对象键取回且校验和一致 | SRC-M1-SPEC |

## A3. 业务场景与验收

#### <a id="spec-unit-scenario-bdd"></a>明细：unit:scenario.bdd
<!-- unit:scenario.bdd -->
| BDD ID | 需求ID | 规则引用 | 类型 | 角色ID | Given | When | Then | 客户确认 | 自动化候选 |
|---|---|---|---|---|---|---|---|---|---|
| BDD-PROBE-01 | REQ-PROBE-01 | RULE-PROBE-01 | 正常 | ROLE-OPS | 扩展已启用且服务运行 | 发起一次慢请求 | 请求进行中活跃表存在该节点且状态 RUNNING | 已确认 | 是 |
| BDD-PROBE-02 | REQ-PROBE-02 | RULE-PROBE-01, RULE-PROBE-02, RULE-PROBE-13 | 正常 | ROLE-OPS | 阈值取初值 3 秒且基线样本不足 | 发起耗时 3 秒且未结束的请求 | 触发记录时间早于请求结束时间 | 已确认 | 是 |
| BDD-PROBE-03 | REQ-PROBE-03 | RULE-PROBE-03, RULE-PROBE-04 | 正常 | ROLE-OPS | 录制已启动且磁盘可写 | 触发一次导出并等待 60 秒 | 同一证据包覆盖触发前不少于 10 分钟、触发后不少于 60 秒 | 已确认 | 是 |
| BDD-PROBE-04 | REQ-PROBE-03 | RULE-PROBE-03, RULE-PROBE-05 | 异常 | ROLE-OPS | 已存在 3 个未释放的 pin | 再触发一次导出 | 新请求被拒绝并计数，已有导出不受影响 | 已确认 | 是 |
| BDD-PROBE-05 | REQ-PROBE-04 | RULE-PROBE-06 | 边界 | ROLE-OPS | 队列容量为配置值 | 持续注入超过容量的普通事件 | 业务请求成功率不低于注入前同负载基线且无请求失败，低优先级事件先被丢弃，丢失计数与缺口区间可读出 | 已确认 | 是 |
| BDD-PROBE-06 | REQ-PROBE-05 | RULE-PROBE-07 | 异常 | ROLE-OPS | 接入侧断开 | 触发证据并等待 5 分钟后恢复 | 业务成功率不低于注入前同负载基线且无请求失败，接入侧按 eventId 无重复 | 已确认 | 是 |
| BDD-PROBE-07 | REQ-PROBE-06 | RULE-PROBE-08 | 正常 | ROLE-OPS | 请求带有效上下文 | 触发证据 | 证据含 traceId 与 spanId | 已确认 | 是 |
| BDD-PROBE-08 | REQ-PROBE-06 | RULE-PROBE-08 | 异常 | ROLE-OPS | 请求上下文不可用 | 触发证据 | 证据标 TRACE_MISSING 且无编造 traceId | 已确认 | 是 |
| BDD-PROBE-09 | REQ-PROBE-07 | RULE-PROBE-09 | 异常 | ROLE-OPS | 请求含敏感参数并已生成证据包 | 上报并扫描事件与证据包 | 事件、证据包与接入侧均无参数与凭据明文 | 已确认 | 是 |
| BDD-PROBE-10 | REQ-PROBE-08 | RULE-PROBE-11 | 边界 | ROLE-OPS | 采集开关为开启 | 置为关闭后重复请求 | 无新证据产生，业务成功率不低于注入前同负载基线且无请求失败，Trace 上报正常 | 已确认 | 是 |
| BDD-PROBE-11 | REQ-PROBE-09 | RULE-PROBE-12 | 正常 | ROLE-OPS | 上报线程可用 | 触发证据并抽样业务线程栈 | 业务线程栈无网络调用，上报在独立线程 | 已确认 | 是 |
| BDD-PROBE-12 | REQ-PROBE-10 | RULE-PROBE-10 | 异常 | ROLE-OPS | 节点超过超时上限仍无 END | 等待超时后再补发 END | 超时后状态为 UNKNOWN_END；补发 END 后最新状态为 COMPLETED 且历史行为 UNKNOWN_END | 已确认 | 是 |
| BDD-PROBE-13 | REQ-PROBE-06 | RULE-PROBE-08 | 异常 | ROLE-OPS | OAP 不可用 | 触发证据并上报 | 本地保留证据，证据标 TRACE_MISSING，业务成功率不低于注入前同负载基线且无请求失败 | 已确认 | 是 |
| BDD-PROBE-14 | REQ-PROBE-03 | RULE-PROBE-05 | 边界 | ROLE-OPS | 同一采集实例已有导出进行中 | 并发触发第二次导出 | 该实例内同时导出数不超过 1，第二个排队或拒绝并计数 | 已确认 | 是 |
| BDD-PROBE-15 | REQ-PROBE-03 | RULE-PROBE-14 | 正常 | ROLE-OPS | 证据包已生成且脱敏扫描通过 | 上报证据事件 | 先上传到接入侧取得对象键，事件含对象键与校验和；接入侧可按对象键取回且校验和一致 | 已确认 | 是 |
| BDD-PROBE-16 | REQ-PROBE-05 | RULE-PROBE-07 | 异常 | ROLE-OPS | 接入侧返回 PARTIAL 并列出 rejectedEvents | 上报线程处理响应 | 成功项不重发，失败项按 eventId 重试，acceptedCount 与 rejectedEvents 之和等于本批事件数 | 已确认 | 是 |
| BDD-PROBE-17 | REQ-PROBE-04 | RULE-PROBE-06 | 边界 | ROLE-OPS | 队列已满且不存在可淘汰的低优先级事件 | 新事件到达 | 新事件被拒绝并计入丢失计数与缺口，既有故障事件保留，业务线程不阻塞 | 已确认 | 是 |
| BDD-PROBE-18 | REQ-PROBE-03 | RULE-PROBE-04 | 异常 | ROLE-OPS | 目标实例本地磁盘不可写或空间不足 | 触发一次请求与导出 | JFR 录制不启动或停止并计数，事件标注 JFR_UNAVAILABLE，其他采集继续，业务请求正常完成 | 已确认 | 是 |
| BDD-PROBE-19 | REQ-PROBE-05 | RULE-PROBE-07, RULE-PROBE-14 | 异常 | ROLE-OPS | 上报凭据缺失、无效或无上报权限 | 上报批次与上传证据包 | 未认证返回 401、无权限返回 403，凭据不出现在日志与事件中 | 已确认 | 是 |
| BDD-PROBE-20 | REQ-PROBE-05 | RULE-PROBE-07 | 正常 | ROLE-OPS | 接入侧可用且批次校验通过 | 上报一批证据事件 | 接入侧返回 PERSISTED 与已接收计数，本地记录数与已接收计数一致 | 已确认 | 是 |
| BDD-PROBE-21 | REQ-PROBE-05 | RULE-PROBE-07 | 边界 | ROLE-OPS | 上报批次超过 5 MB 且接入侧返回 413 | 按 5 MB 上限拆批后重发一次 | 拆批重发成功的部分不计数；拆批后仍超限的批次被丢弃并计入丢失计数与缺口 | 已确认 | 是 |
| BDD-PROBE-22 | REQ-PROBE-03 | RULE-PROBE-14 | 异常 | ROLE-OPS | 上传证据包时接入侧返回 400 `CHECKSUM_MISMATCH` | 上传证据包 | 该证据包被丢弃并计入丢失计数与缺口，不重试、不自动重建后重传；引用该对象的证据事件不上报（`CONFIRM-M1-24`） | 已确认 | 是 |
| BDD-PROBE-23 | REQ-PROBE-03 | RULE-PROBE-14 | 边界 | ROLE-OPS | 单个证据包超过 200 MB 且接入侧返回 413 `OBJECT_TOO_LARGE` | 上传证据包 | 该证据包被丢弃并计入丢失计数与缺口，不重试、不重建；引用该对象的证据事件不上报（`CONFIRM-M1-23`） | 已确认 | 是 |

#### <a id="spec-unit-verification-conditions"></a>明细：unit:verification.conditions
<!-- unit:verification.conditions -->
| 测试条件ID | 需求ID | 规则/BDD引用 | 风险 | 正常判据 | 异常判据 | 边界判据 | 权限/状态判据 | 质量指标引用 | 自动化候选 |
|---|---|---|---|---|---|---|---|---|---|
| TCOND-PROBE-01 | REQ-PROBE-01 | RULE-PROBE-01, BDD-PROBE-01 | 活跃表未登记导致无法触发 | 慢请求进行中节点可见且状态 RUNNING | 节点缺失即为失败 | 极短请求结束后节点转为 COMPLETED | 无权限分支 | NFR-PROBE-01 | 是 |
| TCOND-PROBE-02 | REQ-PROBE-02 | RULE-PROBE-02, RULE-PROBE-13, BDD-PROBE-02 | 触发晚于请求结束，失去事前意义 | 触发时间戳早于结束时间戳 | 触发缺失或晚于结束即失败 | 基线缺失时按固定阈值触发；样本达到 100 条后按基线阈值触发 | 无权限分支 | NFR-PROBE-01 | 是 |
| TCOND-PROBE-03 | REQ-PROBE-03 | RULE-PROBE-03, RULE-PROBE-04, BDD-PROBE-03 | 窗口不足导致证据缺失 | 证据包覆盖前 10 分钟与后 60 秒并标注缺口 | 时间范围不足即失败 | 磁盘接近上限时淘汰最旧数据并在证据包标注缺口；JDK 8 实例不采集 JFR、事件标注 JFR_UNSUPPORTED，其余采集照常 | 无权限分支 | NFR-PROBE-02 | 是 |
| TCOND-PROBE-04 | REQ-PROBE-03 | RULE-PROBE-03, BDD-PROBE-04 | pin 无上限拖垮内存 | 第 4 个 pin 被拒绝并计数 | 未拒绝即失败 | 持有超 15 分钟自动释放 | 无权限分支 | NFR-PROBE-03 | 是 |
| TCOND-PROBE-05 | REQ-PROBE-04 | RULE-PROBE-06, BDD-PROBE-05 | 洪峰阻塞业务 | 业务成功率不低于注入前同负载基线且无请求失败，丢失计数与缺口区间可核对；基线为注入前同负载 5 分钟、不少于 1000 请求 | 业务失败、成功率低于基线或计数缺失即失败 | 队列恰满时先丢 SQL 事件，故障事件保留；注入期间测量窗口 5 分钟、样本不少于 1000 请求 | 无权限分支 | NFR-PROBE-03 | 是 |
| TCOND-PROBE-06 | REQ-PROBE-05 | RULE-PROBE-07, BDD-PROBE-06 | 断链丢证据或重放重复 | 恢复后记录完整且无重复，业务成功率不低于注入前同负载基线；基线与断链期间各 5 分钟、各不少于 1000 请求 | 业务失败、成功率低于基线或出现重复记录即失败 | 断链 5 分钟可全部补传；断链达到 10 分钟缓冲上限时按限额丢弃且计数一致 | 无权限分支 | NFR-PROBE-04 | 是 |
| TCOND-PROBE-07 | REQ-PROBE-06 | RULE-PROBE-08, BDD-PROBE-07 | 关联缺失导致无法定位 | 证据含与标准链路一致的 traceId | traceId 不一致即失败 | 无 | 无权限分支 | NFR-PROBE-01 | 是 |
| TCOND-PROBE-08 | REQ-PROBE-06 | RULE-PROBE-08, BDD-PROBE-08, BDD-PROBE-13 | 编造关联误导排查 | 缺失时标 TRACE_MISSING | 出现非空编造 traceId 即失败 | OAP 不可用时本地保留证据且标注缺失 | 无权限分支 | NFR-PROBE-01 | 是 |
| TCOND-PROBE-09 | REQ-PROBE-07 | RULE-PROBE-09, BDD-PROBE-09 | 敏感数据外泄 | 事件与证据包均无参数与凭据明文 | 出现明文即失败 | 证据包命中敏感模式时拒绝上传并计数 | 无权限分支 | NFR-PROBE-05 | 是 |
| TCOND-PROBE-10 | REQ-PROBE-08 | RULE-PROBE-11, BDD-PROBE-10 | 关闭不生效或影响业务 | 关闭后无新证据，业务成功率不低于注入前同负载基线且无请求失败 | 仍有新证据、成功率低于基线或业务受影响即失败 | 关闭时存在进行中导出则中断并标注缺口；再开启恢复正常采集 | 开关状态切换 | NFR-PROBE-04 | 是 |
| TCOND-PROBE-11 | REQ-PROBE-09 | RULE-PROBE-12, BDD-PROBE-11 | 上报阻塞业务线程 | 业务线程无网络调用 | 业务线程出现网络调用即失败 | 上报线程满时按队列规则丢弃 | 无权限分支 | NFR-PROBE-01 | 是 |
| TCOND-PROBE-12 | REQ-PROBE-10 | RULE-PROBE-10, BDD-PROBE-12 | 长事务被误判或状态不可收敛 | 超时节点为 UNKNOWN_END，迟到 END 后最新状态为 COMPLETED | 迟到 END 被幂等丢弃或重复成两条节点即失败 | 超时上限小于录制 maxAge，补齐窗口内可更新 | 无权限分支 | NFR-PROBE-04 | 是 |
| TCOND-PROBE-13 | REQ-PROBE-03 | RULE-PROBE-05, BDD-PROBE-14 | 并发导出让磁盘与 CPU 过载 | 每个采集实例内同时导出数不超过 1 | 同一实例出现两个同时导出即失败 | 第二个导出排队等待前一个结束；集群级上限不在本条件判定范围 | 无权限分支 | NFR-PROBE-02 | 是 |
| TCOND-PROBE-14 | REQ-PROBE-03 | RULE-PROBE-14, BDD-PROBE-15 | 事件先于对象到达导致证据不可取回 | 对象上传成功后才上报事件引用 | 事件引用未上传对象即失败 | 上传失败时按重试规则处理；校验和不符或超限丢弃证据包并计入丢失计数与缺口 | 无权限分支 | NFR-PROBE-02 | 是 |
| TCOND-PROBE-15 | REQ-PROBE-05 | RULE-PROBE-07, BDD-PROBE-16 | 部分成功重复或遗漏 | 成功项不重发，失败项仅按 eventId 重试，acceptedCount 与 rejectedEvents 之和等于本批事件数 | 成功项重发、失败项遗漏或计数不一致即失败 | 重试耗尽后按限额丢弃并计入丢失计数与缺口 | 无权限分支 | NFR-PROBE-04 | 是 |
| TCOND-PROBE-16 | REQ-PROBE-04 | RULE-PROBE-06, BDD-PROBE-17 | 队列全高优先级时阻塞业务或挤掉故障事件 | 新事件被拒绝并计入丢失计数与缺口，既有故障事件保留，业务线程不阻塞 | 故障事件被挤出、计数缺失或业务线程阻塞即失败 | 队列恢复容量后后续事件正常入队 | 无权限分支 | NFR-PROBE-03 | 是 |
| TCOND-PROBE-17 | REQ-PROBE-03 | RULE-PROBE-04, BDD-PROBE-18 | JFR 异常拖垮业务 | 业务请求成功率不低于注入前基线且无请求失败，JFR_UNAVAILABLE 计数可读出 | 业务失败或 JFR_UNAVAILABLE 未标注即失败 | 磁盘恢复可写后，后续触发可正常录制并计数 | 无权限分支 | NFR-PROBE-02 | 是 |
| TCOND-PROBE-18 | REQ-PROBE-05 | RULE-PROBE-07, RULE-PROBE-14, BDD-PROBE-19 | 鉴权失败处理不一致或凭据外泄 | 未认证返回 401、无权限返回 403，日志与事件中无凭据 | 状态码不符或凭据出现在日志与事件即失败 | 凭据有效时批次与证据包上传按正常路径处理 | 未认证与无权限两类状态分别核对 | NFR-PROBE-05 | 是 |
| TCOND-PROBE-19 | REQ-PROBE-05 | RULE-PROBE-07, BDD-PROBE-21 | 413 拆批重发丢失计数不一致 | 批次超过 5 MB 时按上限拆批后重发一次，拆批重发成功不计数 | 未拆批、自动重试或拆批重发成功仍计数即失败 | 拆批后仍超限的批次丢弃并计入丢失计数与缺口 | 无权限分支 | NFR-PROBE-04 | 是 |
| TCOND-PROBE-20 | REQ-PROBE-03 | RULE-PROBE-14, BDD-PROBE-22 | 校验和不符被当作可重试，导致重复上传或静默丢弃 | 校验和不符时丢弃该证据包并计入丢失计数与缺口，不重试、不自动重建 | 发生重试、重复上传、未计数，或仍上报引用该对象的证据事件即失败 | 校验通过的证据包上传与事件上报按正常路径处理 | 无权限分支 | NFR-PROBE-04 | 是 |
| TCOND-PROBE-21 | REQ-PROBE-03 | RULE-PROBE-14, BDD-PROBE-23 | 超限证据包反复重试挤占带宽或丢失计数缺失 | 单个证据包超过 200 MB 时丢弃并计入丢失计数与缺口，不重试、不重建 | 发生重试、重建后重传、未计数，或仍上报引用该对象的证据事件即失败 | 未超限证据包上传按正常路径处理 | 无权限分支 | NFR-PROBE-04 | 是 |

## A4. 约束、影响与待确认

#### <a id="spec-unit-requirement-nfr"></a>明细：unit:requirement.nfr
<!-- unit:requirement.nfr -->
| NFR ID | 需求ID | 类型 | 适用范围/负载 | 指标/标准 | 验证方式 | 责任人 |
|---|---|---|---|---|---|---|
| NFR-PROBE-01 | REQ-PROBE-01 | 性能 | 全部业务请求 | 业务线程只做内存登记；同负载开闭对比，业务 p99 耗时增幅不超过 5%（可调初值）且无网络调用 | 同负载开闭对比与线程栈抽样 | 监控工程维护方 |
| NFR-PROBE-02 | REQ-PROBE-03 | 容量 | JFR 录制与导出 | 磁盘占用不超过配置上限 2 GB（可调初值）；证据包大小受配置约束；每个采集实例内同时导出数不超过 1 | 磁盘水位与文件大小核对 | 监控工程维护方 |
| NFR-PROBE-03 | REQ-PROBE-04 | 稳定性 | 事件洪峰 | 队列容量初值 10000 条，满时按优先级丢弃且不阻塞业务线程 | 洪峰注入 | 监控工程维护方 |
| NFR-PROBE-04 | REQ-PROBE-05 | 连续性 | 接入侧不可用 | 断链 5 分钟内业务成功率不低于注入前同负载基线且无请求失败，恢复后补齐；超过缓冲上限的丢弃可核对 | 断开与恢复演练，基线与断链期间各 5 分钟、各不少于 1000 请求 | 监控工程维护方 |
| NFR-PROBE-05 | REQ-PROBE-07 | 安全 | 全部事件与证据包 | 参数与凭据不以明文进入事件、证据包或接入侧；敏感模式命中即拒绝上传；凭据不写入日志 | 敏感值扫描与字节抽样 | 监控工程维护方 |
| NFR-PROBE-06 | REQ-PROBE-05 | 可用性 | 接入侧或对象存储不可用 | 断链期间业务成功率不低于注入前同负载基线且无请求失败；恢复后 5 分钟内补传完成且记录数一致 | 断开与恢复演练，记录恢复完成时间与记录数 | 监控工程维护方 |
| NFR-PROBE-07 | REQ-PROBE-03 | 兼容性 | 目标 JDK 11 及以上与 JDK 8 | JDK 11 及以上启用 JFR；JDK 8 不启用 JFR 并标注 JFR_UNSUPPORTED，其余采集按配置继续；两类实例各以同负载、切换前后各 5 分钟且各不少于 1000 请求为测量窗口，业务成功率不低于切换前基线且无请求失败 | JDK 17 与 JDK 8 本地合成各一轮，每轮切换前后同负载各 5 分钟、各不少于 1000 请求，记录 JFR 启停与标注 | 监控工程维护方 |
| NFR-PROBE-08 | REQ-PROBE-01 | 审计 | 采集事件与开关变更留痕 | 审计字段（batchId、eventId、nodeId、instanceId、traceId、occurredAt、eventType、nodeStatus、exportId）保留期初值 30 天（初值可调；规格初值，客户确认未取得，见 Q-PROBE-11），可按 eventId 与 traceId 查询 | 留存到期核对与按字段抽样查询 | 监控工程维护方 |
| NFR-PROBE-09 | REQ-PROBE-05 | 限流 | 采集侧出站上报与上传 | 出站并发不超过接入侧并发上限 4；429 与 503 触发全局退避；队列满按 RULE-PROBE-06 丢弃，不阻塞业务线程 | 并发注入与断链演练，核对在途并发与退避行为 | 监控工程维护方 |

#### <a id="spec-unit-requirement-summary"></a>明细：unit:requirement.summary
<!-- unit:requirement.summary -->
| 差异ID | 需求ID | 目标引用 | 当前现状引用 | 目标版本标品能力 | 本地代码/元数据现状 | 差异结论 | 建议方式 | 依据ID | 依据匹配确认 | 差异确认 |
|---|---|---|---|---|---|---|---|---|---|---|
| GAP-PROBE-01 | REQ-PROBE-01 | OBJ-PROBE-01 | BASE-M1-PROBE-01 | 未取得目标版本资料，未知 | M0 无活跃表 | 需新增 | 新增定制 | SRC-M1-SPEC | 已确认 | 已确认 |
| GAP-PROBE-02 | REQ-PROBE-02 | OBJ-PROBE-02 | BASE-M1-PROBE-01 | 未取得目标版本资料，未知 | M0 无本地触发与基线 | 需新增 | 新增定制 | SRC-M1-SPEC | 已确认 | 已确认 |
| GAP-PROBE-03 | REQ-PROBE-03 | OBJ-PROBE-03 | BASE-M1-PROBE-01 | JFR 为 JDK 平台能力，非金蝶标品 | M0 无 JFR 管理与对象上传 | 需新增 | 新增定制 | SRC-M1-JFR | 已确认 | 已确认 |
| GAP-PROBE-04 | REQ-PROBE-04 | OBJ-PROBE-04 | BASE-M1-PROBE-01 | 未取得目标版本资料，未知 | M0 无事件流 | 需新增 | 新增定制 | SRC-M1-SPEC | 已确认 | 已确认 |
| GAP-PROBE-05 | REQ-PROBE-05 | OBJ-PROBE-05 | BASE-M1-PROBE-01 | 未取得目标版本资料，未知 | M0 仅验证 Trace 上报中断 | 需新增 | 新增定制 | SRC-M1-SPEC | 已确认 | 已确认 |
| GAP-PROBE-06 | REQ-PROBE-06 | OBJ-PROBE-06 | BASE-M1-PROBE-01 | SkyWalking 提供上下文传播 API | M0 未做证据关联 | 需新增 | 新增定制 | SRC-M1-SW | 已确认 | 已确认 |
| GAP-PROBE-07 | REQ-PROBE-07 | OBJ-PROBE-07 | BASE-M1-PROBE-01 | 未取得目标版本资料，未知 | M0 无脱敏逻辑 | 需新增 | 新增定制 | SRC-M1-SPEC | 已确认 | 已确认 |
| GAP-PROBE-08 | REQ-PROBE-08 | OBJ-PROBE-08 | BASE-M1-PROBE-01 | 未取得目标版本资料，未知 | M0 无开关 | 需新增 | 新增定制 | SRC-M1-SPEC | 已确认 | 已确认 |
| GAP-PROBE-09 | REQ-PROBE-09 | OBJ-PROBE-09 | BASE-M1-PROBE-01 | 未取得目标版本资料，未知 | M0 无上报线程 | 需新增 | 新增定制 | SRC-M1-SPEC | 已确认 | 已确认 |
| GAP-PROBE-10 | REQ-PROBE-10 | OBJ-PROBE-10 | BASE-M1-PROBE-01 | 未取得目标版本资料，未知 | M0 无节点状态收敛与更新语义 | 需新增 | 新增定制 | SRC-M1-SPEC | 已确认 | 已确认 |

> 目标版本标品能力未取得金蝶授权资料，列为“未知”；本地差异结论“需新增定制”已按 `CONFIRM-M1-09` 由项目方于 2026-11-24 确认，不代表金蝶标品已完成比对，也不得据此声明标品已支持或需二开。

#### <a id="spec-unit-requirement-clarifications"></a>明细：unit:requirement.clarifications
<!-- unit:requirement.clarifications -->
| 问题ID | 影响ID | 严重度 | 问题 | 答案 | 决策人 | 日期 | 状态 |
|---|---|---|---|---|---|---|---|
| Q-PROBE-01 | REQ-PROBE-03 | 高 | 目标 JDK 版本是否公开 jdk.jfr（JDK 11 起为标准 API） | 以 JDK 17 为主，少量 JDK 8；M1 JFR 采集范围限定 JDK 11 及以上，JDK 8 客户需另立替代方案 | 项目方 | 2026-11-24 | 已确认 |
| Q-PROBE-02 | REQ-PROBE-01 | 高 | 真实苍穹的请求入口、异步执行模型与插桩点 | 未取得授权资料；本轮 G1 仅覆盖本地 Docker 合成，进入 G2 前由项目方确认 | 项目方 | 未指定 | 待确认 |
| Q-PROBE-03 | REQ-PROBE-03 | 中 | 目标磁盘容量与导出并发上限 | 按初值确认：JFR maxSize 2 GB、每个采集实例内同时导出 1 | 项目方 | 2026-11-24 | 已确认 |
| Q-PROBE-04 | REQ-PROBE-05 | 高 | 接入侧与对象存储的认证方式（单向或双向、凭据来源） | 已由项目方确认（2026-11-24）：鉴权为 G2 设计输入，认证方式与凭据来源在 G2 设计评审前由项目方确认并关闭；G1 验收范围不含鉴权方式与凭据来源，本需求只约定未认证 401、无权限 403、凭据不写入日志与事件 | 项目方 | 2026-11-24 | 已确认（G2 设计输入，G2 设计评审前关闭） |
| Q-PROBE-05 | REQ-PROBE-03 | 中 | 跨 Agent 的 FREEZE_EVIDENCE 冻结命令是否属 M1 | 未确认里程碑归属；本轮不实现，进入 G2 前由项目方确认排除或纳入 | 项目方 | 未指定 | 待确认 |
| Q-PROBE-06 | REQ-PROBE-01 | 中 | 目标环境允许的本地写入目录与权限 | 未提供；进入 G2 前由项目方确认，磁盘不可写时按 RULE-PROBE-04 降级 | 项目方 | 未指定 | 待确认 |
| Q-PROBE-07 | REQ-PROBE-10 | 中 | 超时上限 10 分钟与长事务业务语义是否冲突 | 未提供，暂用 10 分钟初值；进入 G2 前由项目方确认或改为按操作配置 | 项目方 | 未指定 | 待确认 |
| Q-PROBE-08 | ERR-PROBE-01 | 中 | 错误码命名空间是否与苍穹统一编码 | 采用本系统自定命名空间，不占用苍穹应用编码前缀；如需统一编码另行确认 | 项目方 | 未指定 | 待确认 |
| Q-PROBE-09 | CTR-PROBE-01 | 中 | 缺口区间字段与接入侧的字段对齐 | 本 Unit 新增 gapRanges 并写入 CTR-PROBE-01 字段映射；对端 CTR-INGEST-01 字段表登记与接收方式由接入侧单元变更承接；未对齐前缺口区间仅在采集侧可读，接入侧是否接收与展示以 CTR-INGEST-01 字段登记为准；G2 前由监控工程维护方与接入侧书面确认 | 监控工程维护方 | 进入 G2 前 | 待确认 |
| Q-PROBE-10 | REQ-PROBE-01 | 高 | 目标苍穹版本/补丁、部署形态与 JVM 启动参数 | 未提供；本轮 G1 仅覆盖本地 Docker 合成，范围风险按 EVD-M1-G1-RISK-ACCEPT 接受（批准人项目方、日期 2026-11-24、责任人监控工程维护方、期限 G2 设计评审前、失效条件为目标环境事实变化或进入 G2 设计）；进入 G2 前由项目方确认 | 项目方 | 未指定 | 待确认 |
| Q-PROBE-11 | NFR-PROBE-08 | 中 | 采集侧审计留痕保留期 30 天是否有客户依据 | 规格初值，客户确认未取得；G1 按 30 天初值可调执行，进入 G2 前由项目方确认或按确认值调整 | 项目方 | 进入 G2 前 | 待确认 |

#### <a id="spec-unit-traceability-links"></a>明细：unit:traceability.links
<!-- unit:traceability.links -->
| 来源ID@文档版本 | 目标ID@文档版本 | 关系 | 状态 |
|---|---|---|---|
| SRC-M1-SPEC@v1 | REQ-PROBE-01@v0.1, OBJ-PROBE-01@v0.1, RULE-PROBE-01@v0.1, BDD-PROBE-01@v0.1, TCOND-PROBE-01@v0.1, REQ-PROBE-02@v0.1, OBJ-PROBE-02@v0.1, RULE-PROBE-02@v0.1, RULE-PROBE-13@v0.1, BDD-PROBE-02@v0.1, TCOND-PROBE-02@v0.1, REQ-PROBE-04@v0.1, OBJ-PROBE-04@v0.1, RULE-PROBE-06@v0.1, BDD-PROBE-05@v0.1, TCOND-PROBE-05@v0.1, REQ-PROBE-05@v0.1, OBJ-PROBE-05@v0.1, RULE-PROBE-07@v0.1, BDD-PROBE-06@v0.1, TCOND-PROBE-06@v0.1, REQ-PROBE-07@v0.1, OBJ-PROBE-07@v0.1, RULE-PROBE-09@v0.1, BDD-PROBE-09@v0.1, TCOND-PROBE-09@v0.1, REQ-PROBE-08@v0.1, OBJ-PROBE-08@v0.1, RULE-PROBE-11@v0.1, BDD-PROBE-10@v0.1, TCOND-PROBE-10@v0.1, REQ-PROBE-09@v0.1, OBJ-PROBE-09@v0.1, RULE-PROBE-12@v0.1, BDD-PROBE-11@v0.1, TCOND-PROBE-11@v0.1, REQ-PROBE-10@v0.1, OBJ-PROBE-10@v0.1, RULE-PROBE-10@v0.1, BDD-PROBE-12@v0.1, TCOND-PROBE-12@v0.1, BDD-PROBE-16@v0.1, BDD-PROBE-17@v0.1, BDD-PROBE-19@v0.1, BDD-PROBE-20@v0.1, BDD-PROBE-21@v0.1, TCOND-PROBE-15@v0.1, TCOND-PROBE-16@v0.1, TCOND-PROBE-18@v0.1, TCOND-PROBE-19@v0.1, BDD-PROBE-22@v0.1, BDD-PROBE-23@v0.1, TCOND-PROBE-20@v0.1, TCOND-PROBE-21@v0.1 | 派生 | 候选 |
| SRC-M1-JFR@v1 | REQ-PROBE-03@v0.1, OBJ-PROBE-03@v0.1, RULE-PROBE-04@v0.1, RULE-PROBE-14@v0.1, BDD-PROBE-03@v0.1, TCOND-PROBE-03@v0.1, RULE-PROBE-03@v0.1, RULE-PROBE-05@v0.1, BDD-PROBE-04@v0.1, BDD-PROBE-14@v0.1, TCOND-PROBE-04@v0.1, TCOND-PROBE-13@v0.1, BDD-PROBE-15@v0.1, TCOND-PROBE-14@v0.1, BDD-PROBE-18@v0.1, TCOND-PROBE-17@v0.1 | 派生 | 候选 |
| SRC-M1-SW@v1 | REQ-PROBE-06@v0.1, OBJ-PROBE-06@v0.1, RULE-PROBE-08@v0.1, BDD-PROBE-07@v0.1, BDD-PROBE-08@v0.1, BDD-PROBE-13@v0.1, TCOND-PROBE-07@v0.1, TCOND-PROBE-08@v0.1 | 派生 | 候选 |

<!-- unit:changeHistory -->
| CHG ID | Run ID | 版本级别 | 前版本 | 当前版本 | 时间 | 目标分区 | 原因 | 回滚影响 | 用户确认 |
|---|---|---|---|---|---|---|---|---|---|
| CHG-M1-PROBE-REQ | RUN-M1-REQ-20261124 | MINOR | N/A | 0.1.0 | 2026-11-24 | 全部分区 | 形成 M1 采集侧需求候选，并按独立质检修正契约断链、状态语义与脱敏口径 | 文档候选，无实现可回滚 | 未确认 |
| CHG-M1-PROBE-CONFIRM | RUN-M1-CONFIRM-20261124 | MINOR | 0.1.0 | 0.2.0 | 2026-11-24 | unit:requirement.objectives、unit:scenario.bdd、unit:requirement.summary、unit:requirement.clarifications | 按项目方 M1 业务确认清单 18 项答复回填确认字段，并把 JFR 采集范围限定为 JDK 11 及以上 | 候选文档，可回到 0.1.0 候选 | 已确认 |
| CHG-M1-PROBE-QA2 | RUN-M1-QA2-20261124 | PATCH | 0.2.0 | 0.2.1 | 2026-11-24 | 全部分区 | 按独立质检结论 RUN-M1-QA2-PROBE-20261124 加固：限定 G1 为本地合成、统一跨系统时序、补充队列边界、覆盖与缺口口径、并发作用域、PARTIAL 与磁盘异常、JDK 8 兼容、鉴权可验收行为、限流与追溯一致性 | 候选文档，可回到 0.2.0 候选 | 文档内部一致性修订，未变更已确认业务结论；业务范围变更以项目方书面确认为准 |
| CHG-M1-PROBE-QA3 | RUN-M1-QA3-REWORK-20261124 | PATCH | 0.2.1 | 0.2.2 | 2026-11-24 | 全部分区 | 按第二轮独立需求质检 findings 加固候选（口径裁决 `CONFIRM-M1-19～21` 与风险接受 `EVD-M1-G1-RISK-ACCEPT`），并重新封存 G1 评审输入 | 候选文档，可回到 0.2.1 候选 | 项目方书面裁决 `CONFIRM-M1-19～21` |
| CHG-M1-PROBE-QA4 | RUN-M1-QA4-REWORK-20261124 | PATCH | 0.2.2 | 0.2.3 | 2026-11-24 | unit:scenario.bdd、unit:contract.errors、unit:contract.catalog、unit:requirement.nfr、unit:requirement.clarifications、unit:changeHistory | 按第三轮独立质检：项目方确认 `BDD-PROBE-16..21`（`CONFIRM-M1-22`）；`ERR-PROBE-07` 单个证据包超 200 MB 统一为丢弃并计数（`CONFIRM-M1-23`）；采集侧审计保留 30 天标注为规格初值并登记 `Q-PROBE-11`；`Q-PROBE-09` 期限统一为 G2 前 | 候选文档，可回到 0.2.2 候选 | 项目方 2026-11-24 答复（确认 6 个验收场景；200 MB 超限处置取丢弃并计数） |
| CHG-M1-PROBE-QA5 | RUN-M1-QA5-REWORK-20261124 | PATCH | 0.2.3 | 0.2.4 | 2026-11-24 | unit:contract.errors、unit:contract.catalog、unit:requirement.rules、unit:scenario.bdd、unit:verification.conditions、unit:requirement.clarifications、unit:traceability.links、unit:changeHistory | 按第四轮独立质检 MAJOR `R4-01`：项目方裁决 `ERR-PROBE-06` 校验和不符取丢弃并计数（`CONFIRM-M1-24`），统一错误表、接口目录、规则与说明；补 `BDD-PROBE-22/23` 与 `TCOND-PROBE-20/21` 覆盖 `ERR-PROBE-06/07`；`Q-PROBE-11` 日期统一为进入 G2 前 | 候选文档，可回到 0.2.3 候选 | 项目方 2026-11-24 答复（`ERR-PROBE-06` 取丢弃并计数，并授权另起检查 Run） |

## A6. 按需分区片段

### A6.1. 字段、数据与状态

#### <a id="spec-unit-requirement-data"></a>明细：unit:requirement.data
<!-- unit:requirement.data -->
| 字段ID | 需求ID | 变更类型 | 业务对象/实体引用 | 位置 | 中文名称 | 业务含义 | 业务类型/精度 | 值域/长度 | 是否必填 | 默认值 | 是否可见 | 是否可编辑 | 编辑时点 | 来源/基础资料过滤 | 数据范围/权限 | 是否参与计算 | 是否参与流程判断 | 下游影响 | 持久化/历史要求 | Evidence ID |
|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|
| FLD-PROBE-01 | REQ-PROBE-05 | 新增 | 证据事件 | 事件头 | 事件幂等键 | 唯一标识一条事件用于传输去重 | 字符串 UUID | 36 字符 | 是 | 无 | 是 | 否 | 生成时 | 无 | 实例范围 | 否 | 是 | 接入侧去重 | 本地缓冲与接入侧同键 | SRC-M1-SPEC |
| FLD-PROBE-02 | REQ-PROBE-06 | 新增 | 证据事件 | 事件头 | 链路标识 | 关联标准 Trace | 字符串 | 32 至 64 字符，或哨兵值 TRACE_MISSING | 否 | TRACE_MISSING | 是 | 否 | 生成时 | SkyWalking 上下文 | 实例范围 | 否 | 是 | 证据检索 | 不持久化敏感信息 | SRC-M1-SW |
| FLD-PROBE-03 | REQ-PROBE-06 | 新增 | 证据事件 | 事件头 | 片段标识 | 关联 Span | 字符串 | 16 至 32 字符，或哨兵值 TRACE_MISSING | 否 | TRACE_MISSING | 是 | 否 | 生成时 | SkyWalking 上下文 | 实例范围 | 否 | 是 | 证据检索 | 同链路标识 | SRC-M1-SW |
| FLD-PROBE-04 | REQ-PROBE-01 | 新增 | 证据事件 | 事件头 | 实例标识 | 标识采集实例 | 字符串 | 64 字符 | 是 | 无 | 是 | 否 | 启动时 | 配置 | 实例范围 | 否 | 是 | 接入侧分组 | 持久化 | SRC-M1-SPEC |
| FLD-PROBE-05 | REQ-PROBE-01 | 新增 | 证据事件 | 事件头 | 事件类型 | 区分入口、方法、SQL、触发、导出与状态收敛 | 枚举 | 入口、方法、SQL、触发、导出、状态收敛 | 是 | 无 | 是 | 否 | 生成时 | 无 | 实例范围 | 否 | 是 | 证据分类与优先级 | 持久化 | SRC-M1-SPEC |
| FLD-PROBE-06 | REQ-PROBE-10 | 新增 | 活跃执行节点 | 节点状态 | 节点状态 | 标识进行中或终态 | 枚举 | RUNNING、COMPLETED、UNKNOWN_END | 是 | RUNNING | 是 | 否 | 状态迁移时 | 无 | 实例范围 | 否 | 是 | 证据状态 | 终态保留，更新行追加 | SRC-M1-SPEC |
| FLD-PROBE-07 | REQ-PROBE-01 | 新增 | 活跃执行节点 | 时间 | 开始时间 | 节点开始时刻 | 时间戳 | 毫秒 | 是 | 无 | 是 | 否 | 生成时 | 无 | 实例范围 | 是 | 是 | 耗时计算 | 持久化 | SRC-M1-SPEC |
| FLD-PROBE-08 | REQ-PROBE-02 | 新增 | 活跃执行节点 | 时间 | 已耗时 | 距开始的毫秒数 | 整数 | 0 至 2^53 | 否 | 0 | 是 | 否 | 扫描时 | 无 | 实例范围 | 是 | 是 | 触发判定 | 不持久化 | SRC-M1-SPEC |
| FLD-PROBE-09 | REQ-PROBE-07 | 新增 | 证据事件 | SQL 节点 | SQL 模板 | 不含参数值的 SQL 语句 | 字符串 | 2048 字符 | 否 | 无 | 是 | 否 | 生成时 | SQL 探针 | 实例范围 | 否 | 否 | 证据展示 | 持久化 | SRC-M1-SPEC |
| FLD-PROBE-10 | REQ-PROBE-04 | 新增 | 证据事件 | 批次 | 丢失计数 | 累计丢弃事件数 | 整数 | 0 至 2^53 | 否 | 0 | 是 | 否 | 丢弃时 | 无 | 实例范围 | 是 | 否 | 缺口呈现 | 持久化 | SRC-M1-SPEC |
| FLD-PROBE-11 | REQ-PROBE-04 | 新增 | 证据事件 | 批次 | 覆盖区间 | 已成功采集事件的最小与最大发生时间 | 时间区间 | ISO 8601 | 否 | 无 | 是 | 否 | 上报时 | 无 | 实例范围 | 否 | 否 | 缺口呈现 | 持久化 | SRC-M1-SPEC |
| FLD-PROBE-12 | REQ-PROBE-05 | 新增 | 证据批次 | 批次头 | 批次标识 | 标识一次上报，用于幂等短路 | 字符串 UUID | 36 字符 | 是 | 无 | 是 | 否 | 每次上报时 | 无 | 实例范围 | 否 | 是 | 接入侧批次判重 | 持久化 | SRC-M1-SPEC |
| FLD-PROBE-13 | REQ-PROBE-10 | 新增 | 证据事件 | 事件头 | 节点键 | 标识同一活跃节点，供接入侧更新状态 | 字符串 | 128 字符 | 是 | 无 | 是 | 否 | 节点登记时 | 实例、入口标识、节点类型与开始时刻 | 实例范围 | 否 | 是 | 接入侧按节点键更新 | 持久化 | SRC-M1-SPEC |
| FLD-PROBE-14 | REQ-PROBE-01 | 新增 | 证据事件 | 事件头 | 事件发生时间 | 事件在采集侧的发生时刻 | 时间戳 | 毫秒 | 是 | 无 | 是 | 否 | 生成时 | 无 | 实例范围 | 是 | 是 | 时间窗检索与状态比较 | 持久化 | SRC-M1-SPEC |
| FLD-PROBE-15 | REQ-PROBE-03 | 新增 | 证据事件 | 对象引用 | 对象键 | 定位已上传的证据包 | 字符串 | 512 字符 | 否 | 无 | 是 | 否 | 上传成功后 | 对象存储 | 实例范围 | 否 | 是 | 证据包取回 | 持久化 | SRC-M1-SPEC |
| FLD-PROBE-16 | REQ-PROBE-07 | 新增 | 证据事件 | 对象引用 | 对象校验和 | 校验证据包完整性 | 字符串 | 64 字符 | 否 | 无 | 是 | 否 | 上传成功后 | 上传前计算 | 实例范围 | 是 | 否 | 完整性校验 | 持久化 | SRC-M1-SPEC |
| FLD-PROBE-17 | REQ-PROBE-03 | 新增 | 证据元数据 | 证据包 | 导出包标识 | 标识一次触发对应的证据包 | 字符串 | 36 字符 | 是 | 无 | 是 | 否 | 触发时 | 无 | 实例范围 | 否 | 是 | 两次导出的归并 | 持久化 | SRC-M1-SPEC |
| FLD-PROBE-18 | REQ-PROBE-04 | 新增 | 证据批次 | 批次头 | 缺口区间 | 丢失事件发生时间的最小与最大区间集合 | 时间区间数组 | ISO 8601 | 否 | 空 | 是 | 否 | 丢弃时 | 无 | 实例范围 | 否 | 否 | 缺口呈现 | 持久化 | SRC-M1-SPEC |

#### <a id="spec-unit-requirement-coding"></a>明细：unit:requirement.coding
<!-- unit:requirement.coding -->
| 编码规则ID | 需求ID | 对象/字段引用 | 变更类型 | 生成时机 | 格式/前缀 | 流水与重置规则 | 是否允许手工修改 | 业务说明 | 已核验 | Evidence ID |
|---|---|---|---|---|---|---|---|---|---|---|
| COD-PROBE-01 | REQ-PROBE-05 | FLD-PROBE-01 | 新增 | 事件生成时 | UUID v4 | 无流水，不重置 | 否 | 保证补传幂等 | 是 | SRC-M1-SPEC |
| COD-PROBE-02 | REQ-PROBE-05 | FLD-PROBE-12 | 新增 | 每次上报前 | UUID v4，36 字符 | 无流水，不重置 | 否 | 标识一次上报 | 是 | SRC-M1-SPEC |
| COD-PROBE-03 | REQ-PROBE-03 | FLD-PROBE-17 | 新增 | 触发时 | UUID v4，36 字符 | 无流水，不重置；同一证据包两次导出共用一个标识 | 否 | 归并触发前后两次导出 | 是 | SRC-M1-SPEC |
| COD-PROBE-04 | REQ-PROBE-03 | FLD-PROBE-15 | 新增 | 对象上传时 | 实例标识、日期与导出包标识拼接 | 按实例每日分目录，不重置 | 否 | 便于对象定位与按前缀清理 | 是 | SRC-M1-SPEC |

#### <a id="spec-unit-requirement-field-rules"></a>明细：unit:requirement.field-rules
<!-- unit:requirement.field-rules -->
| 字段规则ID | 需求ID | 字段引用 | 规则类别 | 触发时机 | 条件 | 规则说明 | 阻断/提示 | 可观察结果 | Evidence ID |
|---|---|---|---|---|---|---|---|---|---|
| FRULE-PROBE-01 | REQ-PROBE-07 | FLD-PROBE-09 | 脱敏 | 事件写入前 | 含参数或字面量 | 只保留 SQL 模板，参数不进入事件 | 阻断该字段写入 | 事件无参数明文 | SRC-M1-SPEC |
| FRULE-PROBE-02 | REQ-PROBE-06 | FLD-PROBE-02 | 默认值 | 上下文不可用 | 快照获取失败 | 写入 TRACE_MISSING | 无 | 字段值为 TRACE_MISSING | SRC-M1-SW |
| FRULE-PROBE-03 | REQ-PROBE-04 | FLD-PROBE-10 | 累计 | 任意丢弃路径 | 队列已满、重试耗尽或不可重试 | 计数单调递增，不重置；丢失事件记入缺口区间，不并入覆盖区间 | 无 | 计数与缺口区间可读出，覆盖区间不含丢失时段 | SRC-M1-SPEC |
| FRULE-PROBE-04 | REQ-PROBE-10 | FLD-PROBE-06 | 状态推进 | 收到 END 记录 | 节点为 UNKNOWN_END | 写入 COMPLETED 更新行，保留历史行 | 无 | 最新状态为 COMPLETED | SRC-M1-SPEC |
| FRULE-PROBE-05 | REQ-PROBE-07 | FLD-PROBE-15 | 阻断写入 | 证据包上传前 | 命中敏感模式 | 拒绝上传并计数 | 阻断上传 | 证据包未进入对象存储 | SRC-M1-SPEC |

#### <a id="spec-unit-requirement-field-linkages"></a>明细：unit:requirement.field-linkages
<!-- unit:requirement.field-linkages -->
| 联动规则ID | 需求ID | 触发字段引用 | 触发条件 | 影响字段引用 | 联动行为 | 失败/循环保护要求 | 可观察结果 | Evidence ID |
|---|---|---|---|---|---|---|---|---|
| LINK-PROBE-01 | REQ-PROBE-10 | FLD-PROBE-06 | 状态转 UNKNOWN_END | FLD-PROBE-08 | 停止耗时累加并保留终态标记 | 迟到 END 追加更新行，不改写历史行 | 状态与耗时可核对 | SRC-M1-SPEC |
| LINK-PROBE-02 | REQ-PROBE-04 | FLD-PROBE-10 | 计数递增 | FLD-PROBE-18 | 同批次把丢失事件发生时间追加到缺口区间；覆盖区间只由成功采集事件更新 | 覆盖区间不为丢失事件扩大，缺口区间只追加不删除 | 计数与缺口区间一致，覆盖区间不含丢失时段 | SRC-M1-SPEC |
| LINK-PROBE-03 | REQ-PROBE-03 | FLD-PROBE-17 | 证据包生成 | FLD-PROBE-15 | 两次导出归并为一个证据包后上传，取得对象键与校验和 | 上传失败不生成新证据包，按重试规则处理 | 对象键与校验和可核对 | SRC-M1-SPEC |

#### <a id="spec-unit-requirement-state-operations"></a>明细：unit:requirement.state-operations
<!-- unit:requirement.state-operations -->
| 状态规则ID | 需求ID | 当前状态 | 操作 | 允许角色 | 前置条件 | 目标状态 | 禁止/异常结果 | 审计要求 | Evidence ID |
|---|---|---|---|---|---|---|---|---|---|
| ST-PROBE-01 | REQ-PROBE-01 | 无 | 方法进入 | 系统 | 扩展启用 | RUNNING | 扩展关闭时不登记 | 事件留痕 | SRC-M1-SPEC |
| ST-PROBE-02 | REQ-PROBE-01 | RUNNING | 请求完成 | 系统 | 有 END 记录 | COMPLETED | 无 END 不得直接置 COMPLETED | 事件留痕 | SRC-M1-SPEC |
| ST-PROBE-03 | REQ-PROBE-10 | RUNNING | 耗时超过超时上限 10 分钟仍无 END | 系统 | 无 END 记录且超时上限小于录制 maxAge | UNKNOWN_END | 未到超时上限不得置 UNKNOWN_END | 事件留痕 | SRC-M1-SPEC |
| ST-PROBE-04 | REQ-PROBE-10 | UNKNOWN_END | 迟到 END 到达 | 系统 | END 记录时间晚于超时判定 | COMPLETED | 不得改写既有 UNKNOWN_END 历史行 | 事件留痕 | SRC-M1-SPEC |
| ST-PROBE-05 | REQ-PROBE-08 | 采集中 | 关闭开关 | 监控工程维护方 | 配置有效 | 已关闭 | 存在进行中导出时先中断并标注缺口，不因导出拒绝关闭 | 开关变更留痕 | SRC-M1-SPEC |
| ST-PROBE-06 | REQ-PROBE-08 | 已关闭 | 开启开关 | 监控工程维护方 | 配置有效 | 采集中 | 配置无效时保持关闭 | 开关变更留痕 | SRC-M1-SPEC |

#### <a id="spec-unit-domain-metadata"></a>明细：unit:domain.metadata
<!-- unit:domain.metadata -->
| Design ID | 变更类型 | 实体ID | 位置 | 元数据标识 | 名称 | 表单/字段编码 | 类型 | 必填 | 默认值 | 权限 | 已核验 | Evidence ID |
|---|---|---|---|---|---|---|---|---|---|---|---|---|
| N/A | 不适用 | N/A | N/A | N/A | 无平台元数据变更：采集侧只读运行，不新增单据或字段 | N/A | N/A | 否 | N/A | N/A | 是 | SRC-M1-SPEC |

### A6.3. 系统交互与接口

#### <a id="spec-unit-contract-catalog"></a>明细：unit:contract.catalog
<!-- unit:contract.catalog -->
| Contract ID | 需求ID | Design ID | 类型 | 接口名称 | 接口用途 | 调用方向 | 对接方式 | 数据流向 | 调用方 | 提供方 | 版本/兼容策略 | 认证与授权依据 | 幂等控制 | 异常处理方案 | 超时/重试/限流 | 审计/关联ID | Evidence ID |
|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|
| CTR-PROBE-01 | REQ-PROBE-05 | N/A | HTTP | 证据批次上报 | 把证据元数据与对象引用异步送到接入侧 | 出站，采集侧调用接入侧 | HTTPS 与 JSON 批次 | 采集侧到接入侧单向 | PDA-PROBE | PDA-INGEST | v1，新增字段向后兼容 | 已由项目方确认（2026-11-24）：鉴权为 G2 设计输入，Q-PROBE-04 在 G2 设计评审前关闭；G1 只验收未认证 401、无权限 403、凭据不写入日志与事件 | 批次内 eventId 幂等，重复键短路 | 失败退避重试；413 按 5 MB 上限拆批后重发一次，仍超限丢弃并计数 | 连接超时 5 秒、读取超时 45 秒（大于对端单批处理上限 30 秒，见 CTR-INGEST-01），可重试错误最多 3 次，批次限 5 MB；出站并发不超过接入侧并发上限 4，429 与 503 触发全局退避；队列满按 RULE-PROBE-06 丢弃 | eventId 与 batchId | SRC-M1-SPEC |
| CTR-PROBE-02 | REQ-PROBE-03 | N/A | HTTP | 证据包上传 | 上传脱敏后的 JFR 证据包到接入侧，由接入侧写入对象存储并返回对象键 | 出站，采集侧调用接入侧 | HTTPS 二进制流 | 采集侧到接入侧单向 | PDA-PROBE | PDA-INGEST | v1，对象键与校验和稳定 | 与 CTR-PROBE-01 同一凭据；未认证 401、无权限 403、凭据不写入日志与事件；鉴权已由项目方确认（2026-11-24）为 G2 设计输入，Q-PROBE-04 在 G2 设计评审前关闭 | 对象键由 exportId 决定，重复上传按校验和覆盖判断 | 失败按 RULE-PROBE-07 重试；校验和不符（400）与超限（413）丢弃证据包并计入丢失计数与缺口，不重试；无权限返回 403 并停止上传 | 连接超时 5 秒、读取超时 60 秒，可重试错误最多 3 次，单个证据包上限 200 MB；出站并发受 NFR-PROBE-09 约束 | exportId 与对象键 | SRC-M1-SPEC |

#### <a id="spec-unit-contract-operations"></a>明细：unit:contract.operations
<!-- unit:contract.operations -->
| Contract ID | Operation ID | 类型 | 方法/事件 | 路径/主题 | 操作语义 | 请求模型引用 | 响应模型引用 | 错误模型引用 | 成功条件 | 重复/部分成功结果 | Evidence ID |
|---|---|---|---|---|---|---|---|---|---|---|---|
| CTR-PROBE-01 | OP-PROBE-01 | HTTP | POST | /evidence/batches | 提交一批证据事件与对象引用 | MOD-PROBE-REQ | MOD-PROBE-RESP | contract.errors | 批次校验通过并落库 | 重复 eventId 返回成功且不新增 | SRC-M1-SPEC |
| CTR-PROBE-02 | OP-PROBE-02 | HTTP | PUT | /evidence/objects/{objectKey} | 上传证据包对象 | MOD-PROBE-OBJ | MOD-PROBE-RESP | contract.errors | 对象写入且校验和一致 | 同键同校验和返回成功不重复写入 | SRC-M1-SPEC |

#### <a id="spec-unit-contract-fields"></a>明细：unit:contract.fields
<!-- unit:contract.fields -->
| Contract ID | 模型ID | 方向 | 对端字段/路径 | 对端字段含义 | 本地业务对象 | 本地字段引用 | 类型/格式 | 必填/默认值 | 枚举/范围/长度 | 转换/映射规则 | 空值/异常处理 | 敏感/脱敏 | 版本兼容影响 | Evidence ID |
|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|
| CTR-PROBE-01 | MOD-PROBE-REQ | 出站 | batchId | 批次标识 | 证据批次 | FLD-PROBE-12 | 字符串 | 必填 | 36 字符 | 原样传递 | 缺失则拒绝发送 | 否 | 无 | SRC-M1-SPEC |
| CTR-PROBE-01 | MOD-PROBE-REQ | 出站 | instanceId | 实例标识 | 证据批次 | FLD-PROBE-04 | 字符串 | 必填 | 64 字符 | 原样传递 | 缺失则拒绝发送 | 否 | 无 | SRC-M1-SPEC |
| CTR-PROBE-01 | MOD-PROBE-REQ | 出站 | events[].eventId | 事件幂等键 | 证据事件 | FLD-PROBE-01 | 字符串 | 必填 | UUID | 原样传递 | 缺失则拒绝发送 | 否 | 无 | SRC-M1-SPEC |
| CTR-PROBE-01 | MOD-PROBE-REQ | 出站 | events[].nodeId | 节点键 | 活跃执行节点 | FLD-PROBE-13 | 字符串 | 必填 | 128 字符 | 原样传递 | 缺失则拒绝发送 | 否 | 无 | SRC-M1-SPEC |
| CTR-PROBE-01 | MOD-PROBE-REQ | 出站 | events[].traceId | 链路标识 | 证据事件 | FLD-PROBE-02 | 字符串 | 可空 | 32 至 64 字符或 TRACE_MISSING | 原样传递 | 空值写 TRACE_MISSING | 否 | 无 | SRC-M1-SW |
| CTR-PROBE-01 | MOD-PROBE-REQ | 出站 | events[].eventType | 事件类型 | 证据事件 | FLD-PROBE-05 | 枚举 | 必填 | 入口、方法、SQL、触发、导出、状态收敛 | 原样传递 | 缺失则拒绝发送 | 否 | 新增枚举值需兼容 | SRC-M1-SPEC |
| CTR-PROBE-01 | MOD-PROBE-REQ | 出站 | events[].occurredAt | 事件发生时间 | 证据事件 | FLD-PROBE-14 | 时间戳 | 必填 | 毫秒 | 原样传递 | 缺失则拒绝发送 | 否 | 无 | SRC-M1-SPEC |
| CTR-PROBE-01 | MOD-PROBE-REQ | 出站 | events[].status | 节点状态 | 节点状态 | FLD-PROBE-06 | 枚举 | 必填 | RUNNING、COMPLETED、UNKNOWN_END | 原样传递 | 缺失则拒绝发送 | 否 | 新增枚举值需兼容 | SRC-M1-SPEC |
| CTR-PROBE-01 | MOD-PROBE-REQ | 出站 | events[].payloadRef | 对象存储键 | 证据事件 | FLD-PROBE-15 | 字符串 | 可空 | 512 字符 | 原样传递，先上传后引用 | 空值省略 | 否 | 无 | SRC-M1-SPEC |
| CTR-PROBE-01 | MOD-PROBE-REQ | 出站 | events[].checksum | 对象校验和 | 证据事件 | FLD-PROBE-16 | 字符串 | 可空 | 64 字符 | 原样传递 | 空值省略 | 否 | 无 | SRC-M1-SPEC |
| CTR-PROBE-01 | MOD-PROBE-REQ | 出站 | events[].sqlTemplate | SQL 模板 | SQL 节点 | FLD-PROBE-09 | 字符串 | 可空 | 2048 字符 | 脱敏后传递 | 空值省略 | 是 | 无 | SRC-M1-SPEC |
| CTR-PROBE-01 | MOD-PROBE-REQ | 出站 | exportId | 导出包标识 | 证据元数据 | FLD-PROBE-17 | 字符串 | 可空 | 36 字符 | 原样传递 | 空值省略 | 否 | 无 | SRC-M1-SPEC |
| CTR-PROBE-01 | MOD-PROBE-REQ | 出站 | lostCount | 丢失计数 | 证据批次 | FLD-PROBE-10 | 整数 | 可空 | 非负 | 原样传递 | 空值写 0 | 否 | 无 | SRC-M1-SPEC |
| CTR-PROBE-01 | MOD-PROBE-REQ | 出站 | coverageRange | 覆盖区间 | 证据批次 | FLD-PROBE-11 | 时间区间 | 可空 | ISO 8601 | 原样传递，只含成功采集事件的最小与最大发生时间 | 空值省略 | 否 | 无 | SRC-M1-SPEC |
| CTR-PROBE-01 | MOD-PROBE-REQ | 出站 | gapRanges | 缺口区间 | 证据批次 | FLD-PROBE-18 | 时间区间数组 | 可空 | ISO 8601 | 原样传递，只含丢失事件发生时段 | 空值省略；本 Unit 新增字段，CTR-INGEST-01 字段表登记与接收方式由接入侧单元变更承接，未对齐前接入侧不接收、不展示（Q-PROBE-09） | 否 | 新增字段；对齐前缺口区间仅在采集侧可读 | SRC-M1-SPEC |
| CTR-PROBE-01 | MOD-PROBE-RESP | 入站 | batchId | 批次标识 | 证据批次 | FLD-PROBE-12 | 字符串 | 必填 | 36 字符 | 原样回显 | 缺失视为响应非法并重试 | 否 | 无 | SRC-M1-SPEC |
| CTR-PROBE-01 | MOD-PROBE-RESP | 入站 | batchStatus | 批次状态 | 证据批次 | FLD-PROBE-12 | 枚举 | 必填 | RECEIVED、PERSISTED、PARTIAL、REJECTED | 原样记录 | 缺失视为响应非法并重试 | 否 | 新增枚举值需兼容 | SRC-M1-SPEC |
| CTR-PROBE-01 | MOD-PROBE-RESP | 入站 | acceptedCount | 已接收事件数 | 证据批次 | FLD-PROBE-10 | 整数 | 必填 | 非负 | 用于核对补传结果 | 缺失视为响应非法并重试 | 否 | 无 | SRC-M1-SPEC |
| CTR-PROBE-01 | MOD-PROBE-RESP | 入站 | rejectedEvents[] | 失败事件列表 | 证据事件 | FLD-PROBE-01 | 数组 | 可空 | 含 eventId 与原因 | PARTIAL 时用于定位失败项 | 空数组表示无失败项 | 否 | 新增字段向后兼容 | SRC-M1-SPEC |
| CTR-PROBE-02 | MOD-PROBE-OBJ | 出站 | objectKey | 对象键 | 证据包 | FLD-PROBE-15 | 字符串 | 必填 | 512 字符 | 路径参数原样传递 | 缺失则拒绝上传 | 否 | 无 | SRC-M1-SPEC |
| CTR-PROBE-02 | MOD-PROBE-OBJ | 出站 | checksum | 对象校验和 | 证据包 | FLD-PROBE-16 | 字符串 | 必填 | 64 字符 | 原样传递 | 缺失则拒绝上传 | 否 | 无 | SRC-M1-SPEC |
| CTR-PROBE-02 | MOD-PROBE-OBJ | 出站 | contentLength | 对象字节数 | 证据包 | FLD-PROBE-16 | 整数 | 必填 | 0 至 209715200 | 用于限额判断 | 超过上限拒绝上传 | 否 | 无 | SRC-M1-SPEC |

#### <a id="spec-unit-contract-errors"></a>明细：unit:contract.errors
<!-- unit:contract.errors -->
| Contract ID | Operation ID | Error ID | HTTP/协议状态 | 业务错误码 | 触发条件 | 用户提示 | 可重试 | 调用方处理 | 日志/关联ID | Evidence ID |
|---|---|---|---|---|---|---|---|---|---|---|
| CTR-PROBE-01 | OP-PROBE-01 | ERR-PROBE-01 | 400 | BAD_BATCH | 批次缺少必填字段或枚举非法 | 批次校验失败 | 否 | 丢弃该批次并计数 | batchId | SRC-M1-SPEC |
| CTR-PROBE-01 | OP-PROBE-01 | ERR-PROBE-02 | 401 | UNAUTHENTICATED | 凭据缺失或无效 | 未认证 | 否 | 停止上报并按限额丢弃，计数 | batchId | SRC-M1-SPEC |
| CTR-PROBE-01 | OP-PROBE-01 | ERR-PROBE-03 | 413 | BATCH_TOO_LARGE | 批次超过 5 MB | 批次过大 | 否（不自动重试；按 5 MB 上限拆批后重发一次） | 按 5 MB 上限拆批后重发一次，拆批重发成功不计数；拆批后仍超限则丢弃并计入丢失计数与缺口 | batchId | SRC-M1-SPEC |
| CTR-PROBE-01 | OP-PROBE-01 | ERR-PROBE-04 | 429 | OVERLOAD | 接入侧并发或体积超限 | 过载，稍后重试 | 是 | 退避后重发 | batchId | SRC-M1-SPEC |
| CTR-PROBE-01 | OP-PROBE-01 | ERR-PROBE-05 | 503 | STORAGE_UNAVAILABLE | 存储不可用 | 接入侧暂不可用 | 是 | 本地保留并按退避重试 | batchId | SRC-M1-SPEC |
| CTR-PROBE-02 | OP-PROBE-02 | ERR-PROBE-06 | 400 | CHECKSUM_MISMATCH | 上传校验和与对象不一致 | 对象校验失败 | 否 | 丢弃该证据包并计入丢失计数与缺口，不重试、不自动重建后重传（`CONFIRM-M1-24`） | objectKey | SRC-M1-SPEC |
| CTR-PROBE-02 | OP-PROBE-02 | ERR-PROBE-07 | 413 | OBJECT_TOO_LARGE | 单个证据包超过 200 MB | 证据包过大 | 否 | 丢弃并计数 | objectKey | SRC-M1-SPEC |
| CTR-PROBE-02 | OP-PROBE-02 | ERR-PROBE-08 | 401 | UNAUTHENTICATED | 凭据缺失或无效 | 未认证 | 否 | 停止上传并计数 | objectKey | SRC-M1-SPEC |
| CTR-PROBE-02 | OP-PROBE-02 | ERR-PROBE-09 | 429 | OVERLOAD | 对象存储限额触发 | 过载，稍后重试 | 是 | 退避后重传 | objectKey | SRC-M1-SPEC |
| CTR-PROBE-01 | OP-PROBE-01 | ERR-PROBE-10 | 403 | FORBIDDEN | 凭据有效但无上报权限 | 无权限 | 否 | 停止上报并计数 | batchId | SRC-M1-SPEC |
| CTR-PROBE-02 | OP-PROBE-02 | ERR-PROBE-11 | 403 | FORBIDDEN | 凭据有效但无上传权限 | 无权限 | 否 | 停止上传并计数 | objectKey | SRC-M1-SPEC |

> 错误码采用本系统自定命名空间（`PROBE`），不占用苍穹应用编码前缀；若项目方要求与苍穹统一编码，需另行确认（`Q-PROBE-08`）。

#### <a id="spec-unit-requirement-sequence-diagram"></a>明细：unit:requirement.sequence-diagram
<!-- unit:requirement.sequence-diagram -->

```mermaid
sequenceDiagram
    participant B as 业务线程
    participant C as 采集与扫描线程
    participant E as 导出与上传线程
    participant N as 上报线程
    participant I as 接入侧（PDA-INGEST）
    participant S as 对象存储（接入侧内部）
    B->>C: REQ-PROBE-01 登记节点并入队
    C->>C: RULE-PROBE-02 每 500 毫秒扫描并判定阈值
    C->>E: RULE-PROBE-03 触发并申请 pin
    E->>E: RULE-PROBE-04 触发时导出并按需在 60 秒后二次导出
    opt 磁盘不可写或 JDK 8（BDD-PROBE-18、TCOND-PROBE-17）
        E->>E: RULE-PROBE-04 标注 JFR_UNAVAILABLE 或 JFR_UNSUPPORTED 并计数，其他采集继续
    end
    E->>I: RULE-PROBE-14 PUT /evidence/objects/{objectKey} 上传证据包
    alt BDD-PROBE-15 上传成功
        I->>S: 写入对象
        S-->>I: 写入成功
        I-->>E: 对象键与校验和
    else ERR-PROBE-06 或 ERR-PROBE-07 或 ERR-PROBE-08 校验失败、过大或未认证
        I-->>E: 400、413 或 401，丢弃并计数
    else ERR-PROBE-11 无上传权限
        I-->>E: 403，停止上传并计数
    else ERR-PROBE-09 过载或存储不可用
        I-->>E: 429 或 503，退避重试
    end
    E->>N: RULE-PROBE-12 证据元数据入队
    N->>I: REQ-PROBE-05 POST /evidence/batches 上报批次
    alt BDD-PROBE-20 全部落库成功
        I-->>N: PERSISTED 与已接收计数
    else BDD-PROBE-16 部分失败
        I-->>N: PARTIAL 与失败事件列表
        N->>I: RULE-PROBE-07 按 eventId 重试失败项
    else BDD-PROBE-19 未认证或无权限
        I-->>N: 401 或 403，丢弃并计数
    else ERR-PROBE-01 批次校验失败
        I-->>N: 400，丢弃并计数
    else ERR-PROBE-03 批次超过 5 MB
        I-->>N: 413，不自动重试
        N->>I: RULE-PROBE-07 按 5 MB 上限拆批后重发一次（BDD-PROBE-21）
        N->>N: 拆批重发成功不计数；仍超限则丢弃并计入丢失计数与缺口（TCOND-PROBE-19）
    else ERR-PROBE-04 或 ERR-PROBE-05 过载或存储不可用
        I-->>N: 429 或 503，全局退避重试
        N->>N: RULE-PROBE-07 本地保留，超过缓冲上限后丢弃当前批次并计入丢失计数与缺口
    end
```

### A6.4. 复杂流程

#### <a id="spec-unit-requirement-processes"></a>明细：unit:requirement.processes
<!-- unit:requirement.processes -->
| 流程ID | 需求ID | 流程类型 | 触发 | 角色动作 | 系统处理 | 状态变化 | 下游影响 | 可观察结果 |
|---|---|---|---|---|---|---|---|---|
| FLOW-PROBE-01 | REQ-PROBE-01 | 采集 | 请求进入 | 无 | 登记节点并起算耗时 | 无到 RUNNING | 活跃表可查 | 活跃表出现节点 |
| FLOW-PROBE-02 | REQ-PROBE-02 | 判定 | 扫描周期到达 | 无 | 按基线与固定阈值判定，并按下标维护基线 | RUNNING 保持 | 无 | 触发记录产生，基线值可读 |
| FLOW-PROBE-03 | REQ-PROBE-03 | 导出 | 触发命中 | 无 | 申请 pin、导出、60 秒后二次导出、上传证据包到接入侧 | RUNNING 保持 | 本地磁盘写入；接入侧写入对象存储 | 证据包与对象键产生 |
| FLOW-PROBE-04 | REQ-PROBE-05 | 补传 | 上报或上传失败 | 无 | 本地保留、退避、补传 | 缓冲状态变化 | 接入侧记录补齐 | 无重复记录 |
| FLOW-PROBE-05 | REQ-PROBE-10 | 收敛 | 请求结束、超时或迟到 END | 无 | 置终态或追加更新行 | RUNNING 到 COMPLETED 或 UNKNOWN_END；UNKNOWN_END 到 COMPLETED | 接入侧按节点键更新 | 最新状态可查且历史行保留 |
| FLOW-PROBE-06 | REQ-PROBE-07 | 脱敏 | 事件写入前与证据包上传前 | 无 | 保留模板、过滤事件类型、扫描敏感模式 | 无状态变化 | 命中即拒绝上传并计数 | 事件与证据包无明文 |

#### <a id="spec-unit-requirement-flowchart"></a>明细：unit:requirement.flowchart
<!-- unit:requirement.flowchart -->

```mermaid
flowchart TD
    A["请求进入 REQ-PROBE-01"] --> B["登记节点 RUNNING RULE-PROBE-01"]
    B --> C{"扫描周期到达 RULE-PROBE-02"}
    C -->|未超阈值| C
    C -->|超阈值| D{"申请 pin 未达上限 RULE-PROBE-03"}
    D -->|达到上限 BDD-PROBE-04| E["拒绝并计数"]
    D -->|成功| F{"JFR 可录制 RULE-PROBE-04"}
    F -->|是| F1["导出并 60 秒后二次导出 RULE-PROBE-04"]
    F -->|否，磁盘不可写或 JDK 8 BDD-PROBE-18、TCOND-PROBE-17| F2["JFR_UNAVAILABLE 或 JFR_UNSUPPORTED 并计数，其他采集继续 RULE-PROBE-04"]
    F1 --> G{"敏感模式扫描 RULE-PROBE-09"}
    G -->|命中敏感模式 RULE-PROBE-09| H["拒绝上传并计数"]
    G -->|通过| I["上传到接入侧取得对象键 RULE-PROBE-14"]
    F2 --> J["元数据入队 RULE-PROBE-12"]
    I --> J
    J --> K{"队列有容量 RULE-PROBE-06"}
    K -->|否，存在低优先级| L["淘汰最旧低优先级事件并更新计数与缺口 RULE-PROBE-06"]
    K -->|否，无可淘汰项 BDD-PROBE-17| L2["拒绝新事件并计入丢失计数与缺口 RULE-PROBE-06"]
    K -->|是| M["独立线程上报 REQ-PROBE-05"]
    M --> N{"接入侧响应"}
    N -->|PERSISTED BDD-PROBE-20 或 PARTIAL BDD-PROBE-16| O["更新接收计数或重试失败项 RULE-PROBE-07"]
    N -->|400、401 或 403 ERR-PROBE-01、ERR-PROBE-02、ERR-PROBE-10| P["丢弃并计数"]
    N -->|413 ERR-PROBE-03 批次超限| N2["按 5 MB 上限拆批后重发一次，不自动重试 BDD-PROBE-21"]
    N2 -->|拆批后成功| O
    N2 -->|仍超限 TCOND-PROBE-19| P2["丢弃并计入丢失计数与缺口"]
    N -->|429 或 503 ERR-PROBE-04、ERR-PROBE-05| Q{"未超缓冲上限 RULE-PROBE-07"}
    Q -->|是| M
    Q -->|否| Q2["丢弃当前批次并计入丢失计数与缺口 RULE-PROBE-07"]
    B --> R{"请求结束"}
    R -->|有 END BDD-PROBE-01| S["状态 COMPLETED ST-PROBE-02"]
    R -->|超时无 END RULE-PROBE-10| T["状态 UNKNOWN_END 并上报 ST-PROBE-03"]
    T -->|迟到 END BDD-PROBE-12| U["追加 COMPLETED 更新行 ST-PROBE-04"]
    O --> V["结束"]
    P --> V
    P2 --> V
    Q2 --> V
    L --> V
    L2 --> V
    S --> V
    U --> V
```
