---
schemaVersion: "5.0"
specSetId: "SPECSET-PDA-COSMIC7"
specSetVersion: "0.1.0"
unitId: "PDA-INGEST"
unitType: "API"
version: "0.2.0"
previousVersion: "0.1.0"
changeLevel: "MINOR"
status: "DRAFT"
title: "证据接入服务"
owner: "监控工程维护方"
acceptanceOwner: "项目方"
contextRef: "CTX-PROJECT"
sharedRefs: "N/A"
baselineState: "N/A"
---

# Spec：证据接入服务

> 状态 `DRAFT`。本文件已按 Unit Spec 模板补齐需求分区并登记进 `manifest.md`，G1 未评估。项目方已于 2026-11-24 答复 M1 业务确认清单 18 项：存储沿用现有 PostgreSQL 与 S3 兼容存储；部署位置与租户隔离仍未确认，见第 9 章开放问题。

| 项目 | 内容来源 |
|---|---|
| 文档 ID、版本、状态 | 本文 frontmatter 的 unitId、version、status |
| 负责人 / 评审人 | 负责人：监控工程维护方；验收负责人：项目方；评审记录见第 10 章 |
| 更新日期 | 2026-11-24（首个候选版本含独立质检修正；同日按项目方确认回填确认字段） |
| 对应计划 | 未生成 `plan.md`；进入设计阶段后派生 |

## 0. 概述与核心逻辑

### 0.1 一句话说明

监控工程维护方在服务端部署证据接入服务后，接收采集侧上报的证据批次与证据包，校验并持久化事件，按节点键更新节点状态，提供按时间、实例、链路与批次状态的查询，并按留存期限清理；服务不可用时对上报方返回失败，由采集侧本地保留后补传。

### 0.2 系统全景

参与方：采集侧 `PDA-PROBE`（上报方）、本服务（接入与查询）、元数据库（事件与批次记录）、S3 兼容对象存储（证据包）、查询调用方（运维值班人员经接口查询）。本轮新增本服务，不修改 OAP、BanyanDB、Horizon 与既有监控栈。

### 0.3 一次上报的处理主流程

1. 采集侧先按 `CTR-INGEST-03` 上传证据包，再按 `CTR-INGEST-01` 提交批次（`REQ-INGEST-04`、`RULE-INGEST-06`）。
2. 批次到达后校验必填字段与枚举；校验失败写入一条 `REJECTED` 批次记录且事件数为 0，返回 `400 BAD_BATCH`（`RULE-INGEST-01`）。
3. 批次键已存在时返回首次结果，不重复写入（`RULE-INGEST-02`）。
4. 事件按 `eventId` 去重，按 `nodeId` 更新节点最新状态并追加历史行（`RULE-INGEST-03`）。
5. 单条事件校验失败时其余事件落库，批次置 `PARTIAL` 并在响应列出失败项（`RULE-INGEST-05`）。
6. 存储不可用时整批回滚并返回 `503`，由采集侧重试（`RULE-INGEST-12`）。

### 0.4 调用时序

上报与上传由采集侧发起，本服务同步处理并返回批次结果；查询由运维值班人员发起。完整时序见附录 A6.3 的 `unit:requirement.sequence-diagram`。

### 0.5 重试与超时规则

单批处理上限 30 秒；超过上限整批回滚并返回 `503`，不留下半写记录。采集侧对 `429` 与 `503` 退避重试，对 `400`、`401`、`413` 不重试。重复 `batchId` 与重复 `eventId` 均由本服务短路，因此重试不会产生重复数据。

### 0.6 限流与并发规则

批次体积上限 5 MB；单实例同时处理批次数上限 4；查询分页上限 500 条，单次查询上限 10 秒。超限分别返回 `413`、`429` 与 `400 BAD_QUERY`。上述均为可调初值。

### 0.7 状态流转与熔断规则

批次状态为 `RECEIVED`、`PERSISTED`、`PARTIAL`、`REJECTED`、`EXPIRED`。`RECEIVED` 是处理中的瞬时状态；处理完成转 `PERSISTED`（全部成功）、`PARTIAL`（部分失败）或 `REJECTED`（校验失败或超时回滚）。留存到期后 `PERSISTED`、`PARTIAL`、`REJECTED` 均可转 `EXPIRED` 并删除对象，`RECEIVED` 不得直接转 `EXPIRED`。状态只向前推进，不回退。`batchId` 全局唯一，不按日期重置。熔断不适用：本 Unit 无熔断器。

### 0.8 术语表

- 批次：一次上报的 `POST /evidence/batches` 请求及其事件集合。
- 批次键：`batchId`，用于批次幂等。
- 事件键：`eventId`，用于事件传输去重。
- 节点键：`nodeId`，由采集侧生成，用于更新同一节点最新状态。
- 证据包：采集侧上传的 JFR 文件对象，按对象键存放。
- 留存期：事件与证据包的保留时长。

## 1. 背景与问题

现状：M0 只验证本地监控栈运行与标准 Trace 上报，服务端没有证据接入与存储能力；真实苍穹生产环境的证据需要入库、可查、可清理。已核实依据为 A-1.0 规格 §2.4 与规格 M1 定义。部署位置与存储形态未取得，属待确认。

## 2. 目标与非目标

### 2.1 目标

接收采集侧证据并可靠持久化；提供按时间、实例、链路、节点与批次状态的查询；证据包可校验、可下载、可审计；按留存期清理；对上报方提供明确错误码便于重试与丢弃。成功口径见 A2 的 OBJ 表。

### 2.2 非目标

不做执行关系图、SQL 与线程关联（M2）；不做规则库与 AI 诊断（M3）；不做前台管理台、RBAC 完整实现与审批灰度（M4）；不修改 OAP、BanyanDB、Horizon；不做跨机房容灾。

## 3. 用户与场景

角色：运维值班人员（查询证据）、监控工程维护方（部署与调参）、采集侧（上报）。入口：HTTP 接口；无界面。

## 4. 功能需求

九项需求见 A2 的 `unit:requirement.profile`，逐项展开为规则、场景与测试条件。

## 5. 非功能需求

见 A4 的 `unit:requirement.nfr`：接收与查询时限、并发限额、留存期、存储失败可恢复性、认证与审计。

## 6. 接口与数据

### 6.1 接口目录

对外契约 `CTR-INGEST-01`（批次接收）、`CTR-INGEST-02`（证据查询）、`CTR-INGEST-03`（证据包上传与下载），与采集侧 `CTR-PROBE-01`、`CTR-PROBE-02` 成对；字段、操作与错误见 A6.3。

### 6.2 字段与数据字典

见 A6.1 的 `unit:requirement.data`。

### 6.3 审计与日志字段

留痕字段：`batchId`、`eventId`、`nodeId`、`instanceId`、`traceId`、`occurredAt`、`receivedAt`、`batchStatus`、`objectKey`、下载调用方标识；不记录请求体明文与凭据。

### 6.4 错误码与异常处理

见 A6.3 的 `unit:contract.errors`。

## 7. 验收标准

见 A3 的 `unit:scenario.bdd` 与 `unit:verification.conditions`；只定义判据，不代表已执行。

## 8. 约束与假设

约束：服务只读业务库，不写入业务数据；证据包仅存脱敏后的文件；项目方确认存储沿用现有 PostgreSQL 与 S3 兼容存储（2026-11-24），真实部署位置与租户隔离未确认。假设：现有存储可直接接入，或在本地 Docker 中以等价组件替代验证。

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
| 证据批次、事件、节点状态与证据包 | 采集侧上报或上传 | 批次状态与事件可查；证据包可下载 | 接收、校验、持久化、查询、清理 | 执行图、AI 诊断、管理台、跨机房容灾 | 自有元数据库与对象存储；不写业务库 | 服务与配置；停用后采集侧本地保留 | M1-INGEST | PDA-PROBE | N/A |

#### <a id="spec-unit-sources"></a>明细：unit:sources
<!-- unit:sources -->
| 来源ID | 类型 | 位置/对象 | 版本/Commit | SHA256 | 置信度 | 状态 |
|---|---|---|---|---|---|---|
| SRC-M1-SPEC | SPEC | A-1.0 规格 §2.4 与规格 M1 定义；原件为客户材料，按约定不入库，仅登记哈希 | A-1.0，sha256 8ebddc99f68d001bde95e77ff92fb30fabff1b528d1922a1b30f8367a3e75cb8 | 8ebddc99f68d001bde95e77ff92fb30fabff1b528d1922a1b30f8367a3e75cb8 | 高 | CONFIRMED |
| SRC-M1-SW | OFFICIAL | https://skywalking.apache.org/docs/skywalking-java/v9.8.0/en/setup/service-agent/java-agent/java-plugin-development-guide/ | v9.8.0 文档，2026-11-24 抓取页面 | f55cc196220db45ff055d56704addb97771f32c909c62011f5909ccbde5bfb05 | 高 | CONFIRMED |
| SRC-M1-M0 | BASELINE | 交付输出/业务单元/本地原生监控底座/spec.md | API-PDA-MONITOR 0.1.0，SHA256 6b87637f6a93f3c53bcd0ce7a3c8cafba9eedce35350f313b261139b6065c648 | 6b87637f6a93f3c53bcd0ce7a3c8cafba9eedce35350f313b261139b6065c648 | 高 | CONFIRMED |

#### <a id="spec-unit-baseline-behaviors"></a>明细：unit:baseline.behaviors
<!-- unit:baseline.behaviors -->
| Baseline ID | 入口/对象 | 当前行为 | 扩展点 | 依赖 | Evidence ID | 置信度 | 知识缺口 |
|---|---|---|---|---|---|---|---|
| BASE-M1-INGEST-01 | 服务端接口 | 现状无证据接入服务，M0 只有本地监控栈运行验证，无事件表与对象存储写入 | 新增服务与接口 | PostgreSQL、S3 兼容存储 | SRC-M1-M0 | 高 | 部署位置与租户隔离未确认；存储形态已确认为沿用现有 PostgreSQL 与 S3 兼容存储 |

#### <a id="spec-unit-applicability"></a>明细：unit:applicability
<!-- unit:applicability -->
| 分区组 | 适用性 | 依据/理由 |
|---|---|---|
| 字段与数据 | 适用 | 批次、事件、节点状态与对象是本 Unit 核心事实 |
| 界面与导航 | 不适用 | 本 Unit 只提供接口，无页面与菜单 |
| 状态流转 | 适用 | 批次状态与留存清理需要定义 |
| 系统集成 | 适用 | 与采集侧、元数据库、对象存储交互 |
| 复杂流程 | 适用 | 校验、去重、部分失败、回滚与清理存在多分支 |

## A2. 客户目标、原子需求与业务规则

#### <a id="spec-unit-requirement-profile"></a>明细：unit:requirement.profile
<!-- unit:requirement.profile -->
| 需求ID | 需求名称 | 业务域 | 需求类型 | 原始来源ID/位置 | 提出人 | 适用组织 | 业务角色 | 前置条件 | 负责人 | 验收负责人 | 优先级 |
|---|---|---|---|---|---|---|---|---|---|---|---|
| REQ-INGEST-01 | 批次接收与校验 | 证据接入 | 功能 | SRC-M1-SPEC §2.4 与规格 M1 定义 | 项目方 | 全部目标实例 | 运维值班人员 | 服务已部署 | 监控工程维护方 | 项目方 | P0 |
| REQ-INGEST-02 | 事件持久化与传输幂等 | 证据接入 | 功能 | SRC-M1-SPEC §2.4 | 项目方 | 全部目标实例 | 运维值班人员 | 元数据库可用 | 监控工程维护方 | 项目方 | P0 |
| REQ-INGEST-03 | 节点状态更新与历史保留 | 证据接入 | 功能 | SRC-M1-SPEC §2.2 步骤 6 | 项目方 | 全部目标实例 | 运维值班人员 | 事件已入库 | 监控工程维护方 | 项目方 | P1 |
| REQ-INGEST-04 | 证据包对象接收与校验 | 证据接入 | 功能 | SRC-M1-SPEC §2.4 | 项目方 | 全部目标实例 | 运维值班人员 | 对象存储可用 | 监控工程维护方 | 项目方 | P0 |
| REQ-INGEST-05 | 证据查询 | 证据接入 | 接口 | SRC-M1-SPEC §2.2 步骤 5 | 项目方 | 全部目标实例 | 运维值班人员 | 事件已入库 | 监控工程维护方 | 项目方 | P0 |
| REQ-INGEST-06 | 留存与清理 | 证据接入 | 功能 | SRC-M1-SPEC §2.4 限额要求 | 项目方 | 全部目标实例 | 监控工程维护方 | 留存期已配置 | 监控工程维护方 | 项目方 | P1 |
| REQ-INGEST-07 | 处理时限与并发限额 | 证据接入 | 功能 | SRC-M1-SPEC §2.4 | 项目方 | 全部目标实例 | 运维值班人员 | 服务已部署 | 监控工程维护方 | 项目方 | P0 |
| REQ-INGEST-08 | 认证与最小授权 | 证据接入 | 功能 | SRC-M1-SPEC §10.1 T16 边界 | 项目方 | 全部目标实例 | 运维值班人员 | 凭据已配置 | 监控工程维护方 | 项目方 | P0 |
| REQ-INGEST-09 | 接入可观测与对账 | 证据接入 | 功能 | SRC-M1-SPEC §2.4 计数要求 | 项目方 | 全部目标实例 | 运维值班人员 | 服务已部署 | 监控工程维护方 | 项目方 | P1 |

#### <a id="spec-unit-requirement-objectives"></a>明细：unit:requirement.objectives
<!-- unit:requirement.objectives -->
| 目标ID | 需求ID | 目标类型 | 目标来源ID | 当前问题 | 业务影响 | 目标结果 | 现状基线 | 目标值/判定标准 | 测量口径/环境/时间窗 | 范围内 | 范围外 | 确认状态 |
|---|---|---|---|---|---|---|---|---|---|---|---|---|
| OBJ-INGEST-01 | REQ-INGEST-01 | 数据完整性 | SRC-M1-SPEC | 无服务端接收能力 | 证据无法沉淀 | 合法批次落库并返回明确批次状态 | 无服务（BASE-M1-INGEST-01） | 合法批次返回 PERSISTED 且事件数与请求一致；非法批次返回 400 BAD_BATCH 且事件数为 0 | 本地 Docker 合成上报 | 接收与校验 | 批量离线导入 | 已确认 |
| OBJ-INGEST-02 | REQ-INGEST-02 | 数据完整性 | SRC-M1-SPEC | 重试会产生重复数据 | 证据被重复计数 | 重复批次与重复事件不产生重复记录 | 无服务（BASE-M1-INGEST-01） | 同 batchId 重发返回首次结果；同 eventId 重发不新增记录 | 本地合成重复上报 | 幂等 | 跨实例分布式去重调优 | 已确认 |
| OBJ-INGEST-03 | REQ-INGEST-03 | 可追溯性 | SRC-M1-SPEC | 同一节点状态无法收敛 | 长事务状态误判 | 节点最新状态按发生时间收敛且保留历史 | 无服务（BASE-M1-INGEST-01） | 迟到 END 到达后最新状态为 COMPLETED，原 UNKNOWN_END 行保留 | 本地合成乱序上报 | 节点状态收敛 | 业务语义推断 | 已确认 |
| OBJ-INGEST-04 | REQ-INGEST-04 | 安全合规 | SRC-M1-SPEC | 证据包可能含敏感内容 | 敏感数据入仓 | 证据包校验和一致、超限与敏感命中被拒绝 | 无服务（BASE-M1-INGEST-01） | 校验和不符返回 400；超过 200 MB 返回 413；命中敏感模式拒绝且不落对象存储 | 本地上传合成证据包 | 对象校验 | 对象加密算法选型 | 已确认 |
| OBJ-INGEST-05 | REQ-INGEST-05 | 可用性 | SRC-M1-SPEC | 证据无法检索 | 排障效率低 | 可按时间、实例、链路、节点与批次状态查询 | 无服务（BASE-M1-INGEST-01） | 条件查询返回匹配记录，分页上限 500 条，超时 10 秒返回 BAD_QUERY | 本地合成数据查询 | 查询接口 | 图形化检索 | 已确认 |
| OBJ-INGEST-06 | REQ-INGEST-06 | 容量 | SRC-M1-SPEC | 数据无清理会撑满存储 | 存储成本不可控 | 到期数据置 EXPIRED 并删除对象 | 无服务（BASE-M1-INGEST-01） | 留存期初值 7 天；到期后批次状态为 EXPIRED 且对象不可下载 | 本地缩短留存期验证 | 留存与清理 | 冷备归档 | 已确认 |
| OBJ-INGEST-07 | REQ-INGEST-07 | 稳定性 | SRC-M1-SPEC | 上报可能压垮服务 | 接入侧成为故障点 | 处理时限与并发超限有明确拒绝 | 无服务（BASE-M1-INGEST-01） | 单批处理不超过 30 秒；并发超过 4 返回 429；批次超过 5 MB 返回 413 | 本地并发与超限注入 | 时限与限额 | 集群扩容策略 | 已确认 |
| OBJ-INGEST-08 | REQ-INGEST-08 | 安全合规 | SRC-M1-SPEC | 接口无认证会被滥用 | 证据可被读取或伪造 | 未认证请求被拒绝，查询按最小授权 | 无服务（BASE-M1-INGEST-01） | 无凭据返回 401；无查询授权返回 403 | 本地无凭据与低权限调用 | 认证授权 | 企业统一身份对接 | 已确认 |
| OBJ-INGEST-09 | REQ-INGEST-09 | 可观测性 | SRC-M1-SPEC | 接入质量无法对账 | 丢失与拒收不可解释 | 接收、拒收、部分失败与清理可计数 | 无服务（BASE-M1-INGEST-01） | 每批次状态与计数可查，拒收原因可读 | 本地合成各类失败 | 计数与对账 | 监控大盘 | 已确认 |

#### <a id="spec-unit-requirement-rules"></a>明细：unit:requirement.rules
<!-- unit:requirement.rules -->
| 规则ID | 需求ID | 规则类别 | 来源类型 | 触发 | 条件 | 输入 | 计算/判断规则 | 结果/状态变化 | 错误提示 | 可观察结果 | Evidence ID |
|---|---|---|---|---|---|---|---|---|---|---|---|
| RULE-INGEST-01 | REQ-INGEST-01 | 校验 | 规格 | 批次到达 | 批头字段完整 | batchId、instanceId、事件数组 | 校验必填字段与枚举；校验失败时写入一条 batchId 对应的 REJECTED 记录且事件数为 0，返回 400 BAD_BATCH | 批次状态为 REJECTED | BAD_BATCH | 拒收批次可查且事件数为 0 | SRC-M1-SPEC |
| RULE-INGEST-02 | REQ-INGEST-02 | 幂等 | 规格 | 批次到达 | batchId 已存在 | batchId | 返回首次处理结果，不重复写入；首次结果未完成时等待其完成后再返回 | 无新状态 | 无 | 重复上报后记录数不变 | SRC-M1-SPEC |
| RULE-INGEST-03 | REQ-INGEST-02 | 幂等 | 规格 | 事件写入前 | eventId 已存在 | eventId | 跳过该事件并计入跳过计数 | 无新记录 | 无 | 同 eventId 不新增记录 | SRC-M1-SPEC |
| RULE-INGEST-04 | REQ-INGEST-03 | 计算 | 规格 | 事件落库 | 存在同 nodeId 记录 | nodeId、occurredAt、nodeStatus | 按 occurredAt 比较：新事件时间不早于当前最新时间则更新最新状态并追加历史行，早于则只追加历史行不改最新状态 | 节点最新状态与历史变化 | 无 | 迟到 END 后最新状态为 COMPLETED | SRC-M1-SPEC |
| RULE-INGEST-05 | REQ-INGEST-01 | 计算 | 规格 | 单条事件校验失败 | 其余事件合法 | 事件数组 | 合法事件落库，批次置 PARTIAL，响应列出失败事件的 eventId 与原因 | 批次状态 PARTIAL | 失败项列表 | 响应含失败项且合法事件已入库 | SRC-M1-SPEC |
| RULE-INGEST-06 | REQ-INGEST-04 | 校验 | 规格 | 证据包上传 | 对象键与校验和齐备 | 对象字节、checksum | 计算校验和比对；单个对象上限 200 MB；对对象字节做敏感模式扫描（password、passwd、pwd、token、secret、jdbc 连接串），命中拒绝写入 | 对象写入或拒绝 | CHECKSUM_MISMATCH 或 OBJECT_TOO_LARGE 或 SENSITIVE_CONTENT | 命中时对象不进入存储 | SRC-M1-SPEC |
| RULE-INGEST-07 | REQ-INGEST-04 | 计算 | 规格 | 下载请求到达 | 调用方具备查询授权 | objectKey | 校验授权后返回对象流并记录下载审计 | 审计记录生成 | FORBIDDEN | 下载留痕 | SRC-M1-SPEC |
| RULE-INGEST-08 | REQ-INGEST-07 | 限流 | 规格 | 批次到达 | 批次体积或并发超限 | 体积、当前处理批次数 | 体积超过 5 MB 返回 413；并发超过 4 返回 429 | 拒绝处理 | BATCH_TOO_LARGE 或 OVERLOAD | 超限请求被拒绝 | SRC-M1-SPEC |
| RULE-INGEST-09 | REQ-INGEST-07 | 时限 | 规格 | 批次处理开始 | 处理超过 30 秒 | 处理耗时 | 整批回滚并返回 503，不留下半写记录 | 批次状态 REJECTED | STORAGE_UNAVAILABLE | 无半写记录 | SRC-M1-SPEC |
| RULE-INGEST-10 | REQ-INGEST-06 | 清理 | 规格 | 清理周期到达 | 批次超过留存期（初值 7 天） | 留存期、批次状态 | PERSISTED、PARTIAL、REJECTED 转 EXPIRED 并删除对象；RECEIVED 不参与清理；清理计数可查 | 批次状态 EXPIRED | 无 | 到期对象不可下载 | SRC-M1-SPEC |
| RULE-INGEST-11 | REQ-INGEST-05 | 查询 | 规格 | 查询请求到达 | 条件合法 | 时间窗、instanceId、traceId、nodeId、batchStatus、游标 | 按条件过滤并按发生时间倒序返回；分页上限 500 条；单次查询上限 10 秒 | 返回分页结果 | BAD_QUERY | 结果与分页游标可核对 | SRC-M1-SPEC |
| RULE-INGEST-12 | REQ-INGEST-01 | 一致性 | 规格 | 落库或对象写入失败 | 存储不可用 | 存储响应 | 整批回滚并返回 503，不返回成功 | 批次状态 REJECTED | STORAGE_UNAVAILABLE | 回滚后无残留记录 | SRC-M1-SPEC |
| RULE-INGEST-13 | REQ-INGEST-08 | 授权 | 规格 | 任意请求到达 | 凭据缺失或无效 | 凭据、所需权限 | 上报接口校验上报权限，查询与下载校验查询权限；未认证 401，无权限 403 | 拒绝请求 | UNAUTHENTICATED 或 FORBIDDEN | 拒绝原因可读 | SRC-M1-SPEC |
| RULE-INGEST-14 | REQ-INGEST-09 | 计数 | 规格 | 批次处理结束 | 无 | 批次状态、事件数、失败数 | 记录接收批次数、事件数、失败数、拒收数与清理数 | 计数值更新 | 无 | 计数可查且与批次记录一致 | SRC-M1-SPEC |

## A3. 业务场景与验收

#### <a id="spec-unit-scenario-bdd"></a>明细：unit:scenario.bdd
<!-- unit:scenario.bdd -->
| BDD ID | 需求ID | 规则引用 | 类型 | 角色ID | Given | When | Then | 客户确认 | 自动化候选 |
|---|---|---|---|---|---|---|---|---|---|
| BDD-INGEST-01 | REQ-INGEST-01 | RULE-INGEST-01 | 正常 | ROLE-OPS | 批次字段完整且事件合法 | 提交批次 | 返回 PERSISTED，事件数与请求一致 | 已确认 | 是 |
| BDD-INGEST-02 | REQ-INGEST-01 | RULE-INGEST-01 | 异常 | ROLE-OPS | 批次缺少必填字段 | 提交批次 | 返回 400 BAD_BATCH，写入一条 REJECTED 记录且事件数为 0 | 已确认 | 是 |
| BDD-INGEST-03 | REQ-INGEST-02 | RULE-INGEST-02 | 边界 | ROLE-OPS | 同 batchId 已成功处理 | 重发同一批次 | 返回首次结果，记录数不变 | 已确认 | 是 |
| BDD-INGEST-04 | REQ-INGEST-02 | RULE-INGEST-03 | 边界 | ROLE-OPS | 同 eventId 已入库 | 再提交含该事件的批次 | 该事件被跳过并计入跳过计数 | 已确认 | 是 |
| BDD-INGEST-05 | REQ-INGEST-01 | RULE-INGEST-05 | 异常 | ROLE-OPS | 批次中有一条事件字段非法 | 提交批次 | 批次为 PARTIAL，合法事件入库，响应列出失败事件 | 已确认 | 是 |
| BDD-INGEST-06 | REQ-INGEST-07 | RULE-INGEST-08 | 边界 | ROLE-OPS | 批次体积超过 5 MB | 提交批次 | 返回 413 BATCH_TOO_LARGE，无记录写入 | 已确认 | 是 |
| BDD-INGEST-07 | REQ-INGEST-07 | RULE-INGEST-08 | 异常 | ROLE-OPS | 已有 4 个批次在处理中 | 提交第 5 个批次 | 返回 429 OVERLOAD，采集侧退避重试 | 已确认 | 是 |
| BDD-INGEST-08 | REQ-INGEST-07 | RULE-INGEST-09, RULE-INGEST-12 | 异常 | ROLE-OPS | 元数据库不可用 | 提交合法批次 | 返回 503 STORAGE_UNAVAILABLE，批次无残留记录 | 已确认 | 是 |
| BDD-INGEST-09 | REQ-INGEST-03 | RULE-INGEST-04 | 异常 | ROLE-OPS | 节点已有 UNKNOWN_END 记录 | 提交 occurredAt 更晚的 END 事件 | 最新状态为 COMPLETED，原 UNKNOWN_END 历史行保留 | 已确认 | 是 |
| BDD-INGEST-10 | REQ-INGEST-06 | RULE-INGEST-10 | 边界 | ROLE-OPS | 批次超过留存期 | 执行清理 | 批次状态为 EXPIRED，证据包不可下载 | 已确认 | 是 |
| BDD-INGEST-11 | REQ-INGEST-05 | RULE-INGEST-11 | 正常 | ROLE-OPS | 存在多个实例的事件 | 按实例与时间窗查询 | 返回匹配记录、分页游标与总数 | 已确认 | 是 |
| BDD-INGEST-12 | REQ-INGEST-08 | RULE-INGEST-13 | 异常 | ROLE-OPS | 请求不带凭据 | 调用上报或查询接口 | 返回 401 UNAUTHENTICATED，无数据写入或返回 | 已确认 | 是 |
| BDD-INGEST-13 | REQ-INGEST-04 | RULE-INGEST-06 | 异常 | ROLE-OPS | 上传证据包的校验和与内容不符 | 上传对象 | 返回 400 CHECKSUM_MISMATCH，对象不进入存储 | 已确认 | 是 |
| BDD-INGEST-14 | REQ-INGEST-04 | RULE-INGEST-07 | 正常 | ROLE-OPS | 对象已上传且调用方有查询授权 | 下载对象 | 返回对象流并生成下载审计记录 | 已确认 | 是 |
| BDD-INGEST-15 | REQ-INGEST-09 | RULE-INGEST-14 | 正常 | ROLE-OPS | 已处理多个批次 | 查询接入计数 | 接收、失败、拒收与清理计数与批次记录一致 | 已确认 | 是 |

#### <a id="spec-unit-verification-conditions"></a>明细：unit:verification.conditions
<!-- unit:verification.conditions -->
| 测试条件ID | 需求ID | 规则/BDD引用 | 风险 | 正常判据 | 异常判据 | 边界判据 | 权限/状态判据 | 质量指标引用 | 自动化候选 |
|---|---|---|---|---|---|---|---|---|---|
| TCOND-INGEST-01 | REQ-INGEST-01 | RULE-INGEST-01, BDD-INGEST-01 | 合法批次被拒 | 返回 PERSISTED 且事件数一致 | 事件数不一致即失败 | 单事件批次与满额批次均成功 | 上报权限 | NFR-INGEST-01 | 是 |
| TCOND-INGEST-02 | REQ-INGEST-01 | RULE-INGEST-01, BDD-INGEST-02 | 非法批次静默丢失 | 返回 400 且存在 REJECTED 记录 | 无记录或返回成功即失败 | 事件数组为空时按非法批次处理 | 上报权限 | NFR-INGEST-05 | 是 |
| TCOND-INGEST-03 | REQ-INGEST-02 | RULE-INGEST-02, BDD-INGEST-03 | 重试造成重复批次 | 记录数不变且返回首次结果 | 出现两条批次记录即失败 | 首次处理未完成时重发，等待后返回同一结果 | 上报权限 | NFR-INGEST-01 | 是 |
| TCOND-INGEST-04 | REQ-INGEST-02 | RULE-INGEST-03, BDD-INGEST-04 | 重复事件影响计数 | 跳过计数递增且记录数不变 | 新增重复记录即失败 | 同批次内重复 eventId 同样跳过 | 上报权限 | NFR-INGEST-05 | 是 |
| TCOND-INGEST-05 | REQ-INGEST-01 | RULE-INGEST-05, BDD-INGEST-05 | 部分失败导致整批丢失 | PARTIAL 且合法事件入库 | 整批丢失即失败 | 仅一条失败时仍返回 PARTIAL | 上报权限 | NFR-INGEST-05 | 是 |
| TCOND-INGEST-06 | REQ-INGEST-07 | RULE-INGEST-08, BDD-INGEST-06 | 超大批次压垮服务 | 返回 413 且无写入 | 写入部分记录即失败 | 恰为 5 MB 时成功，超过 1 字节即拒绝 | 上报权限 | NFR-INGEST-03 | 是 |
| TCOND-INGEST-07 | REQ-INGEST-07 | RULE-INGEST-08, BDD-INGEST-07 | 并发过高导致雪崩 | 返回 429 | 返回成功或 503 即失败 | 并发为 4 时全部成功，第 5 个被拒 | 上报权限 | NFR-INGEST-02 | 是 |
| TCOND-INGEST-08 | REQ-INGEST-07 | RULE-INGEST-09, RULE-INGEST-12, BDD-INGEST-08 | 超时留下半写 | 返回 503 且无残留 | 残留记录即失败 | 存储恢复后同 batchId 重发成功 | 上报权限 | NFR-INGEST-04 | 是 |
| TCOND-INGEST-09 | REQ-INGEST-03 | RULE-INGEST-04, BDD-INGEST-09 | 乱序导致状态回退 | 最新状态为 COMPLETED | 状态回退为 UNKNOWN_END 即失败 | occurredAt 更早的 END 只追加历史行 | 上报权限 | NFR-INGEST-05 | 是 |
| TCOND-INGEST-10 | REQ-INGEST-06 | RULE-INGEST-10, BDD-INGEST-10 | 过期数据仍可读 | 状态 EXPIRED 且对象不可下载 | 仍可下载即失败 | RECEIVED 状态不参与清理 | 清理任务状态 | NFR-INGEST-06 | 是 |
| TCOND-INGEST-11 | REQ-INGEST-05 | RULE-INGEST-11, BDD-INGEST-11 | 查询过慢或越界 | 返回匹配记录与游标 | 结果与条件不符即失败 | 结果超过 500 条时分页返回；超时返回 BAD_QUERY | 查询权限 | NFR-INGEST-02 | 是 |
| TCOND-INGEST-12 | REQ-INGEST-08 | RULE-INGEST-13, BDD-INGEST-12 | 未认证写入 | 返回 401 且无副作用 | 写入成功即失败 | 有凭据无查询权限时返回 403 | 凭据状态 | NFR-INGEST-05 | 是 |
| TCOND-INGEST-13 | REQ-INGEST-04 | RULE-INGEST-06, BDD-INGEST-13 | 损坏证据包入仓 | 返回 400 且对象不存在 | 对象存在即失败 | 敏感模式命中时拒绝且对象不存在 | 上报权限 | NFR-INGEST-05 | 是 |
| TCOND-INGEST-14 | REQ-INGEST-04 | RULE-INGEST-07, BDD-INGEST-14 | 无审计的下载 | 下载成功且审计记录存在 | 缺审计记录即失败 | 无查询权限时返回 403 且无审计下载记录 | 查询权限 | NFR-INGEST-05 | 是 |
| TCOND-INGEST-15 | REQ-INGEST-09 | RULE-INGEST-14, BDD-INGEST-15 | 计数与记录不一致 | 计数与批次记录一致 | 差异即失败 | 清理后计数包含 EXPIRED 数量 | 无权限分支 | NFR-INGEST-05 | 是 |

## A4. 约束、影响与待确认

#### <a id="spec-unit-requirement-nfr"></a>明细：unit:requirement.nfr
<!-- unit:requirement.nfr -->
| NFR ID | 需求ID | 类型 | 适用范围/负载 | 指标/标准 | 验证方式 | 责任人 |
|---|---|---|---|---|---|---|
| NFR-INGEST-01 | REQ-INGEST-01 | 性能 | 批次接收 | 单批（不超过 5 MB）处理 p95 不超过 2 秒（可调初值） | 本地压测统计 | 监控工程维护方 |
| NFR-INGEST-02 | REQ-INGEST-05 | 性能 | 证据查询 | 单次查询 p95 不超过 10 秒，分页上限 500 条（可调初值） | 本地查询压测 | 监控工程维护方 |
| NFR-INGEST-03 | REQ-INGEST-07 | 容量 | 批次与并发 | 批次上限 5 MB、并发上限 4（可调初值） | 超限注入 | 监控工程维护方 |
| NFR-INGEST-04 | REQ-INGEST-07 | 可用性 | 存储异常 | 存储不可用时整批回滚并返回 503，不返回成功 | 断开元数据库与对象存储 | 监控工程维护方 |
| NFR-INGEST-05 | REQ-INGEST-08 | 安全 | 全部接口与数据 | 未认证拒绝；查询与下载按最小授权；不记录请求体明文与凭据 | 无凭据与低权限调用测试 | 监控工程维护方 |
| NFR-INGEST-06 | REQ-INGEST-06 | 容量 | 事件与对象留存 | 留存期初值 7 天（可调初值），到期置 EXPIRED 并删除对象 | 缩短留存期验证 | 监控工程维护方 |

#### <a id="spec-unit-requirement-summary"></a>明细：unit:requirement.summary
<!-- unit:requirement.summary -->
| 差异ID | 需求ID | 目标引用 | 当前现状引用 | 目标版本标品能力 | 本地代码/元数据现状 | 差异结论 | 建议方式 | 依据ID | 依据匹配确认 | 差异确认 |
|---|---|---|---|---|---|---|---|---|---|---|
| GAP-INGEST-01 | REQ-INGEST-01 | OBJ-INGEST-01 | BASE-M1-INGEST-01 | 未取得目标版本资料，未知 | M0 无接入服务 | 需新增 | 新增定制 | SRC-M1-SPEC | 已确认 | 已确认 |
| GAP-INGEST-02 | REQ-INGEST-02 | OBJ-INGEST-02 | BASE-M1-INGEST-01 | 未取得目标版本资料，未知 | M0 无事件表与幂等逻辑 | 需新增 | 新增定制 | SRC-M1-SPEC | 已确认 | 已确认 |
| GAP-INGEST-03 | REQ-INGEST-03 | OBJ-INGEST-03 | BASE-M1-INGEST-01 | 未取得目标版本资料，未知 | M0 无节点状态存储 | 需新增 | 新增定制 | SRC-M1-SPEC | 已确认 | 已确认 |
| GAP-INGEST-04 | REQ-INGEST-04 | OBJ-INGEST-04 | BASE-M1-INGEST-01 | 未取得目标版本资料，未知 | M0 无对象存储写入 | 需新增 | 新增定制 | SRC-M1-SPEC | 已确认 | 已确认 |
| GAP-INGEST-05 | REQ-INGEST-05 | OBJ-INGEST-05 | BASE-M1-INGEST-01 | 未取得目标版本资料，未知 | M0 无查询接口 | 需新增 | 新增定制 | SRC-M1-SPEC | 已确认 | 已确认 |
| GAP-INGEST-06 | REQ-INGEST-06 | OBJ-INGEST-06 | BASE-M1-INGEST-01 | 未取得目标版本资料，未知 | M0 无清理任务 | 需新增 | 新增定制 | SRC-M1-SPEC | 已确认 | 已确认 |
| GAP-INGEST-07 | REQ-INGEST-07 | OBJ-INGEST-07 | BASE-M1-INGEST-01 | 未取得目标版本资料，未知 | M0 无限额控制 | 需新增 | 新增定制 | SRC-M1-SPEC | 已确认 | 已确认 |
| GAP-INGEST-08 | REQ-INGEST-08 | OBJ-INGEST-08 | BASE-M1-INGEST-01 | 未取得目标版本资料，未知 | M0 无认证与授权 | 需新增 | 新增定制 | SRC-M1-SPEC | 已确认 | 已确认 |
| GAP-INGEST-09 | REQ-INGEST-09 | OBJ-INGEST-09 | BASE-M1-INGEST-01 | 未取得目标版本资料，未知 | M0 无接入计数 | 需新增 | 新增定制 | SRC-M1-SPEC | 已确认 | 已确认 |

#### <a id="spec-unit-requirement-clarifications"></a>明细：unit:requirement.clarifications
<!-- unit:requirement.clarifications -->
| 问题ID | 影响ID | 严重度 | 问题 | 答案 | 决策人 | 日期 | 状态 |
|---|---|---|---|---|---|---|---|
| Q-INGEST-01 | REQ-INGEST-01 | 高 | 服务部署位置（目标环境内或独立集群）与运行形态 | 未提供；G1 前置确认项 | 项目方 | 未指定 | 待确认 |
| Q-INGEST-02 | REQ-INGEST-06 | 高 | 元数据库与对象存储的选型、容量与留存期 | 沿用现有 PostgreSQL 与 S3 兼容存储；留存期初值 7 天 | 项目方 | 2026-11-24 | 已确认 |
| Q-INGEST-03 | REQ-INGEST-08 | 高 | 认证方式与凭据来源（与 Q-PROBE-04 同源） | 待确认 | 项目方 | 未指定 | 待确认 |
| Q-INGEST-04 | REQ-INGEST-01 | 中 | 多租户与环境隔离要求 | 未提供；暂按实例标识分区，隔离策略待确认 | 项目方 | 未指定 | 待确认 |
| Q-INGEST-05 | REQ-INGEST-04 | 中 | 证据包是否需要静态加密与密钥管理方式 | 未提供 | 项目方 | 未指定 | 待确认 |
| Q-INGEST-06 | REQ-INGEST-05 | 中 | 查询调用方与权限模型 | 未提供；暂按查询权限一项控制 | 项目方 | 未指定 | 待确认 |
| Q-INGEST-07 | REQ-INGEST-07 | 中 | 单实例并发 4 与批次 5 MB 是否匹配目标环境 | 按初值确认：并发 4、批次 5 MB | 项目方 | 2026-11-24 | 已确认 |

#### <a id="spec-unit-traceability-links"></a>明细：unit:traceability.links
<!-- unit:traceability.links -->
| 来源ID@文档版本 | 目标ID@文档版本 | 关系 | 状态 |
|---|---|---|---|
| SRC-M1-SPEC@v1 | REQ-INGEST-01@v0.1, OBJ-INGEST-01@v0.1, RULE-INGEST-01@v0.1, RULE-INGEST-05@v0.1, RULE-INGEST-12@v0.1, BDD-INGEST-01@v0.1, BDD-INGEST-02@v0.1, BDD-INGEST-05@v0.1, TCOND-INGEST-01@v0.1, TCOND-INGEST-02@v0.1, TCOND-INGEST-05@v0.1, REQ-INGEST-02@v0.1, OBJ-INGEST-02@v0.1, RULE-INGEST-02@v0.1, RULE-INGEST-03@v0.1, BDD-INGEST-03@v0.1, BDD-INGEST-04@v0.1, TCOND-INGEST-03@v0.1, TCOND-INGEST-04@v0.1, REQ-INGEST-03@v0.1, OBJ-INGEST-03@v0.1, RULE-INGEST-04@v0.1, BDD-INGEST-09@v0.1, TCOND-INGEST-09@v0.1, REQ-INGEST-04@v0.1, OBJ-INGEST-04@v0.1, RULE-INGEST-06@v0.1, RULE-INGEST-07@v0.1, BDD-INGEST-13@v0.1, BDD-INGEST-14@v0.1, TCOND-INGEST-13@v0.1, TCOND-INGEST-14@v0.1, REQ-INGEST-05@v0.1, OBJ-INGEST-05@v0.1, RULE-INGEST-11@v0.1, BDD-INGEST-11@v0.1, TCOND-INGEST-11@v0.1, REQ-INGEST-06@v0.1, OBJ-INGEST-06@v0.1, RULE-INGEST-10@v0.1, BDD-INGEST-10@v0.1, TCOND-INGEST-10@v0.1, REQ-INGEST-07@v0.1, OBJ-INGEST-07@v0.1, RULE-INGEST-08@v0.1, RULE-INGEST-09@v0.1, BDD-INGEST-06@v0.1, BDD-INGEST-07@v0.1, BDD-INGEST-08@v0.1, TCOND-INGEST-06@v0.1, TCOND-INGEST-07@v0.1, TCOND-INGEST-08@v0.1, REQ-INGEST-08@v0.1, OBJ-INGEST-08@v0.1, RULE-INGEST-13@v0.1, BDD-INGEST-12@v0.1, TCOND-INGEST-12@v0.1, REQ-INGEST-09@v0.1, OBJ-INGEST-09@v0.1, RULE-INGEST-14@v0.1, BDD-INGEST-15@v0.1, TCOND-INGEST-15@v0.1 | 派生 | 候选 |
| SRC-M1-SW@v1 | REQ-INGEST-03@v0.1, OBJ-INGEST-03@v0.1, RULE-INGEST-04@v0.1, BDD-INGEST-09@v0.1, TCOND-INGEST-09@v0.1 | 派生 | 候选 |
| SRC-M1-M0@v1 | REQ-INGEST-09@v0.1, OBJ-INGEST-09@v0.1, RULE-INGEST-14@v0.1, BDD-INGEST-15@v0.1, TCOND-INGEST-15@v0.1 | 派生 | 候选 |

<!-- unit:changeHistory -->
| CHG ID | Run ID | 版本级别 | 前版本 | 当前版本 | 时间 | 目标分区 | 原因 | 回滚影响 | 用户确认 |
|---|---|---|---|---|---|---|---|---|---|
| CHG-M1-INGEST-REQ | RUN-M1-REQ-20261124 | MINOR | N/A | 0.1.0 | 2026-11-24 | 全部分区 | 形成 M1 接入侧需求候选，并按独立质检修正批次状态语义、节点更新与对象校验口径 | 文档候选，无实现可回滚 | 未确认 |
| CHG-M1-INGEST-CONFIRM | RUN-M1-CONFIRM-20261124 | MINOR | 0.1.0 | 0.2.0 | 2026-11-24 | unit:requirement.objectives、unit:scenario.bdd、unit:requirement.summary、unit:requirement.clarifications | 按项目方 M1 业务确认清单 18 项答复回填确认字段，并确认存储沿用现有 PostgreSQL 与 S3 兼容存储 | 候选文档，可回到 0.1.0 候选 | 已确认 |

## A6. 按需分区片段

### A6.1. 字段、数据与状态

#### <a id="spec-unit-requirement-data"></a>明细：unit:requirement.data
<!-- unit:requirement.data -->
| 字段ID | 需求ID | 变更类型 | 业务对象/实体引用 | 位置 | 中文名称 | 业务含义 | 业务类型/精度 | 值域/长度 | 是否必填 | 默认值 | 是否可见 | 是否可编辑 | 编辑时点 | 来源/基础资料过滤 | 数据范围/权限 | 是否参与计算 | 是否参与流程判断 | 下游影响 | 持久化/历史要求 | Evidence ID |
|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|
| FLD-INGEST-01 | REQ-INGEST-02 | 新增 | 证据事件 | 事件头 | 事件幂等键 | 唯一标识一条事件 | 字符串 UUID | 36 字符 | 是 | 无 | 是 | 否 | 接收时 | 上报值 | 实例范围 | 否 | 是 | 去重 | 持久化 | SRC-M1-SPEC |
| FLD-INGEST-02 | REQ-INGEST-03 | 新增 | 证据事件 | 事件头 | 节点键 | 标识同一活跃节点 | 字符串 | 128 字符 | 是 | 无 | 是 | 否 | 接收时 | 上报值 | 实例范围 | 否 | 是 | 最新状态更新 | 持久化 | SRC-M1-SPEC |
| FLD-INGEST-03 | REQ-INGEST-05 | 新增 | 证据事件 | 事件头 | 链路标识 | 关联标准 Trace | 字符串 | 32 至 64 字符或 TRACE_MISSING | 否 | TRACE_MISSING | 是 | 否 | 接收时 | 上报值 | 实例范围 | 否 | 是 | 查询条件 | 持久化 | SRC-M1-SW |
| FLD-INGEST-04 | REQ-INGEST-05 | 新增 | 证据事件 | 事件头 | 片段标识 | 关联 Span | 字符串 | 16 至 32 字符或 TRACE_MISSING | 否 | TRACE_MISSING | 是 | 否 | 接收时 | 上报值 | 实例范围 | 否 | 否 | 查询展示 | 持久化 | SRC-M1-SW |
| FLD-INGEST-05 | REQ-INGEST-05 | 新增 | 证据事件 | 事件头 | 实例标识 | 标识采集实例 | 字符串 | 64 字符 | 是 | 无 | 是 | 否 | 接收时 | 上报值 | 实例范围 | 否 | 是 | 查询与分区 | 持久化 | SRC-M1-SPEC |
| FLD-INGEST-06 | REQ-INGEST-05 | 新增 | 证据事件 | 事件头 | 事件类型 | 区分入口、方法、SQL、触发、导出与状态收敛 | 枚举 | 六个取值 | 是 | 无 | 是 | 否 | 接收时 | 上报值 | 实例范围 | 否 | 是 | 查询与展示 | 持久化 | SRC-M1-SPEC |
| FLD-INGEST-07 | REQ-INGEST-03 | 新增 | 证据事件 | 事件头 | 事件发生时间 | 采集侧发生时刻 | 时间戳 | 毫秒 | 是 | 无 | 是 | 否 | 接收时 | 上报值 | 实例范围 | 是 | 是 | 状态比较与排序 | 持久化 | SRC-M1-SPEC |
| FLD-INGEST-08 | REQ-INGEST-03 | 新增 | 证据事件 | 事件头 | 节点状态 | 节点在事件时刻的状态 | 枚举 | RUNNING、COMPLETED、UNKNOWN_END | 是 | 无 | 是 | 否 | 接收时 | 上报值 | 实例范围 | 否 | 是 | 最新状态判定 | 持久化 | SRC-M1-SPEC |
| FLD-INGEST-09 | REQ-INGEST-05 | 新增 | 证据事件 | 事件体 | 节点开始时间 | 节点开始时刻 | 时间戳 | 毫秒 | 否 | 无 | 是 | 否 | 接收时 | 上报值 | 实例范围 | 是 | 否 | 耗时呈现 | 持久化 | SRC-M1-SPEC |
| FLD-INGEST-10 | REQ-INGEST-05 | 新增 | 证据事件 | 事件体 | 已耗时 | 距开始的毫秒数 | 整数 | 0 至 2^53 | 否 | 无 | 是 | 否 | 接收时 | 上报值 | 实例范围 | 是 | 否 | 耗时呈现 | 持久化 | SRC-M1-SPEC |
| FLD-INGEST-11 | REQ-INGEST-05 | 新增 | 证据事件 | 事件体 | SQL 模板 | 不含参数值的 SQL 语句 | 字符串 | 2048 字符 | 否 | 无 | 是 | 否 | 接收时 | 上报值 | 实例范围 | 否 | 否 | 证据展示 | 持久化 | SRC-M1-SPEC |
| FLD-INGEST-12 | REQ-INGEST-04 | 新增 | 证据包 | 对象引用 | 对象键 | 定位证据包 | 字符串 | 512 字符 | 否 | 无 | 是 | 否 | 上传成功后 | 上报值 | 实例范围 | 否 | 是 | 下载 | 持久化 | SRC-M1-SPEC |
| FLD-INGEST-13 | REQ-INGEST-04 | 新增 | 证据包 | 对象引用 | 对象校验和 | 校验完整性 | 字符串 | 64 字符 | 是 | 无 | 是 | 否 | 上传时 | 计算与上报比对 | 实例范围 | 是 | 否 | 完整性校验 | 持久化 | SRC-M1-SPEC |
| FLD-INGEST-14 | REQ-INGEST-01 | 新增 | 证据批次 | 批次头 | 批次标识 | 标识一次上报 | 字符串 UUID | 36 字符 | 是 | 无 | 是 | 否 | 接收时 | 上报值 | 实例范围 | 否 | 是 | 批次幂等 | 持久化 | SRC-M1-SPEC |
| FLD-INGEST-15 | REQ-INGEST-01 | 新增 | 证据批次 | 批次头 | 批次状态 | 批次处理结果 | 枚举 | RECEIVED、PERSISTED、PARTIAL、REJECTED、EXPIRED | 是 | RECEIVED | 是 | 否 | 状态迁移时 | 服务端判定 | 实例范围 | 否 | 是 | 查询与对账 | 终态保留 | SRC-M1-SPEC |
| FLD-INGEST-16 | REQ-INGEST-09 | 新增 | 证据批次 | 批次头 | 接收时间 | 批次到达时刻 | 时间戳 | 毫秒 | 是 | 无 | 是 | 否 | 接收时 | 服务端时钟 | 实例范围 | 是 | 否 | 对账 | 持久化 | SRC-M1-SPEC |
| FLD-INGEST-17 | REQ-INGEST-09 | 新增 | 证据批次 | 批次头 | 丢失计数 | 采集侧上报的累计丢弃数 | 整数 | 0 至 2^53 | 否 | 0 | 是 | 否 | 接收时 | 上报值 | 实例范围 | 是 | 否 | 缺口对账 | 持久化 | SRC-M1-SPEC |
| FLD-INGEST-18 | REQ-INGEST-09 | 新增 | 证据批次 | 批次头 | 覆盖区间 | 采集侧数据覆盖时间范围 | 时间区间 | ISO 8601 | 否 | 无 | 是 | 否 | 接收时 | 上报值 | 实例范围 | 否 | 否 | 缺口对账 | 持久化 | SRC-M1-SPEC |
| FLD-INGEST-19 | REQ-INGEST-04 | 新增 | 证据包 | 证据包 | 导出包标识 | 标识一次触发对应的证据包 | 字符串 UUID | 36 字符 | 否 | 无 | 是 | 否 | 接收时 | 上报值 | 实例范围 | 否 | 是 | 证据包归组 | 持久化 | SRC-M1-SPEC |
| FLD-INGEST-20 | REQ-INGEST-06 | 新增 | 证据批次 | 留存 | 留存截止时间 | 到期清理的时间点 | 时间戳 | 毫秒 | 是 | 接收时间加留存期 | 是 | 否 | 接收时 | 服务端计算 | 实例范围 | 是 | 是 | 清理判定 | 持久化 | SRC-M1-SPEC |

#### <a id="spec-unit-requirement-coding"></a>明细：unit:requirement.coding
<!-- unit:requirement.coding -->
| 编码规则ID | 需求ID | 对象/字段引用 | 变更类型 | 生成时机 | 格式/前缀 | 流水与重置规则 | 是否允许手工修改 | 业务说明 | 已核验 | Evidence ID |
|---|---|---|---|---|---|---|---|---|---|---|
| COD-INGEST-01 | REQ-INGEST-01 | FLD-INGEST-14 | 新增 | 接收批次时 | 沿用上报的 UUID | 沿用上报值，不重新生成，不按日期重置 | 否 | 保证批次幂等与对账一致 | 是 | SRC-M1-SPEC |
| COD-INGEST-02 | REQ-INGEST-04 | FLD-INGEST-12 | 新增 | 对象写入时 | 实例标识、日期与导出包标识拼接 | 按实例每日分目录，不重置 | 否 | 便于定位与按前缀清理 | 是 | SRC-M1-SPEC |
| COD-INGEST-03 | REQ-INGEST-05 | 分页游标 | 新增 | 查询时 | 发生时间与记录序号的组合游标 | 无流水，不重置 | 否 | 保证翻页稳定 | 是 | SRC-M1-SPEC |

#### <a id="spec-unit-requirement-field-rules"></a>明细：unit:requirement.field-rules
<!-- unit:requirement.field-rules -->
| 字段规则ID | 需求ID | 字段引用 | 规则类别 | 触发时机 | 条件 | 规则说明 | 阻断/提示 | 可观察结果 | Evidence ID |
|---|---|---|---|---|---|---|---|---|---|
| FRULE-INGEST-01 | REQ-INGEST-01 | FLD-INGEST-14 | 唯一性 | 批次写入时 | batchId 已存在 | 复用首次结果，不新建批次 | 无 | 批次记录只有一条 | SRC-M1-SPEC |
| FRULE-INGEST-02 | REQ-INGEST-02 | FLD-INGEST-01 | 唯一性 | 事件写入时 | eventId 已存在 | 跳过并计入跳过计数 | 无 | 事件记录不重复 | SRC-M1-SPEC |
| FRULE-INGEST-03 | REQ-INGEST-03 | FLD-INGEST-08 | 状态推进 | 事件落库时 | occurredAt 不早于当前最新时间 | 更新最新状态并按需追加历史行 | 无 | 最新状态与历史行一致 | SRC-M1-SPEC |
| FRULE-INGEST-04 | REQ-INGEST-01 | FLD-INGEST-15 | 状态迁移 | 处理结束或清理时 | 状态迁移合法 | 只允许前向迁移 | 阻断非法迁移 | 状态不回退 | SRC-M1-SPEC |
| FRULE-INGEST-05 | REQ-INGEST-06 | FLD-INGEST-20 | 计算 | 批次接收时 | 留存期已配置 | 留存截止时间等于接收时间加留存期 | 无 | 到期可查 | SRC-M1-SPEC |

#### <a id="spec-unit-requirement-field-linkages"></a>明细：unit:requirement.field-linkages
<!-- unit:requirement.field-linkages -->
| 联动规则ID | 需求ID | 触发字段引用 | 触发条件 | 影响字段引用 | 联动行为 | 失败/循环保护要求 | 可观察结果 | Evidence ID |
|---|---|---|---|---|---|---|---|---|
| LINK-INGEST-01 | REQ-INGEST-01 | FLD-INGEST-15 | 批次转入终态 | FLD-INGEST-16 | 记录接收时间与终态时间 | 终态写入一次，重复请求不覆盖 | 时间与状态一致 | SRC-M1-SPEC |
| LINK-INGEST-02 | REQ-INGEST-06 | FLD-INGEST-20 | 到达留存截止时间 | FLD-INGEST-15 | 置 EXPIRED 并删除对象，清理计数递增 | 删除失败不影响状态迁移，记录失败计数并重试下个周期 | 状态与对象一致性可核对 | SRC-M1-SPEC |
| LINK-INGEST-03 | REQ-INGEST-04 | FLD-INGEST-14 | 批次含对象引用 | FLD-INGEST-12 | 校验引用对象存在后才置 PERSISTED | 对象不存在时该事件计为失败，批次置 PARTIAL | 批次状态与失败项一致 | SRC-M1-SPEC |

#### <a id="spec-unit-requirement-state-operations"></a>明细：unit:requirement.state-operations
<!-- unit:requirement.state-operations -->
| 状态规则ID | 需求ID | 当前状态 | 操作 | 允许角色 | 前置条件 | 目标状态 | 禁止/异常结果 | 审计要求 | Evidence ID |
|---|---|---|---|---|---|---|---|---|---|
| ST-INGEST-01 | REQ-INGEST-01 | 无 | 批次到达并通过认证 | 上报方 | 凭据有效 | RECEIVED | 未认证不得进入 RECEIVED | 接收留痕 | SRC-M1-SPEC |
| ST-INGEST-02 | REQ-INGEST-01 | RECEIVED | 全部事件落库 | 系统 | 校验通过 | PERSISTED | 有失败项时不得置 PERSISTED | 状态迁移留痕 | SRC-M1-SPEC |
| ST-INGEST-03 | REQ-INGEST-01 | RECEIVED | 部分事件失败 | 系统 | 至少一条合法事件 | PARTIAL | 全部失败时不得置 PARTIAL | 状态迁移留痕 | SRC-M1-SPEC |
| ST-INGEST-04 | REQ-INGEST-01 | RECEIVED | 批头校验失败、超时或存储不可用 | 系统 | 已记录 batchId | REJECTED | 不得留下事件记录 | 拒收原因留痕 | SRC-M1-SPEC |
| ST-INGEST-05 | REQ-INGEST-06 | PERSISTED、PARTIAL、REJECTED | 到达留存截止时间 | 系统 | 留存期已配置 | EXPIRED | RECEIVED 不得直接转 EXPIRED | 清理留痕 | SRC-M1-SPEC |
| ST-INGEST-06 | REQ-INGEST-02 | 任意批次态 | 同 batchId 重发 | 上报方 | 凭据有效 | 保持原状态 | 不得新建批次或重置状态 | 重发留痕 | SRC-M1-SPEC |
| ST-INGEST-07 | REQ-INGEST-06 | EXPIRED | 任意写入或下载 | 系统 | 无 | 保持 EXPIRED | 不得回退到可下载状态 | 拒绝留痕 | SRC-M1-SPEC |

#### <a id="spec-unit-domain-metadata"></a>明细：unit:domain.metadata
<!-- unit:domain.metadata -->
| Design ID | 变更类型 | 实体ID | 位置 | 元数据标识 | 名称 | 表单/字段编码 | 类型 | 必填 | 默认值 | 权限 | 已核验 | Evidence ID |
|---|---|---|---|---|---|---|---|---|---|---|---|---|
| N/A | 不适用 | N/A | N/A | N/A | 无平台元数据变更：本 Unit 为独立服务与接口，不新增单据或字段 | N/A | N/A | 否 | N/A | N/A | 是 | SRC-M1-SPEC |

### A6.3. 系统交互与接口

#### <a id="spec-unit-contract-catalog"></a>明细：unit:contract.catalog
<!-- unit:contract.catalog -->
| Contract ID | 需求ID | Design ID | 类型 | 接口名称 | 接口用途 | 调用方向 | 对接方式 | 数据流向 | 调用方 | 提供方 | 版本/兼容策略 | 认证与授权依据 | 幂等控制 | 异常处理方案 | 超时/重试/限流 | 审计/关联ID | Evidence ID |
|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|
| CTR-INGEST-01 | REQ-INGEST-01 | N/A | HTTP | 证据批次接收 | 接收事件与对象引用并持久化 | 入站，采集侧调用本服务 | HTTPS 与 JSON 批次 | 采集侧到接入侧单向 | PDA-PROBE | PDA-INGEST | v1，新增字段向后兼容 | 上报权限；凭据方式待确认，见 Q-INGEST-03 | batchId 与 eventId 双重幂等 | 校验失败回 REJECTED，存储失败整批回滚 | 单批处理上限 30 秒，体积上限 5 MB，并发上限 4 | batchId 与 eventId | SRC-M1-SPEC |
| CTR-INGEST-02 | REQ-INGEST-05 | N/A | HTTP | 证据查询 | 按条件查询批次与事件 | 入站，查询方调用本服务 | HTTPS 与 JSON | 接入侧到查询方单向 | 运维值班人员 | PDA-INGEST | v1，新增过滤条件向后兼容 | 查询权限 | 只读 | 条件非法回 BAD_QUERY | 单次查询上限 10 秒，分页上限 500 条 | traceId 与 batchId | SRC-M1-SPEC |
| CTR-INGEST-03 | REQ-INGEST-04 | N/A | HTTP | 证据包上传与下载 | 接收证据包对象并支持授权下载 | 双向，采集侧上传，查询方下载 | HTTPS 二进制流 | 双向 | PDA-PROBE 与运维值班人员 | PDA-INGEST | v1，对象键与校验和稳定 | 上传需上报权限，下载需查询权限 | 对象键与校验和决定是否重复写入 | 校验失败回 400，超限回 413 | 连接超时 5 秒、读取超时 60 秒，单对象上限 200 MB | objectKey 与调用方标识 | SRC-M1-SPEC |

#### <a id="spec-unit-contract-operations"></a>明细：unit:contract.operations
<!-- unit:contract.operations -->
| Contract ID | Operation ID | 类型 | 方法/事件 | 路径/主题 | 操作语义 | 请求模型引用 | 响应模型引用 | 错误模型引用 | 成功条件 | 重复/部分成功结果 | Evidence ID |
|---|---|---|---|---|---|---|---|---|---|---|---|
| CTR-INGEST-01 | OP-INGEST-01 | HTTP | POST | /evidence/batches | 接收一批证据事件与对象引用 | MOD-INGEST-BATCH | MOD-INGEST-RESULT | contract.errors | 批次进入 PERSISTED | 重复 batchId 返回首次结果；部分失败返回 PARTIAL | SRC-M1-SPEC |
| CTR-INGEST-02 | OP-INGEST-02 | HTTP | GET | /evidence | 按条件查询批次与事件 | MOD-INGEST-QUERY | MOD-INGEST-LIST | contract.errors | 返回匹配记录与游标 | 无匹配返回空列表 | SRC-M1-SPEC |
| CTR-INGEST-03 | OP-INGEST-03 | HTTP | PUT | /evidence/objects/{objectKey} | 上传证据包对象 | MOD-INGEST-OBJ | MOD-INGEST-RESULT | contract.errors | 对象写入且校验和一致 | 同键同校验和返回成功不重复写入 | SRC-M1-SPEC |
| CTR-INGEST-03 | OP-INGEST-04 | HTTP | GET | /evidence/objects/{objectKey} | 下载证据包对象 | N/A | MOD-INGEST-OBJ | contract.errors | 返回对象流并留审计 | 未授权返回 403，已过期返回 400 | SRC-M1-SPEC |

#### <a id="spec-unit-contract-fields"></a>明细：unit:contract.fields
<!-- unit:contract.fields -->
| Contract ID | 模型ID | 方向 | 对端字段/路径 | 对端字段含义 | 本地业务对象 | 本地字段引用 | 类型/格式 | 必填/默认值 | 枚举/范围/长度 | 转换/映射规则 | 空值/异常处理 | 敏感/脱敏 | 版本兼容影响 | Evidence ID |
|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|
| CTR-INGEST-01 | MOD-INGEST-BATCH | 入站 | batchId | 批次标识 | 证据批次 | FLD-INGEST-14 | 字符串 | 必填 | 36 字符 | 原样存储 | 缺失回 BAD_BATCH | 否 | 无 | SRC-M1-SPEC |
| CTR-INGEST-01 | MOD-INGEST-BATCH | 入站 | instanceId | 实例标识 | 证据批次 | FLD-INGEST-05 | 字符串 | 必填 | 64 字符 | 原样存储 | 缺失回 BAD_BATCH | 否 | 无 | SRC-M1-SPEC |
| CTR-INGEST-01 | MOD-INGEST-BATCH | 入站 | exportId | 导出包标识 | 证据包 | FLD-INGEST-19 | 字符串 | 可空 | 36 字符 | 原样存储 | 空值省略 | 否 | 无 | SRC-M1-SPEC |
| CTR-INGEST-01 | MOD-INGEST-BATCH | 入站 | events[].eventId | 事件幂等键 | 证据事件 | FLD-INGEST-01 | 字符串 | 必填 | UUID | 原样存储 | 缺失该事件计为失败 | 否 | 无 | SRC-M1-SPEC |
| CTR-INGEST-01 | MOD-INGEST-BATCH | 入站 | events[].nodeId | 节点键 | 证据事件 | FLD-INGEST-02 | 字符串 | 必填 | 128 字符 | 原样存储 | 缺失该事件计为失败 | 否 | 无 | SRC-M1-SPEC |
| CTR-INGEST-01 | MOD-INGEST-BATCH | 入站 | events[].traceId | 链路标识 | 证据事件 | FLD-INGEST-03 | 字符串 | 可空 | 32 至 64 字符或 TRACE_MISSING | 原样存储 | 空值写 TRACE_MISSING | 否 | 无 | SRC-M1-SW |
| CTR-INGEST-01 | MOD-INGEST-BATCH | 入站 | events[].spanId | 片段标识 | 证据事件 | FLD-INGEST-04 | 字符串 | 可空 | 16 至 32 字符或 TRACE_MISSING | 原样存储 | 空值写 TRACE_MISSING | 否 | 无 | SRC-M1-SW |
| CTR-INGEST-01 | MOD-INGEST-BATCH | 入站 | events[].eventType | 事件类型 | 证据事件 | FLD-INGEST-06 | 枚举 | 必填 | 六个取值 | 原样存储 | 非法值该事件计为失败 | 否 | 新增枚举值需兼容 | SRC-M1-SPEC |
| CTR-INGEST-01 | MOD-INGEST-BATCH | 入站 | events[].occurredAt | 事件发生时间 | 证据事件 | FLD-INGEST-07 | 时间戳 | 必填 | 毫秒 | 原样存储 | 缺失该事件计为失败 | 否 | 无 | SRC-M1-SPEC |
| CTR-INGEST-01 | MOD-INGEST-BATCH | 入站 | events[].status | 节点状态 | 证据事件 | FLD-INGEST-08 | 枚举 | 必填 | RUNNING、COMPLETED、UNKNOWN_END | 原样存储 | 非法值该事件计为失败 | 否 | 新增枚举值需兼容 | SRC-M1-SPEC |
| CTR-INGEST-01 | MOD-INGEST-BATCH | 入站 | events[].payloadRef | 对象存储键 | 证据包 | FLD-INGEST-12 | 字符串 | 可空 | 512 字符 | 校验对象存在后存储 | 对象不存在该事件计为失败 | 否 | 无 | SRC-M1-SPEC |
| CTR-INGEST-01 | MOD-INGEST-BATCH | 入站 | events[].checksum | 对象校验和 | 证据包 | FLD-INGEST-13 | 字符串 | 可空 | 64 字符 | 与对象比对 | 不一致该事件计为失败 | 否 | 无 | SRC-M1-SPEC |
| CTR-INGEST-01 | MOD-INGEST-BATCH | 入站 | events[].sqlTemplate | SQL 模板 | 证据事件 | FLD-INGEST-11 | 字符串 | 可空 | 2048 字符 | 原样存储，不接收参数值 | 空值省略 | 是 | 无 | SRC-M1-SPEC |
| CTR-INGEST-01 | MOD-INGEST-BATCH | 入站 | lostCount | 丢失计数 | 证据批次 | FLD-INGEST-17 | 整数 | 可空 | 非负 | 原样存储 | 空值写 0 | 否 | 无 | SRC-M1-SPEC |
| CTR-INGEST-01 | MOD-INGEST-BATCH | 入站 | coverageRange | 覆盖区间 | 证据批次 | FLD-INGEST-18 | 时间区间 | 可空 | ISO 8601 | 原样存储 | 空值省略 | 否 | 无 | SRC-M1-SPEC |
| CTR-INGEST-01 | MOD-INGEST-RESULT | 出站 | batchId | 批次标识 | 证据批次 | FLD-INGEST-14 | 字符串 | 必填 | 36 字符 | 原样回显 | 无 | 否 | 无 | SRC-M1-SPEC |
| CTR-INGEST-01 | MOD-INGEST-RESULT | 出站 | batchStatus | 批次状态 | 证据批次 | FLD-INGEST-15 | 枚举 | 必填 | PERSISTED、PARTIAL、REJECTED | 服务端判定后回显 | 无 | 否 | 新增枚举值需兼容 | SRC-M1-SPEC |
| CTR-INGEST-01 | MOD-INGEST-RESULT | 出站 | acceptedCount | 已接收事件数 | 证据批次 | FLD-INGEST-01 | 整数 | 必填 | 非负 | 落库成功的事件数 | 无 | 否 | 无 | SRC-M1-SPEC |
| CTR-INGEST-01 | MOD-INGEST-RESULT | 出站 | skippedCount | 跳过事件数 | 证据事件 | FLD-INGEST-01 | 整数 | 可空 | 非负 | 重复 eventId 的条数 | 空值写 0 | 否 | 新增字段向后兼容 | SRC-M1-SPEC |
| CTR-INGEST-01 | MOD-INGEST-RESULT | 出站 | rejectedEvents[] | 失败事件列表 | 证据事件 | FLD-INGEST-01 | 数组 | 可空 | 含 eventId 与原因 | PARTIAL 时列出 | 空数组表示无失败项 | 否 | 新增字段向后兼容 | SRC-M1-SPEC |
| CTR-INGEST-02 | MOD-INGEST-QUERY | 入站 | instanceId | 实例标识 | 证据批次 | FLD-INGEST-05 | 字符串 | 可空 | 64 字符 | 等值过滤 | 空值不过滤 | 否 | 无 | SRC-M1-SPEC |
| CTR-INGEST-02 | MOD-INGEST-QUERY | 入站 | traceId | 链路标识 | 证据事件 | FLD-INGEST-03 | 字符串 | 可空 | 32 至 64 字符 | 等值过滤 | 空值不过滤 | 否 | 无 | SRC-M1-SW |
| CTR-INGEST-02 | MOD-INGEST-QUERY | 入站 | nodeId | 节点键 | 证据事件 | FLD-INGEST-02 | 字符串 | 可空 | 128 字符 | 等值过滤 | 空值不过滤 | 否 | 无 | SRC-M1-SPEC |
| CTR-INGEST-02 | MOD-INGEST-QUERY | 入站 | batchStatus | 批次状态 | 证据批次 | FLD-INGEST-15 | 枚举 | 可空 | 五个取值 | 等值过滤 | 空值不过滤 | 否 | 无 | SRC-M1-SPEC |
| CTR-INGEST-02 | MOD-INGEST-QUERY | 入站 | from | 起始时间 | 证据事件 | FLD-INGEST-07 | 时间戳 | 可空 | 毫秒 | 发生时间下限 | 空值不设下限 | 否 | 无 | SRC-M1-SPEC |
| CTR-INGEST-02 | MOD-INGEST-QUERY | 入站 | to | 截止时间 | 证据事件 | FLD-INGEST-07 | 时间戳 | 可空 | 毫秒 | 发生时间上限 | 空值不设上限 | 否 | 无 | SRC-M1-SPEC |
| CTR-INGEST-02 | MOD-INGEST-QUERY | 入站 | cursor | 分页游标 | 查询结果 | COD-INGEST-03 | 字符串 | 可空 | 组合游标 | 从游标处继续 | 非法游标回 BAD_QUERY | 否 | 无 | SRC-M1-SPEC |
| CTR-INGEST-02 | MOD-INGEST-QUERY | 入站 | limit | 每页条数 | 查询结果 | COD-INGEST-03 | 整数 | 可空，默认 100 | 1 至 500 | 超过 500 回 BAD_QUERY | 空值取默认 | 否 | 无 | SRC-M1-SPEC |
| CTR-INGEST-02 | MOD-INGEST-LIST | 出站 | items[] | 记录列表 | 证据事件 | FLD-INGEST-01 | 数组 | 必填 | 含批次与事件字段 | 按发生时间倒序 | 无匹配返回空数组 | 否 | 新增字段向后兼容 | SRC-M1-SPEC |
| CTR-INGEST-02 | MOD-INGEST-LIST | 出站 | nextCursor | 下一页游标 | 查询结果 | COD-INGEST-03 | 字符串 | 可空 | 组合游标 | 末页为空 | 无 | 否 | 无 | SRC-M1-SPEC |
| CTR-INGEST-02 | MOD-INGEST-LIST | 出站 | total | 匹配总数 | 查询结果 | COD-INGEST-03 | 整数 | 必填 | 非负 | 精确计数 | 无 | 否 | 无 | SRC-M1-SPEC |
| CTR-INGEST-02 | MOD-INGEST-LIST | 出站 | gap | 缺口提示 | 证据批次 | FLD-INGEST-18 | 字符串 | 可空 | 文本 | 由覆盖区间与丢失计数生成 | 无缺口时不返回该键 | 否 | 无 | SRC-M1-SPEC |
| CTR-INGEST-03 | MOD-INGEST-OBJ | 入站 | objectKey | 对象键 | 证据包 | FLD-INGEST-12 | 字符串 | 必填 | 512 字符 | 路径参数原样存储 | 缺失回 BAD_BATCH | 否 | 无 | SRC-M1-SPEC |
| CTR-INGEST-03 | MOD-INGEST-OBJ | 入站 | checksum | 对象校验和 | 证据包 | FLD-INGEST-13 | 字符串 | 必填 | 64 字符 | 计算后比对 | 不一致回 CHECKSUM_MISMATCH | 否 | 无 | SRC-M1-SPEC |
| CTR-INGEST-03 | MOD-INGEST-OBJ | 入站 | contentLength | 对象字节数 | 证据包 | FLD-INGEST-13 | 整数 | 必填 | 0 至 209715200 | 超过上限回 OBJECT_TOO_LARGE | 缺失回 BAD_BATCH | 否 | 无 | SRC-M1-SPEC |
| CTR-INGEST-03 | MOD-INGEST-OBJ | 出站 | objectStream | 对象字节流 | 证据包 | FLD-INGEST-12 | 二进制流 | 必填 | 无 | 授权后返回 | 无权限回 FORBIDDEN | 否 | 无 | SRC-M1-SPEC |

#### <a id="spec-unit-contract-errors"></a>明细：unit:contract.errors
<!-- unit:contract.errors -->
| Contract ID | Operation ID | Error ID | HTTP/协议状态 | 业务错误码 | 触发条件 | 用户提示 | 可重试 | 调用方处理 | 日志/关联ID | Evidence ID |
|---|---|---|---|---|---|---|---|---|---|---|
| CTR-INGEST-01 | OP-INGEST-01 | ERR-INGEST-01 | 400 | BAD_BATCH | 批头或事件字段非法、枚举非法 | 批次校验失败 | 否 | 修正后重发；采集侧丢弃并计数 | batchId | SRC-M1-SPEC |
| CTR-INGEST-01 | OP-INGEST-01 | ERR-INGEST-02 | 401 | UNAUTHENTICATED | 凭据缺失或无效 | 未认证 | 否 | 停止上报并计数 | batchId | SRC-M1-SPEC |
| CTR-INGEST-01 | OP-INGEST-01 | ERR-INGEST-03 | 403 | FORBIDDEN | 凭据有效但无上报权限 | 无权限 | 否 | 停止上报并告警 | batchId | SRC-M1-SPEC |
| CTR-INGEST-01 | OP-INGEST-01 | ERR-INGEST-04 | 413 | BATCH_TOO_LARGE | 批次超过 5 MB | 批次过大 | 否 | 拆批后重发一次 | batchId | SRC-M1-SPEC |
| CTR-INGEST-01 | OP-INGEST-01 | ERR-INGEST-05 | 429 | OVERLOAD | 并发超过 4 | 过载，稍后重试 | 是 | 退避后重发 | batchId | SRC-M1-SPEC |
| CTR-INGEST-01 | OP-INGEST-01 | ERR-INGEST-06 | 503 | STORAGE_UNAVAILABLE | 存储不可用或处理超过 30 秒 | 接入侧暂不可用 | 是 | 本地保留并按退避重试 | batchId | SRC-M1-SPEC |
| CTR-INGEST-02 | OP-INGEST-02 | ERR-INGEST-07 | 400 | BAD_QUERY | 条件非法、游标非法或超过 10 秒 | 查询条件无效 | 否 | 调整条件后重试 | traceId | SRC-M1-SPEC |
| CTR-INGEST-02 | OP-INGEST-02 | ERR-INGEST-08 | 401 | UNAUTHENTICATED | 凭据缺失或无效 | 未认证 | 否 | 重新取得凭据 | traceId | SRC-M1-SPEC |
| CTR-INGEST-02 | OP-INGEST-02 | ERR-INGEST-09 | 403 | FORBIDDEN | 无查询权限 | 无权限 | 否 | 申请授权 | traceId | SRC-M1-SPEC |
| CTR-INGEST-03 | OP-INGEST-03 | ERR-INGEST-10 | 400 | CHECKSUM_MISMATCH | 上传校验和与内容不符 | 对象校验失败 | 否 | 重新生成证据包后重传 | objectKey | SRC-M1-SPEC |
| CTR-INGEST-03 | OP-INGEST-03 | ERR-INGEST-11 | 400 | SENSITIVE_CONTENT | 对象命中敏感模式 | 内含敏感内容 | 否 | 丢弃该证据包并告警 | objectKey | SRC-M1-SPEC |
| CTR-INGEST-03 | OP-INGEST-03 | ERR-INGEST-12 | 413 | OBJECT_TOO_LARGE | 单个对象超过 200 MB | 对象过大 | 否 | 缩小录制窗口后重传 | objectKey | SRC-M1-SPEC |
| CTR-INGEST-03 | OP-INGEST-04 | ERR-INGEST-13 | 400 | OBJECT_EXPIRED | 对象已过期或不存在 | 对象不可用 | 否 | 记录缺失，不再重试 | objectKey | SRC-M1-SPEC |
| CTR-INGEST-03 | OP-INGEST-04 | ERR-INGEST-14 | 403 | FORBIDDEN | 无查询权限 | 无权限 | 否 | 申请授权 | 调用方标识 | SRC-M1-SPEC |

#### <a id="spec-unit-requirement-sequence-diagram"></a>明细：unit:requirement.sequence-diagram
<!-- unit:requirement.sequence-diagram -->

```mermaid
sequenceDiagram
    participant P as 采集侧
    participant I as 接入服务
    participant D as 元数据库
    participant S as 对象存储
    participant Q as 查询方
    P->>I: REQ-INGEST-04 上传证据包与校验和
    alt BDD-INGEST-14 校验通过
        I->>S: RULE-INGEST-06 写入对象
        S-->>I: 写入成功
        I-->>P: 成功
    else ERR-INGEST-10 或 ERR-INGEST-11 校验和或敏感内容不符
        I-->>P: 400，拒绝写入
    else ERR-INGEST-12 超过 200 MB
        I-->>P: 413，拒绝写入
    end
    P->>I: REQ-INGEST-01 提交批次
    alt BDD-INGEST-12 未认证或无权限
        I-->>P: 401 或 403
    else BDD-INGEST-03 批次键已存在
        I-->>P: 返回首次结果
    else BDD-INGEST-02 校验失败
        I->>D: RULE-INGEST-01 写入 REJECTED 记录且事件数为 0
        I-->>P: 400 BAD_BATCH
    else ERR-INGEST-04 或 ERR-INGEST-05 并发或体积超限
        I-->>P: 429 或 413
    else BDD-INGEST-01 正常处理
        I->>D: RULE-INGEST-03 与 RULE-INGEST-04 去重并更新节点状态
        alt 全部成功
            I-->>P: PERSISTED 与已接收计数
        else BDD-INGEST-05 部分失败
            I-->>P: PARTIAL 与失败事件列表
        end
    end
    Q->>I: REQ-INGEST-05 查询或下载
    alt BDD-INGEST-11 有查询权限
        I->>D: RULE-INGEST-11 读取记录
        I-->>Q: 记录与分页游标
    else ERR-INGEST-09 无权限
        I-->>Q: 403
    end
```

### A6.4. 复杂流程

#### <a id="spec-unit-requirement-processes"></a>明细：unit:requirement.processes
<!-- unit:requirement.processes -->
| 流程ID | 需求ID | 流程类型 | 触发 | 角色动作 | 系统处理 | 状态变化 | 下游影响 | 可观察结果 |
|---|---|---|---|---|---|---|---|---|
| FLOW-INGEST-01 | REQ-INGEST-01 | 接收 | 批次到达 | 上报方提交批次 | 认证、校验、去重、落库 | 无到 RECEIVED 再到 PERSISTED、PARTIAL 或 REJECTED | 查询可见 | 批次状态与计数可查 |
| FLOW-INGEST-02 | REQ-INGEST-03 | 更新 | 事件落库 | 无 | 按节点键与发生时间更新最新状态并追加历史 | 节点最新状态变化 | 查询可见 | 最新状态与历史行一致 |
| FLOW-INGEST-03 | REQ-INGEST-04 | 对象 | 证据包上传或下载 | 上报方上传、查询方下载 | 校验和比对、敏感扫描、存储写入、授权下载与审计 | 对象写入或读取 | 证据包可取回 | 对象键与审计记录可查 |
| FLOW-INGEST-04 | REQ-INGEST-06 | 清理 | 清理周期到达 | 无 | 到期批次置 EXPIRED 并删除对象 | 终态到 EXPIRED | 存储释放 | 清理计数与状态可查 |
| FLOW-INGEST-05 | REQ-INGEST-05 | 查询 | 查询请求到达 | 查询方提交条件 | 过滤、排序、分页 | 无状态变化 | 无 | 记录、游标与总数可核对 |

#### <a id="spec-unit-requirement-flowchart"></a>明细：unit:requirement.flowchart
<!-- unit:requirement.flowchart -->

```mermaid
flowchart TD
    A["批次到达 REQ-INGEST-01"] --> B{"认证与权限 RULE-INGEST-13"}
    B -->|未认证或无权限 ERR-INGEST-02| B1["返回 401 或 403"]
    B -->|通过| C{"batchId 已存在 RULE-INGEST-02"}
    C -->|是 BDD-INGEST-03| C1["返回首次结果"]
    C -->|否| D{"体积与并发 RULE-INGEST-08"}
    D -->|超过 5 MB ERR-INGEST-04| D1["返回 413"]
    D -->|并发超过 4 ERR-INGEST-05| D2["返回 429"]
    D -->|通过| E{"批头校验 RULE-INGEST-01"}
    E -->|失败 ERR-INGEST-01| E1["写入 REJECTED 且事件数为 0"]
    E -->|通过| F["逐条校验事件 RULE-INGEST-05"]
    F --> G{"eventId 已存在 RULE-INGEST-03"}
    G -->|是| G1["跳过并计数"]
    G -->|否| H["按 nodeId 与 occurredAt 更新状态 RULE-INGEST-04"]
    H --> I{"存储写入 RULE-INGEST-12"}
    I -->|失败或超时 ERR-INGEST-06| I1["整批回滚并返回 503"]
    I -->|成功| J{"是否存在失败事件"}
    J -->|否 BDD-INGEST-01| K["PERSISTED ST-INGEST-02"]
    J -->|是 BDD-INGEST-05| L["PARTIAL 并返回失败列表 ST-INGEST-03"]
    K --> M["计数更新 RULE-INGEST-14"]
    L --> M
    E1 --> M
    M --> N["结束"]
    C1 --> N
    D1 --> N
    D2 --> N
    I1 --> N
    O["清理周期到达 REQ-INGEST-06"] --> P{"超过留存期且状态可清理 RULE-INGEST-10"}
    P -->|是 BDD-INGEST-10| Q["置 EXPIRED 并删除对象 ST-INGEST-05"]
    P -->|否| R["跳过"]
    Q --> S["结束"]
    R --> S
    T["查询请求 REQ-INGEST-05"] --> U{"条件与游标合法 RULE-INGEST-11"}
    U -->|否 ERR-INGEST-07| V["返回 400 BAD_QUERY"]
    U -->|是 BDD-INGEST-11| W["返回记录与游标"]
    V --> X["结束"]
    W --> X
```
