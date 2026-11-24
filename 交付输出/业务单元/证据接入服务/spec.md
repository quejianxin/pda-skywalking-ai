---
schemaVersion: "5.0"
specSetId: "SPECSET-PDA-COSMIC7"
specSetVersion: "0.1.0"
unitId: "PDA-INGEST"
unitType: "API"
version: "0.2.3"
previousVersion: "0.2.2"
changeLevel: "PATCH"
status: "DRAFT"
title: "证据接入服务"
owner: "监控工程维护方"
acceptanceOwner: "项目方"
contextRef: "CTX-PROJECT"
sharedRefs: "N/A"
baselineState: "N/A"
---

# Spec：证据接入服务

> 状态 `DRAFT`。本文件已按 Unit Spec 模板补齐需求分区并登记进 `manifest.md`。项目方已于 2026-11-24 答复 M1 业务确认清单 18 项，存储沿用现有 PostgreSQL 与 S3 兼容存储（`CONFIRM-M1-03`）。项目方 2026-11-24 书面确认：G1 只覆盖本地 Docker 合成（`CONFIRM-M1-04`），真实苍穹版本/补丁、部署位置与运行形态结转 G2，风险接受记录 `EVD-M1-G1-RISK-ACCEPT`（批准人=项目方，责任人=监控工程维护方，期限=G2 设计评审前）；租户隔离按单租户假设（`Q-INGEST-04`），接入端按单租户部署与数据模型设计，多租户能力不在 M1 范围；鉴权为 G2 设计输入，不在 G1 验收范围，上传 `401`/`403` 接口约定保留（`Q-INGEST-03`）。本文件不声明 G1 已通过。

| 项目 | 内容来源 |
|---|---|
| 文档 ID、版本、状态 | 本文 frontmatter 的 unitId、version、status |
| 负责人 / 评审人 | 负责人：监控工程维护方；验收负责人：项目方；评审记录见第 10 章 |
| 更新日期 | 2026-11-24（0.2.2 按第二轮独立需求质检结论加固；确认字段沿用 2026-11-24 项目方答复） |
| 对应计划 | 未生成 `plan.md`；进入设计阶段后派生 |

## 0. 概述与核心逻辑

### 0.1 一句话说明

监控工程维护方在服务端部署证据接入服务后，接收采集侧上报的证据批次与证据包，校验并持久化事件，按节点键更新节点状态，提供按时间、实例、链路与批次状态的查询，并按留存期限清理；服务不可用时对上报方返回失败，由采集侧本地保留后补传。

### 0.2 系统全景

参与方：采集侧 `PDA-PROBE`（上报方）、本服务（接入与查询）、元数据库（事件与批次记录）、S3 兼容对象存储（证据包）、查询调用方（运维值班人员经接口查询）。本轮新增本服务，不修改 OAP、BanyanDB、Horizon 与既有监控栈。

### 0.3 一次上报的处理主流程

1. 采集侧先按 `CTR-INGEST-03` 上传证据包，再按 `CTR-INGEST-01` 提交批次（`REQ-INGEST-04`、`RULE-INGEST-06`）。
2. 批次到达后校验必填字段与枚举；批头校验失败写入一条 `REJECTED` 批次记录且事件数为 0，返回 `400 BAD_BATCH`（`RULE-INGEST-01`）。
3. 同 `batchId` 已存在且首次为 `PERSISTED` 或 `PARTIAL` 时返回首次结果，不重复写入；首次仍在 `RECEIVED` 时最多等待 5 秒，超时返回 `202` 与首次当前状态（`RULE-INGEST-02`）。`REJECTED` 批次允许同 `batchId` 重发；重发以同一 `batchId` 的新记录覆盖原记录，不追加第二条记录，覆盖后同 `batchId` 只有一条记录（`ST-INGEST-08`）。
4. 事件按 `eventId` 去重，按 `nodeId` 更新节点最新状态并追加历史行；首个 `nodeId` 事件直接插入首条状态与历史行（`RULE-INGEST-03`、`RULE-INGEST-04`）。
5. 单条事件校验失败且至少一条事件合法时，其余事件落库，批次置 `PARTIAL` 并在响应列出失败项（`RULE-INGEST-05`）。
6. 全部事件非法时返回 `400 BAD_BATCH`，批次置 `REJECTED`，`acceptedCount=0`，`rejectedEvents` 列出全部失败事件（`RULE-INGEST-15`）。
7. 存储不可用时整批回滚并返回 `503`，不保留事件记录：元数据库不可用时批次无法落库，不写入任何批次记录，由采集侧按重试参数重发；对象存储不可用或处理超过 30 秒时，已写入的 `RECEIVED` 批次记录保持原状态，由滞留补偿规则处置（`RULE-INGEST-09`、`RULE-INGEST-12`、`RULE-INGEST-17`）。`REJECTED` 只由可在元数据库落库的失败判定产生（批头或事件校验失败、全部事件非法、`RECEIVED` 滞留超 5 分钟），存储不可用不产生 `REJECTED`。

### 0.4 调用时序

上报与上传由采集侧发起，本服务同步处理并返回批次结果；查询由运维值班人员发起。完整时序见附录 A6.3 的 `unit:requirement.sequence-diagram`。

### 0.5 重试与超时规则

单批处理上限 30 秒；超过上限整批回滚并返回 `503`，不保留事件记录，已写入的 `RECEIVED` 批次记录保持原状态并由滞留补偿处置。调用方对 `429`、`503` 与查询硬超时 `503` 重试，初值为最多 3 次、指数退避 1/2/4 秒（可调），超过上限即丢弃并计数；对 `400`、`401`、`403`、`413` 不重试（与 `CTR-PROBE-01` 对齐）。重复 `batchId` 与重复 `eventId` 均由本服务短路；`REJECTED` 批次按 `ST-INGEST-08` 允许同 `batchId` 重发，以同一 `batchId` 的新记录覆盖原记录，不追加记录。

### 0.6 限流与并发规则

批次体积上限 5 MB；单实例同时处理批次数上限 4；查询分页上限 500 条，单次查询 p95 目标 3 秒、硬超时 10 秒。超限分别返回 `413`、`429`；查询硬超时返回 `503 QUERY_TIMEOUT` 并允许有限重试（`ERR-INGEST-17`）。上述均为可调初值。

### 0.7 状态流转与熔断规则

批次状态为 `RECEIVED`、`PERSISTED`、`PARTIAL`、`REJECTED`、`EXPIRED`。`RECEIVED` 是处理中的瞬时状态；处理完成转 `PERSISTED`（全部成功）、`PARTIAL`（部分失败）或 `REJECTED`（批头校验失败、全部事件非法）。`RECEIVED` 超过 5 分钟未完成时由独立的 1 分钟超时扫描按失败置 `REJECTED` 并计入拒收数（`RULE-INGEST-17`）。存储不可用不产生 `REJECTED`：元数据库不可用时批次无法落库，接口返回 `503` 并由客户端重试；对象存储不可用或处理超过 30 秒时保持 `RECEIVED`，由同一补偿规则处置（`RULE-INGEST-09`、`RULE-INGEST-12`）。留存到期后 `PERSISTED`、`PARTIAL`、`REJECTED` 均可转 `EXPIRED` 并删除对象，`RECEIVED` 不得直接转 `EXPIRED`。状态只向前推进，不回退。`REJECTED` 记录保留批次头与拒收原因、不保留事件记录；同 `batchId` 重发时以同一 `batchId` 的新记录覆盖原记录，不追加第二条记录，属于记录替换而非状态回退。`batchId` 全局唯一，不按日期重置。熔断不适用：本 Unit 无熔断器。

### 0.8 术语表

- 批次：一次上报的 `POST /evidence/batches` 请求及其事件集合。
- 批次键：`batchId`，用于批次幂等。
- 事件键：`eventId`，用于事件传输去重。
- 节点键：`nodeId`，由采集侧生成，用于更新同一节点最新状态。
- 证据包：采集侧上传的 JFR 文件对象，按对象键存放。
- 留存期：事件与证据包的保留时长。

## 1. 背景与问题

现状：M0 只验证本地监控栈运行与标准 Trace 上报，服务端没有证据接入与存储能力；真实苍穹生产环境的证据需要入库、可查、可清理。已核实依据为 A-1.0 规格 §2.4 与规格 M1 定义。G1 只覆盖本地 Docker 合成，真实苍穹版本/补丁、部署位置与运行形态结转 G2（`EVD-M1-G1-RISK-ACCEPT`）；存储形态已确认沿用现有 PostgreSQL 与 S3 兼容存储。

## 2. 目标与非目标

### 2.1 目标

接收采集侧证据并可靠持久化；提供按时间、实例、链路、节点与批次状态的查询；证据包可校验、可下载、可审计；按留存期清理；对上报方提供明确错误码便于重试与丢弃。成功口径见 A2 的 OBJ 表。

### 2.2 非目标

不做执行关系图、SQL 与线程关联（M2）；不做规则库与 AI 诊断（M3）；不做前台管理台、RBAC 完整实现与审批灰度（M4）；不修改 OAP、BanyanDB、Horizon；不做跨机房容灾。

## 3. 用户与场景

角色：上报方 `ROLE-COLLECTOR`（批次提交与证据包上传）、运维值班人员 `ROLE-OPS`（查询、下载与计数查询）、监控工程维护方 `ROLE-MAINT`（部署、配置与查看清理结果）、系统内部处理 `ROLE-SYSTEM`（批次落库、状态推进、定时清理与滞留补偿）。入口：HTTP 接口；无界面。

## 4. 功能需求

九项需求见 A2 的 `unit:requirement.profile`，逐项展开为规则、场景与测试条件。

## 5. 非功能需求

见 A4 的 `unit:requirement.nfr`：接收与查询时限、并发限额、留存期、存储失败可恢复性、认证与审计。

## 6. 接口与数据

### 6.1 接口目录

对外契约 `CTR-INGEST-01`（批次接收）、`CTR-INGEST-02`（证据查询与下载审计查询）、`CTR-INGEST-03`（证据包上传与下载）、`CTR-INGEST-04`（接入计数查询），与采集侧 `CTR-PROBE-01`、`CTR-PROBE-02` 成对；字段、操作与错误见 A6.3。

### 6.2 字段与数据字典

见 A6.1 的 `unit:requirement.data`。

### 6.3 审计与日志字段

留痕字段：`batchId`、`eventId`、`nodeId`、`instanceId`、`traceId`、`occurredAt`、`receivedAt`、`batchStatus`、`objectKey`、下载审计标识、下载时间、下载调用方标识；计数对象按处理流水累计接收批次数、接收事件数、失败事件数、拒收批次数与清理对象数。下载审计按对象键与下载时间窗经 `CTR-INGEST-02` 查询（`FLD-INGEST-26` 至 `FLD-INGEST-28`）。不记录请求体明文与凭据。

### 6.4 错误码与异常处理

见 A6.3 的 `unit:contract.errors`。

## 7. 验收标准

见 A3 的 `unit:scenario.bdd` 与 `unit:verification.conditions`；只定义判据，不代表已执行。目标环境（真实苍穹版本、部署位置与运行形态）不在 G1 验证范围，按风险接受记录 `EVD-M1-G1-RISK-ACCEPT` 结转 G2。

## 8. 约束与假设

约束：服务只读业务库，不写入业务数据；证据包仅存脱敏后的文件；项目方确认存储沿用现有 PostgreSQL 与 S3 兼容存储（2026-11-24，`CONFIRM-M1-03`）。项目方 2026-11-24 书面确认 G1 只覆盖本地 Docker 合成（`CONFIRM-M1-04`），真实苍穹版本/补丁、部署位置与运行形态结转 G2，风险接受记录 `EVD-M1-G1-RISK-ACCEPT`（批准人=项目方，责任人=监控工程维护方，期限=G2 设计评审前，失效条件=目标环境事实变化或进入 G2 设计）。租户隔离采用单租户假设（`Q-INGEST-04`），接入端按单租户部署与数据模型设计，多租户能力不在 M1 范围，G2 设计评审前由项目方复核。鉴权为 G2 设计输入，不在 G1 验收范围（`Q-INGEST-03`）。假设：现有存储可直接接入，或在本地 Docker 中以等价组件替代验证。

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
| BASE-M1-INGEST-01 | 服务端接口 | 现状无证据接入服务，M0 只有本地监控栈运行验证，无事件表与对象存储写入 | 新增服务与接口 | PostgreSQL、S3 兼容存储 | SRC-M1-M0 | 高 | G1 只覆盖本地 Docker 合成，真实苍穹版本/补丁、部署位置与运行形态结转 G2 并登记风险接受记录 `EVD-M1-G1-RISK-ACCEPT`；租户隔离按单租户假设（`Q-INGEST-04`）；鉴权为 G2 设计输入（`Q-INGEST-03`）；存储形态已确认为沿用现有 PostgreSQL 与 S3 兼容存储 |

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
| OBJ-INGEST-03 | REQ-INGEST-03 | 可追溯性 | SRC-M1-SPEC | 同一节点状态无法收敛 | 长事务状态误判 | 节点最新状态按发生时间收敛且保留历史 | 无服务（BASE-M1-INGEST-01） | 迟到 END 到达后最新状态为 COMPLETED，原 UNKNOWN_END 行保留；首个 nodeId 事件插入首条状态与历史行 | 本地合成乱序上报 | 节点状态收敛 | 执行关系图、跨系统业务旅程 | 已确认 |
| OBJ-INGEST-04 | REQ-INGEST-04 | 安全合规 | SRC-M1-SPEC | 证据包可能含敏感内容 | 敏感数据入仓 | 证据包校验和一致、超限与敏感命中被拒绝 | 无服务（BASE-M1-INGEST-01） | 校验和不符返回 400；超过 200 MB 返回 413；命中敏感模式拒绝且不落对象存储 | 本地上传合成证据包 | 对象校验 | 对象加密算法选型 | 已确认 |
| OBJ-INGEST-05 | REQ-INGEST-05 | 可用性 | SRC-M1-SPEC | 证据无法检索 | 排障效率低 | 可按时间、实例、链路、节点与批次状态查询 | 无服务（BASE-M1-INGEST-01） | 条件查询返回匹配记录，分页上限 500 条，p95 目标 3 秒，硬超时 10 秒返回 503 QUERY_TIMEOUT | 本地合成数据查询 | 查询接口 | 图形化检索 | 已确认 |
| OBJ-INGEST-06 | REQ-INGEST-06 | 容量 | SRC-M1-SPEC | 数据无清理会撑满存储 | 存储成本不可控 | 到期数据置 EXPIRED 并删除对象 | 无服务（BASE-M1-INGEST-01） | 留存期初值 7 天、清理周期初值 1 小时；到期后批次状态为 EXPIRED 且对象不可下载；孤儿对象按上传时间同日到期删除 | 本地缩短留存期验证 | 留存与清理 | 冷备归档 | 已确认 |
| OBJ-INGEST-07 | REQ-INGEST-07 | 稳定性 | SRC-M1-SPEC | 上报可能压垮服务 | 接入侧成为故障点 | 处理时限与并发超限有明确拒绝 | 无服务（BASE-M1-INGEST-01） | 单批处理不超过 30 秒；并发超过 4 返回 429；批次超过 5 MB 返回 413 | 本地并发与超限注入 | 时限与限额 | 集群扩容策略 | 已确认 |
| OBJ-INGEST-08 | REQ-INGEST-08 | 安全合规 | SRC-M1-SPEC | 接口无认证会被滥用 | 证据可被读取或伪造 | 未认证请求被拒绝，查询按最小授权 | 无服务（BASE-M1-INGEST-01） | 无凭据返回 401；无查询授权返回 403 | 本地无凭据与低权限调用 | 认证授权 | 企业统一身份对接 | 已确认 |
| OBJ-INGEST-09 | REQ-INGEST-09 | 可观测性 | SRC-M1-SPEC | 接入质量无法对账 | 丢失与拒收不可解释 | 接收、拒收、部分失败与清理可计数 | 无服务（BASE-M1-INGEST-01） | 每批次状态与计数可查，接收批次数、接收事件数、失败事件数、拒收批次数与清理对象数经 GET /evidence/stats 查询，拒收原因可读 | 本地合成各类失败 | 计数与对账 | 监控大盘 | 已确认 |

#### <a id="spec-unit-requirement-rules"></a>明细：unit:requirement.rules
<!-- unit:requirement.rules -->
| 规则ID | 需求ID | 规则类别 | 来源类型 | 触发 | 条件 | 输入 | 计算/判断规则 | 结果/状态变化 | 错误提示 | 可观察结果 | Evidence ID |
|---|---|---|---|---|---|---|---|---|---|---|---|
| RULE-INGEST-01 | REQ-INGEST-01 | 校验 | 规格 | 批次到达 | 批头字段完整 | batchId、instanceId、事件数组 | 校验必填字段与枚举；批头校验失败时写入一条 batchId 对应的 REJECTED 记录且事件数为 0，返回 400 BAD_BATCH | 批次状态为 REJECTED | BAD_BATCH | 拒收批次可查且事件数为 0 | SRC-M1-SPEC |
| RULE-INGEST-02 | REQ-INGEST-02 | 幂等 | 规格 | 批次到达 | batchId 已存在 | batchId、首次批次状态 | 首次为 PERSISTED 或 PARTIAL 时返回首次结果，不重复写入；首次仍在 RECEIVED 时最多等待 5 秒，超时返回 202 与首次当前状态（batchStatus=RECEIVED，acceptedCount=0，rejectedEvents 为空数组）；首次为 REJECTED 时按 ST-INGEST-08 以同 batchId 新记录覆盖原记录并重新处理，不返回旧失败结果；存储失败按 RULE-09/RULE-12 返回 503，不属于本规则 | 无新状态（REJECTED 重发覆盖原记录，记录数不增加） | 无 | PERSISTED 与 PARTIAL 重复上报后记录数不变；REJECTED 重发后同一 batchId 只有一条记录且状态为本次处理结果 | SRC-M1-SPEC |
| RULE-INGEST-03 | REQ-INGEST-02 | 幂等 | 规格 | 事件写入前 | eventId 已存在 | eventId | 跳过该事件并计入跳过计数 | 无新记录 | 无 | 同 eventId 不新增记录 | SRC-M1-SPEC |
| RULE-INGEST-04 | REQ-INGEST-03 | 计算 | 规格 | 事件落库 | 存在或不存在同 nodeId 记录 | nodeId、occurredAt、nodeStatus | 不存在同 nodeId 记录时插入首条节点状态与首条历史行；存在时按 occurredAt 比较：新事件时间不早于当前最新时间则更新最新状态并追加历史行，早于则只追加历史行不改最新状态 | 节点最新状态与历史变化 | 无 | 首个节点事件可查；迟到 END 后最新状态为 COMPLETED | SRC-M1-SPEC |
| RULE-INGEST-05 | REQ-INGEST-01 | 计算 | 规格 | 单条事件校验失败 | 至少一条事件合法 | 事件数组、逐条校验结果 | 合法事件落库，批次置 PARTIAL，响应列出失败事件的 eventId 与原因；至少一条合法事件是置 PARTIAL 的必要条件 | 批次状态 PARTIAL | 失败项列表 | 响应含失败项且合法事件已入库 | SRC-M1-SPEC |
| RULE-INGEST-06 | REQ-INGEST-04 | 校验 | 规格 | 证据包上传 | 对象键与校验和齐备 | 对象字节、checksum | 按 SHA-256 计算对象字节摘要（十六进制小写 64 字符）与上报值比对；单个对象上限 200 MB；对对象字节做敏感模式扫描（password、passwd、pwd、token、secret、jdbc 连接串），命中拒绝写入 | 对象写入或拒绝 | CHECKSUM_MISMATCH 或 OBJECT_TOO_LARGE 或 SENSITIVE_CONTENT | 命中时对象不进入存储 | SRC-M1-SPEC |
| RULE-INGEST-07 | REQ-INGEST-04 | 计算 | 规格 | 下载请求到达 | 调用方具备查询授权 | objectKey | 校验授权后返回对象流并记录下载审计标识、下载时间与下载调用方标识 | 审计记录生成 | FORBIDDEN | 下载留痕且可按对象键查询 | SRC-M1-SPEC |
| RULE-INGEST-08 | REQ-INGEST-07 | 限流 | 规格 | 批次到达 | 批次体积或并发超限 | 体积、当前处理批次数 | 体积超过 5 MB 返回 413；并发超过 4 返回 429 | 拒绝处理 | BATCH_TOO_LARGE 或 OVERLOAD | 超限请求被拒绝 | SRC-M1-SPEC |
| RULE-INGEST-09 | REQ-INGEST-07 | 时限 | 规格 | 批次处理开始 | 处理超过 30 秒 | 处理耗时 | 整批回滚并返回 503，不保留事件记录；批次记录保持 RECEIVED 并由 RULE-INGEST-17 补偿 | 批次状态保持 RECEIVED | STORAGE_UNAVAILABLE | 无事件记录残留，批次由滞留补偿置 REJECTED | SRC-M1-SPEC |
| RULE-INGEST-10 | REQ-INGEST-06 | 清理 | 规格 | 系统定时任务每 1 小时到达（初值可调，目标环境确认后调整） | 批次超过留存期（初值 7 天） | 留存期、批次状态 | PERSISTED、PARTIAL、REJECTED 转 EXPIRED 并删除对象；RECEIVED 不参与本规则，按 RULE-INGEST-17 置 REJECTED；清理计数可查 | 批次状态 EXPIRED | 无 | 到期对象不可下载 | SRC-M1-SPEC |
| RULE-INGEST-11 | REQ-INGEST-05 | 查询 | 规格 | 查询请求到达 | 条件合法 | 时间窗、instanceId、traceId、nodeId、batchStatus、游标 | 按条件过滤并按发生时间倒序返回；分页上限 500 条；p95 目标 3 秒，硬超时 10 秒返回 503 | 返回分页结果 | BAD_QUERY 或 QUERY_TIMEOUT | 结果与分页游标可核对 | SRC-M1-SPEC |
| RULE-INGEST-12 | REQ-INGEST-01 | 一致性 | 规格 | 落库或对象写入失败 | 存储不可用 | 存储响应 | 整批回滚并返回 503，不保留事件记录，不返回成功；元数据库不可用时不写入任何批次记录，对象存储不可用时批次记录保持 RECEIVED 并由 RULE-INGEST-17 补偿；不产生 REJECTED | 无（不写 REJECTED） | STORAGE_UNAVAILABLE | 回滚后无事件记录；元数据库不可用时无批次记录 | SRC-M1-SPEC |
| RULE-INGEST-13 | REQ-INGEST-08 | 授权 | 规格 | 任意请求到达 | 凭据缺失、无效或权限不足 | 凭据、所需权限 | 上报与上传校验上报权限，查询、下载与计数查询校验查询权限；未认证 401，无权限 403 | 拒绝请求 | UNAUTHENTICATED 或 FORBIDDEN | 拒绝原因可读 | SRC-M1-SPEC |
| RULE-INGEST-14 | REQ-INGEST-09 | 计数 | 规格 | 批次处理结束与清理结束 | 无 | 批次状态、事件数、失败数、拒收数、清理数 | 按处理流水累计记录接收批次数、接收事件数、失败事件数、拒收批次数与清理对象数，并经 CTR-INGEST-04 提供查询；五项均为累计处理量，覆盖不回退；rejectedBatchCount 按进入 REJECTED 的次数累计，与当前 REJECTED 记录数分属不同口径 | 计数值更新 | 无 | 拒收计数等于处理流水中进入 REJECTED 的次数，覆盖不减少；当前 REJECTED 记录数由查询接口单独统计 | SRC-M1-SPEC |
| RULE-INGEST-15 | REQ-INGEST-01 | 校验 | 规格 | 事件逐条校验完成 | 全部事件非法 | 事件数组、逐条校验结果 | 全部事件非法时不写事件记录，返回 400 BAD_BATCH，响应 acceptedCount=0 且 rejectedEvents 列出全部失败事件 | 批次状态 REJECTED | BAD_BATCH | 全部失败事件可从响应与批次记录核对 | SRC-M1-SPEC |
| RULE-INGEST-16 | REQ-INGEST-04 | 清理 | 规格 | 系统定时任务每 1 小时到达（初值可调） | 对象未被任何批次记录引用且上传时间超过留存期 | 对象键、对象上传时间、批次引用关系 | 删除孤儿对象并计入清理对象数；引用关系按 payloadRef 判断 | 对象删除与计数更新 | 无 | 孤儿对象不再可下载 | SRC-M1-SPEC |
| RULE-INGEST-17 | REQ-INGEST-01 | 时限 | 规格 | 独立的 1 分钟超时扫描识别批次处于 RECEIVED 超过 5 分钟 | 处理未完成且元数据库可用 | batchId、状态进入时间 | 按失败置 REJECTED，保留批次头并计入拒收数，不保留事件记录；扫描与每小时清理任务解耦 | 批次状态 REJECTED | STORAGE_UNAVAILABLE | 滞留批次在超过 5 分钟后的下一次扫描内置 REJECTED 且计数一致 | SRC-M1-SPEC |

## A3. 业务场景与验收

#### <a id="spec-unit-scenario-bdd"></a>明细：unit:scenario.bdd
<!-- unit:scenario.bdd -->
| BDD ID | 需求ID | 规则引用 | 类型 | 角色ID | Given | When | Then | 客户确认 | 自动化候选 |
|---|---|---|---|---|---|---|---|---|---|
| BDD-INGEST-01 | REQ-INGEST-01 | RULE-INGEST-01 | 正常 | ROLE-COLLECTOR | 批次字段完整且事件合法 | 提交批次 | 返回 PERSISTED，事件数与请求一致 | 已确认 | 是 |
| BDD-INGEST-02 | REQ-INGEST-01 | RULE-INGEST-01 | 异常 | ROLE-COLLECTOR | 批次缺少必填字段 | 提交批次 | 返回 400 BAD_BATCH，写入一条 REJECTED 记录且事件数为 0 | 已确认 | 是 |
| BDD-INGEST-03 | REQ-INGEST-02 | RULE-INGEST-02 | 边界 | ROLE-COLLECTOR | 同 batchId 已成功处理且状态为 PERSISTED | 重发同一批次 | 返回首次结果，记录数不变 | 已确认 | 是 |
| BDD-INGEST-04 | REQ-INGEST-02 | RULE-INGEST-03 | 边界 | ROLE-COLLECTOR | 同 eventId 已入库 | 再提交含该事件的批次 | 该事件被跳过并计入跳过计数 | 已确认 | 是 |
| BDD-INGEST-05 | REQ-INGEST-01 | RULE-INGEST-05 | 异常 | ROLE-COLLECTOR | 批次中有一条事件字段非法且其余合法 | 提交批次 | 批次为 PARTIAL，合法事件入库，响应列出失败事件 | 已确认 | 是 |
| BDD-INGEST-06 | REQ-INGEST-07 | RULE-INGEST-08 | 边界 | ROLE-COLLECTOR | 批次体积超过 5 MB | 提交批次 | 返回 413 BATCH_TOO_LARGE，无记录写入 | 已确认 | 是 |
| BDD-INGEST-07 | REQ-INGEST-07 | RULE-INGEST-08 | 异常 | ROLE-COLLECTOR | 已有 4 个批次在处理中 | 提交第 5 个批次 | 返回 429 OVERLOAD，调用方按重试初值退避重发 | 已确认 | 是 |
| BDD-INGEST-08 | REQ-INGEST-07 | RULE-INGEST-09, RULE-INGEST-12, RULE-INGEST-17 | 异常 | ROLE-COLLECTOR | 元数据库不可用 | 提交合法批次 | 返回 503 STORAGE_UNAVAILABLE，不写入批次记录与事件记录 | 已确认 | 是 |
| BDD-INGEST-09 | REQ-INGEST-03 | RULE-INGEST-04 | 异常 | ROLE-COLLECTOR | 节点已有 UNKNOWN_END 记录 | 提交 occurredAt 更晚的 END 事件 | 最新状态为 COMPLETED，原 UNKNOWN_END 历史行保留 | 已确认 | 是 |
| BDD-INGEST-10 | REQ-INGEST-06 | RULE-INGEST-10 | 边界 | ROLE-SYSTEM | 批次超过留存期 | 系统定时任务执行清理 | 批次状态为 EXPIRED，证据包不可下载 | 已确认 | 是 |
| BDD-INGEST-11 | REQ-INGEST-05 | RULE-INGEST-11 | 正常 | ROLE-OPS | 存在多个实例的事件 | 按实例与时间窗查询 | 返回匹配记录、分页游标与总数 | 已确认 | 是 |
| BDD-INGEST-12 | REQ-INGEST-08 | RULE-INGEST-13 | 异常 | ROLE-COLLECTOR | 请求不带凭据 | 调用上报或查询接口 | 返回 401 UNAUTHENTICATED，无数据写入或返回 | 已确认 | 是 |
| BDD-INGEST-13 | REQ-INGEST-04 | RULE-INGEST-06 | 异常 | ROLE-COLLECTOR | 上传证据包的校验和与内容不符 | 上传对象 | 返回 400 CHECKSUM_MISMATCH，对象不进入存储；采集侧丢弃该证据包并计数（`CONFIRM-M1-24`） | 已确认 | 是 |
| BDD-INGEST-14 | REQ-INGEST-04 | RULE-INGEST-07 | 正常 | ROLE-OPS | 对象已上传且调用方有查询授权 | 下载对象 | 返回对象流并生成下载审计记录 | 已确认 | 是 |
| BDD-INGEST-15 | REQ-INGEST-09 | RULE-INGEST-14 | 正常 | ROLE-OPS | 已处理多个批次 | 调用 GET /evidence/stats 查询接入计数 | 接收、失败、拒收与清理计数与批次记录一致 | 已确认 | 是 |
| BDD-INGEST-16 | REQ-INGEST-08 | RULE-INGEST-13 | 异常 | ROLE-COLLECTOR | 上传请求不带凭据 | 调用证据包上传接口 | 返回 401 UNAUTHENTICATED，对象不写入 | 已确认 | 是 |
| BDD-INGEST-17 | REQ-INGEST-08 | RULE-INGEST-13 | 异常 | ROLE-COLLECTOR | 凭据有效但无上报权限 | 调用证据包上传接口 | 返回 403 FORBIDDEN，对象不写入 | 已确认 | 是 |
| BDD-INGEST-18 | REQ-INGEST-01 | RULE-INGEST-15 | 异常 | ROLE-COLLECTOR | 批次内全部事件字段非法 | 提交批次 | 返回 400 BAD_BATCH，批次为 REJECTED，acceptedCount=0，rejectedEvents 列出全部失败事件 | 已确认 | 是 |
| BDD-INGEST-19 | REQ-INGEST-03 | RULE-INGEST-04 | 正常 | ROLE-COLLECTOR | 节点没有任何记录 | 提交该节点首个事件 | 插入首条节点状态与首条历史行，最新状态等于该事件的 status | 已确认 | 是 |
| BDD-INGEST-20 | REQ-INGEST-04 | RULE-INGEST-16 | 边界 | ROLE-SYSTEM | 存在未被批次引用且超过留存期的对象 | 系统定时任务执行清理 | 对象被删除并计入清理对象数 | 已确认 | 是 |
| BDD-INGEST-21 | REQ-INGEST-01 | RULE-INGEST-17 | 异常 | ROLE-SYSTEM | 批次处于 RECEIVED 超过 5 分钟 | 独立的 1 分钟超时扫描执行补偿 | 批次在超过 5 分钟后的下一次扫描内置 REJECTED 并计入拒收数，无事件记录 | 已确认 | 是 |
| BDD-INGEST-22 | REQ-INGEST-02 | RULE-INGEST-02 | 边界 | ROLE-COLLECTOR | 同 batchId 首次仍在 RECEIVED 且 5 秒内未完成 | 重发同一批次 | 返回 202 与首次当前状态 batchStatus=RECEIVED、acceptedCount=0、rejectedEvents 为空数组 | 已确认 | 是 |

#### <a id="spec-unit-verification-conditions"></a>明细：unit:verification.conditions
<!-- unit:verification.conditions -->
| 测试条件ID | 需求ID | 规则/BDD引用 | 风险 | 正常判据 | 异常判据 | 边界判据 | 权限/状态判据 | 质量指标引用 | 自动化候选 |
|---|---|---|---|---|---|---|---|---|---|
| TCOND-INGEST-01 | REQ-INGEST-01 | RULE-INGEST-01, BDD-INGEST-01 | 合法批次被拒 | 返回 PERSISTED 且事件数一致 | 事件数不一致即失败 | 单事件批次与满额批次均成功 | 上报权限 | NFR-INGEST-01 | 是 |
| TCOND-INGEST-02 | REQ-INGEST-01 | RULE-INGEST-01, BDD-INGEST-02 | 非法批次静默丢失 | 返回 400 且存在 REJECTED 记录 | 无记录或返回成功即失败 | 事件数组为空时按非法批次处理 | 上报权限 | NFR-INGEST-05 | 是 |
| TCOND-INGEST-03 | REQ-INGEST-02 | RULE-INGEST-02, BDD-INGEST-03 | 重试造成重复批次 | 记录数不变且返回首次结果 | 出现两条 PERSISTED 批次记录即失败 | 首次未完成时最多等待 5 秒，超时返回 202 与首次当前状态；首次为 REJECTED 时以新记录覆盖并重发；存储不可用时返回 503 | 上报权限 | NFR-INGEST-01 | 是 |
| TCOND-INGEST-04 | REQ-INGEST-02 | RULE-INGEST-03, BDD-INGEST-04 | 重复事件影响计数 | 跳过计数递增且记录数不变 | 新增重复记录即失败 | 同批次内重复 eventId 同样跳过 | 上报权限 | NFR-INGEST-05 | 是 |
| TCOND-INGEST-05 | REQ-INGEST-01 | RULE-INGEST-05, BDD-INGEST-05 | 部分失败导致整批丢失 | PARTIAL 且合法事件入库 | 整批丢失即失败 | 仅一条失败时仍返回 PARTIAL | 上报权限 | NFR-INGEST-05 | 是 |
| TCOND-INGEST-06 | REQ-INGEST-07 | RULE-INGEST-08, BDD-INGEST-06 | 超大批次压垮服务 | 返回 413 且无写入 | 写入部分记录即失败 | 恰为 5 MB 时成功，超过 1 字节即拒绝 | 上报权限 | NFR-INGEST-03 | 是 |
| TCOND-INGEST-07 | REQ-INGEST-07 | RULE-INGEST-08, BDD-INGEST-07 | 并发过高导致雪崩 | 返回 429 | 返回成功或 503 即失败 | 并发为 4 时全部成功，第 5 个被拒 | 上报权限 | NFR-INGEST-02 | 是 |
| TCOND-INGEST-08 | REQ-INGEST-07 | RULE-INGEST-09, RULE-INGEST-12, RULE-INGEST-17, BDD-INGEST-08 | 超时留下半写 | 返回 503，无事件记录；元数据库不可用时不写批次记录 | 出现事件记录或元数据库不可用时出现批次记录即失败 | 元数据库恢复后同 batchId 重发成功；对象存储恢复后已进入 RECEIVED 的批次由补偿置 REJECTED | 上报权限 | NFR-INGEST-04 | 是 |
| TCOND-INGEST-09 | REQ-INGEST-03 | RULE-INGEST-04, BDD-INGEST-09 | 乱序导致状态回退 | 最新状态为 COMPLETED | 状态回退为 UNKNOWN_END 即失败 | occurredAt 更早的 END 只追加历史行 | 上报权限 | NFR-INGEST-05 | 是 |
| TCOND-INGEST-10 | REQ-INGEST-06 | RULE-INGEST-10, BDD-INGEST-10 | 过期数据仍可读 | 状态 EXPIRED 且对象不可下载 | 仍可下载即失败 | 清理周期初值 1 小时内到期批次被处理；RECEIVED 不参与本规则 | 清理任务状态 | NFR-INGEST-06 | 是 |
| TCOND-INGEST-11 | REQ-INGEST-05 | RULE-INGEST-11, BDD-INGEST-11 | 查询过慢或越界 | 返回匹配记录与游标，p95 不超过 3 秒 | 结果与条件不符即失败 | 结果超过 500 条时分页返回；硬超时 10 秒返回 503 QUERY_TIMEOUT | 查询权限 | NFR-INGEST-02 | 是 |
| TCOND-INGEST-12 | REQ-INGEST-08 | RULE-INGEST-13, BDD-INGEST-12 | 未认证写入 | 返回 401 且无副作用 | 写入成功即失败 | 有凭据无查询权限时返回 403 | 凭据状态 | NFR-INGEST-05 | 是 |
| TCOND-INGEST-13 | REQ-INGEST-04 | RULE-INGEST-06, BDD-INGEST-13 | 损坏证据包入仓 | 返回 400 且对象不存在 | 对象存在即失败 | 敏感模式命中时拒绝且对象不存在 | 上报权限 | NFR-INGEST-05 | 是 |
| TCOND-INGEST-14 | REQ-INGEST-04 | RULE-INGEST-07, BDD-INGEST-14 | 无审计的下载 | 下载成功且审计记录存在 | 缺审计记录即失败 | 无查询权限时返回 403 且无审计下载记录 | 查询权限 | NFR-INGEST-05 | 是 |
| TCOND-INGEST-15 | REQ-INGEST-09 | RULE-INGEST-14, BDD-INGEST-15 | 计数与记录不一致 | 五项计数与处理流水一致，rejectedBatchCount 等于累计进入 REJECTED 的次数 | 计数与处理流水差异即失败 | REJECTED 后同 batchId 重发成功：rejectedBatchCount 不回退（仍计 1 次），receivedBatchCount 累计 2 次，当前批次记录经查询接口统计为 1 条 PERSISTED；清理后计数包含 EXPIRED 数量 | 无权限分支 | NFR-INGEST-05 | 是 |
| TCOND-INGEST-16 | REQ-INGEST-08 | RULE-INGEST-13, BDD-INGEST-16 | 上传未认证写入 | 返回 401 且对象不存在 | 对象写入成功即失败 | 上传与查询共用同一凭据校验入口 | 凭据状态 | NFR-INGEST-05 | 是 |
| TCOND-INGEST-17 | REQ-INGEST-08 | RULE-INGEST-13, BDD-INGEST-17 | 无上报权限仍可上传 | 返回 403 且对象不存在 | 对象写入成功即失败 | 有查询权限但无上报权限时上传被拒 | 上报权限 | NFR-INGEST-05 | 是 |
| TCOND-INGEST-18 | REQ-INGEST-01 | RULE-INGEST-15, BDD-INGEST-18 | 全失败被误置 PARTIAL | 返回 400，批次 REJECTED，acceptedCount=0 | 置 PARTIAL 或返回成功即失败 | rejectedEvents 条数等于请求事件数 | 上报权限 | NFR-INGEST-05 | 是 |
| TCOND-INGEST-19 | REQ-INGEST-03 | RULE-INGEST-04, BDD-INGEST-19 | 首个节点事件缺失历史 | 首条状态与首条历史行均存在 | 缺历史行或最新状态为空即失败 | 同一 nodeId 的第二个事件按 occurredAt 收敛 | 上报权限 | NFR-INGEST-05 | 是 |
| TCOND-INGEST-20 | REQ-INGEST-04 | RULE-INGEST-16, BDD-INGEST-20 | 孤儿对象长期残留 | 对象删除且清理对象数递增 | 对象仍存在即失败 | 已被批次引用的对象不得按孤儿清理 | 清理任务状态 | NFR-INGEST-06 | 是 |
| TCOND-INGEST-21 | REQ-INGEST-01 | RULE-INGEST-17, BDD-INGEST-21 | RECEIVED 永久滞留 | 批次置 REJECTED 且拒收数递增 | 仍停留 RECEIVED 即失败 | 超过 5 分钟且在下一次 1 分钟扫描内（最迟 6 分钟）置 REJECTED；未超过 5 分钟不触发补偿 | 清理任务状态 | NFR-INGEST-04 | 是 |
| TCOND-INGEST-22 | REQ-INGEST-02 | RULE-INGEST-02, BDD-INGEST-22 | 幂等重发等待无确定返回 | 5 秒内完成时返回首次结果 PERSISTED、PARTIAL 或 REJECTED | 202 响应缺失或 batchStatus 不是 RECEIVED 即失败 | 等待达到 5 秒时返回 202，响应含 batchId、batchStatus=RECEIVED、acceptedCount=0、skippedCount=0、rejectedEvents 为空数组 | 上报权限 | NFR-INGEST-01 | 是 |

## A4. 约束、影响与待确认

#### <a id="spec-unit-requirement-nfr"></a>明细：unit:requirement.nfr
<!-- unit:requirement.nfr -->
| NFR ID | 需求ID | 类型 | 适用范围/负载 | 指标/标准 | 验证方式 | 责任人 |
|---|---|---|---|---|---|---|
| NFR-INGEST-01 | REQ-INGEST-01 | 性能 | 批次接收 | 单批（不超过 5 MB）处理 p95 不超过 2 秒（可调初值） | 本地压测统计 | 监控工程维护方 |
| NFR-INGEST-02 | REQ-INGEST-05 | 性能 | 证据查询 | 单次查询 p95 不超过 3 秒（可调初值）；硬超时 10 秒返回 503 QUERY_TIMEOUT，允许最多 3 次指数退避 1/2/4 秒重试；分页上限 500 条 | 本地查询压测与超时注入 | 监控工程维护方 |
| NFR-INGEST-03 | REQ-INGEST-07 | 容量 | 批次与并发 | 批次上限 5 MB、并发上限 4（可调初值） | 超限注入 | 监控工程维护方 |
| NFR-INGEST-04 | REQ-INGEST-07 | 可用性 | 存储异常 | 存储不可用时整批回滚并返回 503，不保留事件记录；元数据库不可用时不写批次记录，对象存储不可用时保留 RECEIVED 并由滞留补偿处置 | 断开元数据库与对象存储 | 监控工程维护方 |
| NFR-INGEST-05 | REQ-INGEST-08 | 安全 | 全部接口与数据 | 未认证拒绝；查询、下载与计数查询按最小授权；不记录请求体明文与凭据；证据包含业务敏感内容，静态加密与密钥管理作为设计阶段输入（Q-INGEST-05，责任人=项目方，关闭判据=书面确认是否加密、加密方式与密钥管理责任），确认前不预设算法 | 无凭据与低权限调用测试 | 监控工程维护方 |
| NFR-INGEST-06 | REQ-INGEST-06 | 容量 | 事件与对象留存 | 留存期初值 7 天、清理周期初值 1 小时、滞留补偿扫描初值 1 分钟（可调初值）；到期置 EXPIRED 并删除对象；未被引用的孤儿对象按上传时间同日到期删除 | 缩短留存期验证 | 监控工程维护方 |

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

GAP 表已按 `CONFIRM-M1-10` 回填；目标版本标品能力仍为未知，差异结论仅表示需新增定制，不代表已完成标品比对。

#### <a id="spec-unit-requirement-clarifications"></a>明细：unit:requirement.clarifications
<!-- unit:requirement.clarifications -->
| 问题ID | 影响ID | 严重度 | 问题 | 答案 | 决策人 | 日期 | 状态 |
|---|---|---|---|---|---|---|---|
| Q-INGEST-01 | REQ-INGEST-01 | 高 | 服务部署位置（目标环境内或独立集群）、运行形态与目标苍穹版本/补丁 | 已确认（2026-11-24）：G1 只覆盖本地 Docker 合成（CONFIRM-M1-04）；真实苍穹版本/补丁、部署位置与运行形态结转 G2，风险接受记录 EVD-M1-G1-RISK-ACCEPT（批准人=项目方，日期=2026-11-24，责任人=监控工程维护方，期限=G2 设计评审前，失效条件=目标环境事实变化或进入 G2 设计）；对应确认项 CONFIRM-INGEST-01（P0） | 项目方 | 2026-11-24 | 已确认 |
| Q-INGEST-02 | REQ-INGEST-06 | 高 | 元数据库与对象存储的选型、容量与留存期 | 沿用现有 PostgreSQL 与 S3 兼容存储；留存期初值 7 天 | 项目方 | 2026-11-24 | 已确认 |
| Q-INGEST-03 | REQ-INGEST-08 | 高 | 认证方式与凭据来源（与 Q-PROBE-04 同源） | 已确认（2026-11-24）：鉴权为 G2 设计输入，不在 G1 验收范围；上传 401/403 接口约定保留；具体认证方式与凭据来源在 G2 设计评审前关闭，责任人=项目方；对应确认项 CONFIRM-INGEST-02（P0） | 项目方 | 2026-11-24 | 已确认（G2 设计输入） |
| Q-INGEST-04 | REQ-INGEST-01 | 中 | 多租户与环境隔离要求 | 已确认（2026-11-24）：采用单租户假设，接入端按单租户部署与数据模型设计，多租户能力不在 M1 范围；该假设登记为设计输入，关闭判据=G2 设计评审前由项目方复核，责任人=项目方；对应确认项 CONFIRM-INGEST-03（P1） | 项目方 | 2026-11-24 | 已确认 |
| Q-INGEST-05 | REQ-INGEST-04 | 中 | 证据包是否需要静态加密与密钥管理方式 | 作为设计阶段输入登记：证据包含业务敏感内容，须在目标环境确认静态加密与密钥管理方式，确认前不预设算法；对应确认项 CONFIRM-INGEST-04（P1），关闭判据=项目方书面确认是否加密、加密方式与密钥管理责任 | 项目方 | 未指定 | 待确认 |
| Q-INGEST-06 | REQ-INGEST-05 | 中 | 查询调用方与权限模型 | 待确认；本轮暂按查询权限一项控制并登记为设计阶段输入；对应确认项 CONFIRM-INGEST-05（P1） | 项目方 | 未指定 | 待确认 |
| Q-INGEST-07 | REQ-INGEST-07 | 中 | 单实例并发 4 与批次 5 MB 是否匹配目标环境 | 按初值确认：并发 4、批次 5 MB | 项目方 | 2026-11-24 | 已确认 |
| Q-INGEST-08 | REQ-INGEST-06 | 中 | 清理周期 1 小时、RECEIVED 超时 5 分钟与滞留补偿扫描 1 分钟的初值是否匹配目标环境 | 初值：清理周期 1 小时、RECEIVED 超时 5 分钟、滞留补偿扫描 1 分钟，均可调；目标环境确认后调整；对应确认项 CONFIRM-INGEST-06（P2） | 项目方 | 未指定 | 待确认 |

#### <a id="spec-unit-requirement-pending-facts"></a>明细：unit:requirement.pending-facts
<!-- unit:requirement.pending-facts -->
| 问题ID | 关联REQ | 关联BDD | 关联NFR | 问题 | 影响 | 责任人 | 期限 | 关闭判据 | 状态 |
|---|---|---|---|---|---|---|---|---|---|
| Q-INGEST-01（CONFIRM-INGEST-01，P0） | REQ-INGEST-01、REQ-INGEST-07 | BDD-INGEST-01、BDD-INGEST-08 | NFR-INGEST-01、NFR-INGEST-03、NFR-INGEST-04 | 目标环境口径已确认（2026-11-24）：G1 只覆盖本地 Docker 合成，真实苍穹版本/补丁、部署位置与运行形态结转 G2 | 目标环境部署、容灾与版本适配在 G1 不定值，已由风险接受记录 EVD-M1-G1-RISK-ACCEPT 承接 | 监控工程维护方（批准人=项目方） | G2 设计评审前 | 风险接受记录 EVD-M1-G1-RISK-ACCEPT 已登记且未触发失效条件；进入 G2 设计或目标环境事实变化时重新评估 | CLOSED（G1 风险接受） |
| Q-INGEST-03（CONFIRM-INGEST-02，P0） | REQ-INGEST-08 | BDD-INGEST-12、BDD-INGEST-16、BDD-INGEST-17 | NFR-INGEST-05 | 认证方式与凭据来源；已确认（2026-11-24）为 G2 设计输入，不在 G1 验收范围，401/403 接口约定保留 | G1 只验证接口约定，真实鉴权方式与凭据来源在 G2 设计评审前关闭 | 项目方 | G2 设计评审前 | G2 设计评审前由项目方书面给出认证方式、凭据来源与权限映射 | CLOSED（G2 设计输入） |
| Q-INGEST-04（CONFIRM-INGEST-03，P1） | REQ-INGEST-01、REQ-INGEST-05、REQ-INGEST-08 | BDD-INGEST-11、BDD-INGEST-12、BDD-INGEST-16、BDD-INGEST-17 | NFR-INGEST-05 | 多租户与环境隔离；已确认（2026-11-24）为单租户假设，接入端按单租户部署与数据模型设计，多租户能力不在 M1 范围，登记为设计输入 | 数据范围按单租户与实例标识分区；G2 设计评审前由项目方复核该假设 | 项目方 | G2 设计评审前 | 项目方复核并书面确认单租户假设继续成立，或给出多租户迁移影响评估 | CLOSED（单租户假设） |
| Q-INGEST-05（CONFIRM-INGEST-04，P1） | REQ-INGEST-04 | BDD-INGEST-13、BDD-INGEST-14 | NFR-INGEST-05 | 静态加密与密钥管理；建议确认内容：确认是否静态加密，需要时给出加密方式与密钥管理责任，不需要时书面说明接受理由 | 敏感证据的静态保护无验收判据；确认前不预设算法 | 项目方 | G2 准入前 | 项目方书面确认是否静态加密、加密方式与密钥管理责任，Q-INGEST-05 转已确认 | OPEN |
| Q-INGEST-06（CONFIRM-INGEST-05，P1） | REQ-INGEST-05、REQ-INGEST-09 | BDD-INGEST-11、BDD-INGEST-15 | NFR-INGEST-05 | 查询调用方与权限模型；建议确认内容：确认查询调用方范围、查询/下载/计数是否分权及授权回收方式 | 查询授权粒度与越权测试无法确定；本轮暂按查询权限一项控制 | 项目方 | G2 准入前 | 项目方书面确认查询权限粒度、角色划分与授权回收方式，Q-INGEST-06 转已确认 | OPEN |
| Q-INGEST-08（CONFIRM-INGEST-06，P2） | REQ-INGEST-06 | BDD-INGEST-10、BDD-INGEST-20、BDD-INGEST-21 | NFR-INGEST-06 | 清理周期 1 小时、RECEIVED 超时 5 分钟与滞留补偿扫描 1 分钟的初值；建议确认内容：确认三个初值或给出目标环境调整值 | 清理频率与滞留补偿时限需按目标环境调整 | 项目方 | G2 准入前 | 项目方书面确认三个初值或给出调整值，Q-INGEST-08 转已确认 | OPEN |

#### <a id="spec-unit-traceability-links"></a>明细：unit:traceability.links
<!-- unit:traceability.links -->
| 来源ID@文档版本 | 目标ID@文档版本 | 关系 | 状态 |
|---|---|---|---|
| SRC-M1-SPEC@v1 | REQ-INGEST-01@v0.2.3, OBJ-INGEST-01@v0.2.3, RULE-INGEST-01@v0.2.3, RULE-INGEST-05@v0.2.3, RULE-INGEST-12@v0.2.3, BDD-INGEST-01@v0.2.3, BDD-INGEST-02@v0.2.3, BDD-INGEST-05@v0.2.3, TCOND-INGEST-01@v0.2.3, TCOND-INGEST-02@v0.2.3, TCOND-INGEST-05@v0.2.3, REQ-INGEST-02@v0.2.3, OBJ-INGEST-02@v0.2.3, RULE-INGEST-02@v0.2.3, RULE-INGEST-03@v0.2.3, BDD-INGEST-03@v0.2.3, BDD-INGEST-04@v0.2.3, TCOND-INGEST-03@v0.2.3, TCOND-INGEST-04@v0.2.3, REQ-INGEST-03@v0.2.3, OBJ-INGEST-03@v0.2.3, RULE-INGEST-04@v0.2.3, BDD-INGEST-09@v0.2.3, TCOND-INGEST-09@v0.2.3, REQ-INGEST-04@v0.2.3, OBJ-INGEST-04@v0.2.3, RULE-INGEST-06@v0.2.3, RULE-INGEST-07@v0.2.3, BDD-INGEST-13@v0.2.3, BDD-INGEST-14@v0.2.3, TCOND-INGEST-13@v0.2.3, TCOND-INGEST-14@v0.2.3, REQ-INGEST-05@v0.2.3, OBJ-INGEST-05@v0.2.3, RULE-INGEST-11@v0.2.3, BDD-INGEST-11@v0.2.3, TCOND-INGEST-11@v0.2.3, REQ-INGEST-06@v0.2.3, OBJ-INGEST-06@v0.2.3, RULE-INGEST-10@v0.2.3, BDD-INGEST-10@v0.2.3, TCOND-INGEST-10@v0.2.3, REQ-INGEST-07@v0.2.3, OBJ-INGEST-07@v0.2.3, RULE-INGEST-08@v0.2.3, RULE-INGEST-09@v0.2.3, BDD-INGEST-06@v0.2.3, BDD-INGEST-07@v0.2.3, BDD-INGEST-08@v0.2.3, TCOND-INGEST-06@v0.2.3, TCOND-INGEST-07@v0.2.3, TCOND-INGEST-08@v0.2.3, REQ-INGEST-08@v0.2.3, OBJ-INGEST-08@v0.2.3, RULE-INGEST-13@v0.2.3, BDD-INGEST-12@v0.2.3, TCOND-INGEST-12@v0.2.3, REQ-INGEST-09@v0.2.3, OBJ-INGEST-09@v0.2.3, RULE-INGEST-14@v0.2.3, BDD-INGEST-15@v0.2.3, TCOND-INGEST-15@v0.2.3, RULE-INGEST-15@v0.2.3, RULE-INGEST-16@v0.2.3, RULE-INGEST-17@v0.2.3, BDD-INGEST-16@v0.2.3, BDD-INGEST-17@v0.2.3, BDD-INGEST-18@v0.2.3, BDD-INGEST-19@v0.2.3, BDD-INGEST-20@v0.2.3, BDD-INGEST-21@v0.2.3, TCOND-INGEST-16@v0.2.3, TCOND-INGEST-17@v0.2.3, TCOND-INGEST-18@v0.2.3, TCOND-INGEST-19@v0.2.3, TCOND-INGEST-20@v0.2.3, TCOND-INGEST-21@v0.2.3, BDD-INGEST-22@v0.2.3, TCOND-INGEST-22@v0.2.3 | 派生 | 候选 |
| SRC-M1-SW@v1 | REQ-INGEST-03@v0.2.3, OBJ-INGEST-03@v0.2.3, RULE-INGEST-04@v0.2.3, BDD-INGEST-09@v0.2.3, TCOND-INGEST-09@v0.2.3 | 派生 | 候选 |
| SRC-M1-M0@v1 | REQ-INGEST-09@v0.2.3, OBJ-INGEST-09@v0.2.3, RULE-INGEST-14@v0.2.3, BDD-INGEST-15@v0.2.3, TCOND-INGEST-15@v0.2.3 | 派生 | 候选 |

<!-- unit:changeHistory -->
| CHG ID | Run ID | 版本级别 | 前版本 | 当前版本 | 时间 | 目标分区 | 原因 | 回滚影响 | 用户确认 |
|---|---|---|---|---|---|---|---|---|---|
| CHG-M1-INGEST-REQ | RUN-M1-REQ-20261124 | MINOR | N/A | 0.1.0 | 2026-11-24 | 全部分区 | 形成 M1 接入侧需求候选，并按独立质检修正批次状态语义、节点更新与对象校验口径 | 文档候选，无实现可回滚 | 未确认 |
| CHG-M1-INGEST-CONFIRM | RUN-M1-CONFIRM-20261124 | MINOR | 0.1.0 | 0.2.0 | 2026-11-24 | unit:requirement.objectives、unit:scenario.bdd、unit:requirement.summary、unit:requirement.clarifications | 按项目方 M1 业务确认清单 18 项答复回填确认字段，并确认存储沿用现有 PostgreSQL 与 S3 兼容存储 | 候选文档，可回到 0.1.0 候选 | 已确认 |
| CHG-M1-INGEST-QA2 | RUN-M1-QA2-20261124 | PATCH | 0.2.0 | 0.2.1 | 2026-11-24 | 全部分区 | 按独立需求质检结论加固：明确 G1 范围与待确认项、统一 REJECTED 重发语义、补全全失败与上传鉴权、计数与查询结构、清理周期与孤儿对象、查询超时与重试初值、角色模型 | 候选文档，可回到 0.2.0 候选 | 质检结论驱动，无需业务再确认 |
| CHG-M1-INGEST-QA3 | RUN-M1-QA3-REWORK-20261124 | PATCH | 0.2.1 | 0.2.2 | 2026-11-24 | 全部分区 | 按第二轮独立需求质检结论加固：统一批次失败/回滚/重发状态机，补 202 响应与 RECEIVED 出站枚举，明确累计计数口径与统计参数，删除手工清理重跑，解耦滞留补偿扫描，放宽系统角色，补对象键编码边界与静态加密风险项 | 候选文档，可回到 0.2.1 候选 | 质检结论驱动，无需业务再确认 |
| CHG-M1-INGEST-QA5 | RUN-M1-QA5-REWORK-20261124 | PATCH | 0.2.2 | 0.2.3 | 2026-11-24 | unit:contract.errors、unit:scenario.bdd、unit:changeHistory | 按第四轮独立质检 `R4-02`/`F-R4-01` 与项目方裁决：`ERR-INGEST-10` 校验和不符、`ERR-INGEST-12` 超 200 MB 统一为丢弃并计数、不重试（`CONFIRM-M1-23`、`CONFIRM-M1-24`），与采集侧同口径 | 候选文档，可回到 0.2.2 候选 | 项目方 2026-11-24 答复（校验和不符与超限均取丢弃并计数） |

## A6. 按需分区片段

### A6.1. 字段、数据与状态

#### <a id="spec-unit-requirement-data"></a>明细：unit:requirement.data
<!-- unit:requirement.data -->
| 字段ID | 需求ID | 变更类型 | 业务对象/实体引用 | 位置 | 中文名称 | 业务含义 | 业务类型/精度 | 值域/长度 | 是否必填 | 默认值 | 是否可见 | 是否可编辑 | 编辑时点 | 来源/基础资料过滤 | 数据范围/权限 | 是否参与计算 | 是否参与流程判断 | 下游影响 | 持久化/历史要求 | Evidence ID |
|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|
| FLD-INGEST-01 | REQ-INGEST-02 | 新增 | 证据事件 | 事件头 | 事件幂等键 | 唯一标识一条事件 | 字符串 UUID | 36 字符 | 是 | 无 | 是 | 否 | 接收时 | 上报值 | 实例范围（单租户假设） | 否 | 是 | 去重 | 持久化 | SRC-M1-SPEC |
| FLD-INGEST-02 | REQ-INGEST-03 | 新增 | 证据事件 | 事件头 | 节点键 | 标识同一活跃节点 | 字符串 | 128 字符 | 是 | 无 | 是 | 否 | 接收时 | 上报值 | 实例范围（单租户假设） | 否 | 是 | 最新状态更新 | 持久化 | SRC-M1-SPEC |
| FLD-INGEST-03 | REQ-INGEST-05 | 新增 | 证据事件 | 事件头 | 链路标识 | 关联标准 Trace | 字符串 | 32 至 64 字符或 TRACE_MISSING | 否 | TRACE_MISSING | 是 | 否 | 接收时 | 上报值 | 实例范围（单租户假设） | 否 | 是 | 查询条件 | 持久化 | SRC-M1-SW |
| FLD-INGEST-04 | REQ-INGEST-05 | 新增 | 证据事件 | 事件头 | 片段标识 | 关联 Span | 字符串 | 16 至 32 字符或 TRACE_MISSING | 否 | TRACE_MISSING | 是 | 否 | 接收时 | 上报值 | 实例范围（单租户假设） | 否 | 否 | 查询展示 | 持久化 | SRC-M1-SW |
| FLD-INGEST-05 | REQ-INGEST-05 | 新增 | 证据事件 | 事件头 | 实例标识 | 标识采集实例 | 字符串 | 64 字符 | 是 | 无 | 是 | 否 | 接收时 | 上报值 | 实例范围（单租户假设） | 否 | 是 | 查询与分区 | 持久化 | SRC-M1-SPEC |
| FLD-INGEST-06 | REQ-INGEST-05 | 新增 | 证据事件 | 事件头 | 事件类型 | 区分六类事件：入口（HTTP 入口请求）、方法（业务方法调用）、SQL（SQL 执行）、触发（规则触发）、导出（证据包导出）、状态收敛（节点状态收敛） | 枚举 | 入口、方法、SQL、触发、导出、状态收敛 | 是 | 无 | 是 | 否 | 接收时 | 上报值 | 实例范围（单租户假设） | 否 | 是 | 查询与展示 | 持久化 | SRC-M1-SPEC |
| FLD-INGEST-07 | REQ-INGEST-03 | 新增 | 证据事件 | 事件头 | 事件发生时间 | 采集侧发生时刻 | 时间戳 | 毫秒 | 是 | 无 | 是 | 否 | 接收时 | 上报值 | 实例范围（单租户假设） | 是 | 是 | 状态比较与排序 | 持久化 | SRC-M1-SPEC |
| FLD-INGEST-08 | REQ-INGEST-03 | 新增 | 证据事件 | 事件头 | 节点状态 | 节点在事件时刻的状态 | 枚举 | RUNNING、COMPLETED、UNKNOWN_END | 是 | 无 | 是 | 否 | 接收时 | 上报值 | 实例范围（单租户假设） | 否 | 是 | 最新状态判定 | 持久化 | SRC-M1-SPEC |
| FLD-INGEST-09 | REQ-INGEST-05 | 新增 | 证据事件 | 事件体 | 节点开始时间 | 节点开始时刻 | 时间戳 | 毫秒 | 否 | 无 | 是 | 否 | 接收时 | 上报值 | 实例范围（单租户假设） | 是 | 否 | 耗时呈现 | 持久化 | SRC-M1-SPEC |
| FLD-INGEST-10 | REQ-INGEST-05 | 新增 | 证据事件 | 事件体 | 已耗时 | 距开始的毫秒数 | 整数 | 0 至 2^53 | 否 | 无 | 是 | 否 | 接收时 | 上报值 | 实例范围（单租户假设） | 是 | 否 | 耗时呈现 | 持久化 | SRC-M1-SPEC |
| FLD-INGEST-11 | REQ-INGEST-05 | 新增 | 证据事件 | 事件体 | SQL 模板 | 不含参数值的 SQL 语句 | 字符串 | 2048 字符 | 否 | 无 | 是 | 否 | 接收时 | 上报值 | 实例范围（单租户假设） | 否 | 否 | 证据展示 | 持久化 | SRC-M1-SPEC |
| FLD-INGEST-12 | REQ-INGEST-04 | 新增 | 证据包 | 对象引用 | 对象键 | 定位证据包 | 字符串 | 512 字符 | 否 | 无 | 是 | 否 | 上传成功后 | 上报值 | 实例范围（单租户假设） | 否 | 是 | 下载 | 持久化 | SRC-M1-SPEC |
| FLD-INGEST-13 | REQ-INGEST-04 | 新增 | 证据包 | 对象引用 | 对象校验和 | 以 SHA-256 校验证据包完整性 | 字符串 | SHA-256 十六进制小写 64 字符 | 是 | 无 | 是 | 否 | 上传时 | 计算与上报比对 | 实例范围（单租户假设） | 是 | 否 | 完整性校验 | 持久化 | SRC-M1-SPEC |
| FLD-INGEST-14 | REQ-INGEST-01 | 新增 | 证据批次 | 批次头 | 批次标识 | 标识一次上报 | 字符串 UUID | 36 字符 | 是 | 无 | 是 | 否 | 接收时 | 上报值 | 实例范围（单租户假设） | 否 | 是 | 批次幂等 | 持久化 | SRC-M1-SPEC |
| FLD-INGEST-15 | REQ-INGEST-01 | 新增 | 证据批次 | 批次头 | 批次状态 | 批次处理结果 | 枚举 | RECEIVED、PERSISTED、PARTIAL、REJECTED、EXPIRED | 是 | RECEIVED | 是 | 否 | 状态迁移时 | 服务端判定 | 实例范围（单租户假设） | 否 | 是 | 查询与对账 | 终态保留 | SRC-M1-SPEC |
| FLD-INGEST-16 | REQ-INGEST-09 | 新增 | 证据批次 | 批次头 | 接收时间 | 批次到达时刻 | 时间戳 | 毫秒 | 是 | 无 | 是 | 否 | 接收时 | 服务端时钟 | 实例范围（单租户假设） | 是 | 否 | 对账 | 持久化 | SRC-M1-SPEC |
| FLD-INGEST-17 | REQ-INGEST-09 | 新增 | 证据批次 | 批次头 | 丢失计数 | 采集侧上报的累计丢弃数 | 整数 | 0 至 2^53 | 否 | 0 | 是 | 否 | 接收时 | 上报值 | 实例范围（单租户假设） | 是 | 否 | 缺口对账 | 持久化 | SRC-M1-SPEC |
| FLD-INGEST-18 | REQ-INGEST-09 | 新增 | 证据批次 | 批次头 | 覆盖区间 | 采集侧数据覆盖时间范围 | 时间区间 | ISO 8601 | 否 | 无 | 是 | 否 | 接收时 | 上报值 | 实例范围（单租户假设） | 否 | 否 | 缺口对账 | 持久化 | SRC-M1-SPEC |
| FLD-INGEST-19 | REQ-INGEST-04 | 新增 | 证据包 | 证据包 | 导出包标识 | 标识一次触发对应的证据包 | 字符串 UUID | 36 字符 | 否 | 无 | 是 | 否 | 接收时 | 上报值 | 实例范围（单租户假设） | 否 | 是 | 证据包归组 | 持久化 | SRC-M1-SPEC |
| FLD-INGEST-20 | REQ-INGEST-06 | 新增 | 证据批次 | 留存 | 留存截止时间 | 到期清理的时间点 | 时间戳 | 毫秒 | 是 | 接收时间加留存期 | 是 | 否 | 接收时 | 服务端计算 | 实例范围（单租户假设） | 是 | 是 | 清理判定 | 持久化 | SRC-M1-SPEC |
| FLD-INGEST-21 | REQ-INGEST-09 | 新增 | 接入计数 | 计数对象 | 接收批次数 | 按处理流水累计的接收批次数（首次接收与 REJECTED 重发各计一次；可按接收时间窗与结果状态过滤） | 整数 | 0 至 2^53 | 是 | 0 | 是 | 否 | 处理结束与清理结束时 | 服务端累计 | 实例范围（单租户假设） | 是 | 是 | 计数查询 | 持久化 | SRC-M1-SPEC |
| FLD-INGEST-22 | REQ-INGEST-09 | 新增 | 接入计数 | 计数对象 | 接收事件数 | 按处理流水累计的落库成功事件条数 | 整数 | 0 至 2^53 | 是 | 0 | 是 | 否 | 处理结束与清理结束时 | 服务端累计 | 实例范围（单租户假设） | 是 | 是 | 计数查询 | 持久化 | SRC-M1-SPEC |
| FLD-INGEST-23 | REQ-INGEST-09 | 新增 | 接入计数 | 计数对象 | 失败事件数 | 按处理流水累计的逐条校验失败事件条数 | 整数 | 0 至 2^53 | 是 | 0 | 是 | 否 | 处理结束与清理结束时 | 服务端累计 | 实例范围（单租户假设） | 是 | 是 | 计数查询 | 持久化 | SRC-M1-SPEC |
| FLD-INGEST-24 | REQ-INGEST-09 | 新增 | 接入计数 | 计数对象 | 拒收批次数 | 按处理流水累计进入 REJECTED 的次数（覆盖不回退，不按当前记录数统计） | 整数 | 0 至 2^53 | 是 | 0 | 是 | 否 | 处理结束与清理结束时 | 服务端累计 | 实例范围（单租户假设） | 是 | 是 | 计数查询 | 持久化 | SRC-M1-SPEC |
| FLD-INGEST-25 | REQ-INGEST-09 | 新增 | 接入计数 | 计数对象 | 清理对象数 | 按处理流水累计的清理任务删除证据包对象数 | 整数 | 0 至 2^53 | 是 | 0 | 是 | 否 | 清理结束时 | 服务端累计 | 实例范围（单租户假设） | 是 | 是 | 计数查询 | 持久化 | SRC-M1-SPEC |
| FLD-INGEST-26 | REQ-INGEST-09 | 新增 | 下载审计 | 审计记录 | 下载审计标识 | 唯一标识一次下载 | 字符串 UUID | 36 字符 | 是 | 无 | 是 | 否 | 下载时 | 服务端生成 | 实例范围（单租户假设） | 否 | 否 | 下载审计查询 | 持久化 | SRC-M1-SPEC |
| FLD-INGEST-27 | REQ-INGEST-09 | 新增 | 下载审计 | 审计记录 | 下载时间 | 对象流返回时刻 | 时间戳 | 毫秒 | 是 | 无 | 是 | 否 | 下载时 | 服务端时钟 | 实例范围（单租户假设） | 是 | 否 | 下载审计查询 | 持久化 | SRC-M1-SPEC |
| FLD-INGEST-28 | REQ-INGEST-09 | 新增 | 下载审计 | 审计记录 | 下载调用方标识 | 发起下载的调用方 | 字符串 | 128 字符 | 是 | 无 | 是 | 否 | 下载时 | 凭据解析 | 实例范围（单租户假设） | 否 | 否 | 下载审计查询 | 持久化 | SRC-M1-SPEC |
| FLD-INGEST-29 | REQ-INGEST-01 | 新增 | 证据批次 | 批次结果 | 已接收事件数 | 落库成功的事件条数 | 整数 | 非负 | 是 | 无 | 是 | 否 | 批次处理结束 | 服务端计算 | 实例范围（单租户假设） | 是 | 否 | 批次响应 | 不持久化，响应期计算 | SRC-M1-SPEC |
| FLD-INGEST-30 | REQ-INGEST-02 | 新增 | 证据事件 | 批次结果 | 跳过事件数 | 重复 eventId 被跳过的条数 | 整数 | 非负 | 否 | 0 | 是 | 否 | 批次处理结束 | 服务端计算 | 实例范围（单租户假设） | 是 | 否 | 批次响应 | 不持久化，响应期计算 | SRC-M1-SPEC |
| FLD-INGEST-31 | REQ-INGEST-01 | 新增 | 证据事件 | 批次结果 | 失败事件列表 | 校验失败事件的 eventId 与原因 | 数组 | 含 eventId 与原因文本 | 否 | 空数组 | 是 | 否 | 批次处理结束 | 服务端计算 | 实例范围（单租户假设） | 否 | 否 | 批次响应 | 不持久化，响应期计算 | SRC-M1-SPEC |
| FLD-INGEST-32 | REQ-INGEST-05 | 新增 | 查询结果 | 查询响应 | 匹配总数 | 满足条件的记录总数 | 整数 | 非负 | 是 | 无 | 是 | 否 | 查询时 | 服务端统计 | 实例范围（单租户假设） | 是 | 否 | 查询响应 | 不持久化，响应期计算 | SRC-M1-SPEC |
| FLD-INGEST-33 | REQ-INGEST-05 | 新增 | 查询结果 | 查询响应 | 分页游标 | 下一页起点 | 字符串 | 发生时间与记录序号的组合游标 | 否 | 空表示末页 | 是 | 否 | 查询时 | 服务端生成 | 实例范围（单租户假设） | 是 | 否 | 查询翻页 | 不持久化，响应期计算 | SRC-M1-SPEC |
| FLD-INGEST-34 | REQ-INGEST-05 | 新增 | 查询结果 | 查询响应 | 记录列表 | 批次与事件字段的嵌套记录 | 数组 | 批次字段含事件数组 | 是 | 空数组 | 是 | 否 | 查询时 | 服务端组装 | 实例范围（单租户假设） | 否 | 否 | 查询响应 | 不持久化，响应期计算 | SRC-M1-SPEC |
| FLD-INGEST-35 | REQ-INGEST-04 | 新增 | 证据包 | 对象引用 | 对象上传时间 | 对象写入对象存储的时刻 | 时间戳 | 毫秒 | 是 | 无 | 是 | 否 | 对象写入时 | 服务端时钟 | 实例范围（单租户假设） | 是 | 是 | 孤儿对象判定 | 持久化 | SRC-M1-SPEC |
| FLD-INGEST-36 | REQ-INGEST-05 | 新增 | 查询结果 | 查询参数 | 每页条数 | 单页返回记录上限 | 整数 | 1 至 500 | 否 | 100 | 是 | 否 | 查询时 | 调用方指定 | 实例范围（单租户假设） | 否 | 否 | 分页 | 不持久化，响应期使用 | SRC-M1-SPEC |
| FLD-INGEST-37 | REQ-INGEST-05 | 新增 | 查询结果 | 查询参数 | 查询视图 | 选择返回事件记录或下载审计 | 枚举 | EVENT、DOWNLOAD_AUDIT | 否 | EVENT | 是 | 否 | 查询时 | 调用方指定 | 实例范围（单租户假设） | 否 | 是 | 返回结构 | 不持久化，响应期使用 | SRC-M1-SPEC |

#### <a id="spec-unit-requirement-coding"></a>明细：unit:requirement.coding
<!-- unit:requirement.coding -->
| 编码规则ID | 需求ID | 对象/字段引用 | 变更类型 | 生成时机 | 格式/前缀 | 流水与重置规则 | 是否允许手工修改 | 业务说明 | 已核验 | Evidence ID |
|---|---|---|---|---|---|---|---|---|---|---|
| COD-INGEST-01 | REQ-INGEST-01 | FLD-INGEST-14 | 新增 | 接收批次时 | 沿用上报的 UUID | 沿用上报值，不重新生成，不按日期重置 | 否 | 保证批次幂等与对账一致 | 是 | SRC-M1-SPEC |
| COD-INGEST-02 | REQ-INGEST-04 | FLD-INGEST-12 | 新增 | 对象写入时 | {instanceId}/{yyyyMMdd}/{exportId}.jfr，段间以 / 分隔 | 日期取上传时刻的 UTC 日期，格式 yyyyMMdd；各段按 RFC 3986 百分号编码；作为路径参数时，客户端对完整对象键整体做 RFC 3986 百分号编码（/ 编码为 %2F），服务端在路由匹配为单个路径段后解码，未编码的 / 视为多段并返回 400；解码后对象键长度不超过 512 字符；按实例每日分目录，不重置；exportId 缺失时由调用方按同格式提供对象键 | 否 | 便于定位与按前缀清理 | 是 | SRC-M1-SPEC |
| COD-INGEST-03 | REQ-INGEST-05 | FLD-INGEST-33 | 新增 | 查询时 | 发生时间与记录序号的组合游标 | 无流水，不重置 | 否 | 保证翻页稳定 | 是 | SRC-M1-SPEC |

#### <a id="spec-unit-requirement-field-rules"></a>明细：unit:requirement.field-rules
<!-- unit:requirement.field-rules -->
| 字段规则ID | 需求ID | 字段引用 | 规则类别 | 触发时机 | 条件 | 规则说明 | 阻断/提示 | 可观察结果 | Evidence ID |
|---|---|---|---|---|---|---|---|---|---|
| FRULE-INGEST-01 | REQ-INGEST-01 | FLD-INGEST-14 | 唯一性 | 批次写入时 | batchId 已存在且首次状态为 PERSISTED 或 PARTIAL | 复用首次结果，不新建批次 | 无 | 批次记录只有一条 | SRC-M1-SPEC |
| FRULE-INGEST-06 | REQ-INGEST-01 | FLD-INGEST-14 | 覆盖 | 同 batchId 重发时 | 首次状态为 REJECTED | 以同 batchId 新记录覆盖原记录并重新处理，不追加第二条记录 | 无 | 覆盖后同 batchId 只有一条批次记录，查询只返回覆盖后的记录 | SRC-M1-SPEC |
| FRULE-INGEST-02 | REQ-INGEST-02 | FLD-INGEST-01 | 唯一性 | 事件写入时 | eventId 已存在 | 跳过并计入跳过计数 | 无 | 事件记录不重复 | SRC-M1-SPEC |
| FRULE-INGEST-03 | REQ-INGEST-03 | FLD-INGEST-08 | 状态推进 | 事件落库时 | occurredAt 不早于当前最新时间 | 更新最新状态并按需追加历史行 | 无 | 最新状态与历史行一致 | SRC-M1-SPEC |
| FRULE-INGEST-04 | REQ-INGEST-01 | FLD-INGEST-15 | 状态迁移 | 处理结束或清理时 | 状态迁移合法 | 只允许前向迁移 | 阻断非法迁移 | 状态不回退 | SRC-M1-SPEC |
| FRULE-INGEST-05 | REQ-INGEST-06 | FLD-INGEST-20 | 计算 | 批次接收时 | 留存期已配置 | 留存截止时间等于接收时间加留存期 | 无 | 到期可查 | SRC-M1-SPEC |

#### <a id="spec-unit-requirement-field-linkages"></a>明细：unit:requirement.field-linkages
<!-- unit:requirement.field-linkages -->
| 联动规则ID | 需求ID | 触发字段引用 | 触发条件 | 影响字段引用 | 联动行为 | 失败/循环保护要求 | 可观察结果 | Evidence ID |
|---|---|---|---|---|---|---|---|---|
| LINK-INGEST-01 | REQ-INGEST-01 | FLD-INGEST-15 | 批次转入终态 | FLD-INGEST-16 | 记录接收时间与终态时间 | 终态写入一次，重复请求不覆盖 | 时间与状态一致 | SRC-M1-SPEC |
| LINK-INGEST-02 | REQ-INGEST-06 | FLD-INGEST-20 | 到达留存截止时间 | FLD-INGEST-15 | 置 EXPIRED 并删除对象，清理计数递增 | 删除失败不影响状态迁移，清理任务每 1 小时（初值可调）记录失败计数并重试下一周期 | 状态与对象一致性可核对 | SRC-M1-SPEC |
| LINK-INGEST-03 | REQ-INGEST-04 | FLD-INGEST-14 | 批次含对象引用 | FLD-INGEST-12 | 校验引用对象存在后才置 PERSISTED | 对象不存在时该事件计为失败，批次置 PARTIAL | 批次状态与失败项一致 | SRC-M1-SPEC |
| LINK-INGEST-04 | REQ-INGEST-04 | FLD-INGEST-35 | 清理任务每 1 小时（初值可调）运行 | FLD-INGEST-12 | 对象未被任何批次 payloadRef 引用且上传时间超过留存期时删除对象，清理对象数递增 | 已被引用的对象不得删除；删除失败记录失败计数并在下一周期重试 | 孤儿对象不再可下载且计数可核对 | SRC-M1-SPEC |

#### <a id="spec-unit-requirement-state-operations"></a>明细：unit:requirement.state-operations
<!-- unit:requirement.state-operations -->
| 状态规则ID | 需求ID | 当前状态 | 操作 | 允许角色 | 前置条件 | 目标状态 | 禁止/异常结果 | 审计要求 | Evidence ID |
|---|---|---|---|---|---|---|---|---|---|
| ST-INGEST-01 | REQ-INGEST-01 | 无 | 批次到达并通过认证 | ROLE-COLLECTOR | 凭据有效且具备上报权限 | RECEIVED | 未认证或权限不足不得进入 RECEIVED | 接收留痕 | SRC-M1-SPEC |
| ST-INGEST-02 | REQ-INGEST-01 | RECEIVED | 全部事件落库 | ROLE-SYSTEM | 校验通过 | PERSISTED | 有失败项时不得置 PERSISTED | 状态迁移留痕 | SRC-M1-SPEC |
| ST-INGEST-03 | REQ-INGEST-01 | RECEIVED | 部分事件失败 | ROLE-SYSTEM | 至少一条合法事件 | PARTIAL | 全部失败时不得置 PARTIAL | 状态迁移留痕 | SRC-M1-SPEC |
| ST-INGEST-04 | REQ-INGEST-01 | RECEIVED | 批头校验失败、全部事件非法或滞留超 5 分钟 | ROLE-SYSTEM | 元数据库可用且已记录 batchId | REJECTED | 存储不可用不得转 REJECTED；不得留下事件记录；须保留 batchId 与拒收原因 | 拒收原因留痕 | SRC-M1-SPEC |
| ST-INGEST-05 | REQ-INGEST-06 | PERSISTED、PARTIAL、REJECTED | 到达留存截止时间 | ROLE-SYSTEM | 留存期已配置 | EXPIRED | RECEIVED 不得直接转 EXPIRED | 清理留痕 | SRC-M1-SPEC |
| ST-INGEST-06 | REQ-INGEST-02 | PERSISTED、PARTIAL | 同 batchId 重发 | ROLE-COLLECTOR | 凭据有效 | 保持原状态 | 不得新建批次或重置状态 | 重发留痕 | SRC-M1-SPEC |
| ST-INGEST-07 | REQ-INGEST-06 | EXPIRED | 任意写入或下载 | ROLE-SYSTEM 与 ROLE-OPS | 无 | 保持 EXPIRED | 不得回退到可下载状态 | 拒绝留痕 | SRC-M1-SPEC |
| ST-INGEST-08 | REQ-INGEST-01 | REJECTED | 同 batchId 重发 | ROLE-COLLECTOR | 凭据有效且状态为 REJECTED | RECEIVED（同 batchId 新记录覆盖原记录，记录数不增加） | 不得追加第二条记录；不得在原记录上保留旧失败状态 | 重发与覆盖留痕；拒收计数不回退 | SRC-M1-SPEC |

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
| CTR-INGEST-01 | REQ-INGEST-01 | N/A | HTTP | 证据批次接收 | 接收事件与对象引用并持久化 | 入站，采集侧调用本服务 | HTTPS 与 JSON 批次 | 采集侧到接入侧单向 | PDA-PROBE | PDA-INGEST | v1，新增字段向后兼容 | 上报权限（ROLE-COLLECTOR）；鉴权方式为 G2 设计输入，见 Q-INGEST-03 | batchId 与 eventId 双重幂等；REJECTED 允许同 batchId 重发并以新记录覆盖原记录（不追加记录）；首次仍在 RECEIVED 且等待 5 秒未完成时返回 202 与当前状态 | 批头或全部事件非法回 400 BAD_BATCH 并保留 REJECTED 记录；元数据库不可用时回 503 且不写批次记录；对象存储不可用或处理超时回 503 并保留 RECEIVED 由滞留补偿处置 | 单批处理上限 30 秒，体积上限 5 MB，并发上限 4；调用方对 429 与 503 最多重试 3 次、指数退避 1/2/4 秒（可调），超限丢弃并计数 | batchId 与 eventId | SRC-M1-SPEC |
| CTR-INGEST-02 | REQ-INGEST-05 | N/A | HTTP | 证据查询与下载审计查询 | 按条件查询批次与事件，或按对象键与下载时间窗查询下载审计 | 入站，查询方调用本服务 | HTTPS 与 JSON | 接入侧到查询方单向 | ROLE-OPS | PDA-INGEST | v1，新增过滤条件向后兼容 | 查询权限（ROLE-OPS） | 只读 | 条件或游标非法回 BAD_QUERY；硬超时回 QUERY_TIMEOUT | 单次查询 p95 目标 3 秒、硬超时 10 秒，超时返回 503 QUERY_TIMEOUT 并允许最多 3 次指数退避 1/2/4 秒重试（可调）；分页上限 500 条 | traceId 与 batchId | SRC-M1-SPEC |
| CTR-INGEST-03 | REQ-INGEST-04 | N/A | HTTP | 证据包上传与下载 | 接收证据包对象并提供授权下载 | 双向，采集侧上传，查询方下载 | HTTPS 二进制流 | 双向 | ROLE-COLLECTOR 与 ROLE-OPS | PDA-INGEST | v1，对象键与校验和稳定 | 上传需上报权限（ROLE-COLLECTOR），下载需查询权限（ROLE-OPS）；未认证 401、无权限 403；鉴权方式为 G2 设计输入，见 Q-INGEST-03 | 对象键与校验和决定是否重复写入 | 未认证回 UNAUTHENTICATED，无权限回 FORBIDDEN，校验失败回 400，超限回 413 | 连接超时 5 秒、读取超时 60 秒，单对象上限 200 MB；可重试错误最多 3 次、指数退避 1/2/4 秒（可调），401 与 403 不重试 | objectKey 与下载调用方标识 | SRC-M1-SPEC |
| CTR-INGEST-04 | REQ-INGEST-09 | N/A | HTTP | 接入计数查询 | 按可选接收时间窗与结果状态查询接收批次、事件、失败、拒收与清理累计计数 | 入站，查询方调用本服务 | HTTPS 与 JSON | 接入侧到查询方单向 | ROLE-OPS | PDA-INGEST | v1，新增计数向后兼容 | 查询权限（ROLE-OPS） | 只读；支持 from、to、batchStatus 过滤，无参数时为全量累计 | 未认证回 401，无权限回 403，统计不可用回 503 | 单次查询硬超时 10 秒，允许最多 3 次指数退避 1/2/4 秒重试（可调） | 查询方标识 | SRC-M1-SPEC |

#### <a id="spec-unit-contract-operations"></a>明细：unit:contract.operations
<!-- unit:contract.operations -->
| Contract ID | Operation ID | 类型 | 方法/事件 | 路径/主题 | 操作语义 | 请求模型引用 | 响应模型引用 | 错误模型引用 | 成功条件 | 重复/部分成功结果 | Evidence ID |
|---|---|---|---|---|---|---|---|---|---|---|---|
| CTR-INGEST-01 | OP-INGEST-01 | HTTP | POST | /evidence/batches | 接收一批证据事件与对象引用 | MOD-INGEST-BATCH | MOD-INGEST-RESULT | contract.errors | 批次进入 PERSISTED；首次仍在 RECEIVED 且等待 5 秒未完成时返回 202 与首次当前状态 | 重复 batchId 返回首次结果；首次为 REJECTED 时覆盖重发；部分失败返回 PARTIAL；等待超时返回 202（batchStatus=RECEIVED） | SRC-M1-SPEC |
| CTR-INGEST-02 | OP-INGEST-02 | HTTP | GET | /evidence | 按条件查询批次与事件 | MOD-INGEST-QUERY | MOD-INGEST-LIST | contract.errors | 返回匹配记录与游标 | 无匹配返回空列表 | SRC-M1-SPEC |
| CTR-INGEST-03 | OP-INGEST-03 | HTTP | PUT | /evidence/objects/{objectKey} | 上传证据包对象（objectKey 整体 RFC 3986 编码后作为单路径段） | MOD-INGEST-OBJ | MOD-INGEST-RESULT | contract.errors | 对象写入且校验和一致 | 同键同校验和返回成功不重复写入 | SRC-M1-SPEC |
| CTR-INGEST-03 | OP-INGEST-04 | HTTP | GET | /evidence/objects/{objectKey} | 下载证据包对象（objectKey 整体 RFC 3986 编码后作为单路径段） | N/A | MOD-INGEST-OBJ | contract.errors | 返回对象流并留审计 | 未授权返回 403，已过期返回 400 | SRC-M1-SPEC |
| CTR-INGEST-04 | OP-INGEST-05 | HTTP | GET | /evidence/stats | 查询接入计数（可选 from、to、batchStatus） | MOD-INGEST-STATS（查询参数 from、to、batchStatus） | MOD-INGEST-STATS | contract.errors | 返回五项累计计数（无参数时为全量累计） | 只读，重复调用不改变计数 | SRC-M1-SPEC |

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
| CTR-INGEST-01 | MOD-INGEST-BATCH | 入站 | events[].eventType | 事件类型 | 证据事件 | FLD-INGEST-06 | 枚举 | 必填 | 入口、方法、SQL、触发、导出、状态收敛 | 原样存储 | 非法值该事件计为失败 | 否 | 新增枚举值需兼容 | SRC-M1-SPEC |
| CTR-INGEST-01 | MOD-INGEST-BATCH | 入站 | events[].occurredAt | 事件发生时间 | 证据事件 | FLD-INGEST-07 | 时间戳 | 必填 | 毫秒 | 原样存储 | 缺失该事件计为失败 | 否 | 无 | SRC-M1-SPEC |
| CTR-INGEST-01 | MOD-INGEST-BATCH | 入站 | events[].status | 节点状态 | 证据事件 | FLD-INGEST-08 | 枚举 | 必填 | RUNNING、COMPLETED、UNKNOWN_END | 原样存储 | 非法值该事件计为失败 | 否 | 新增枚举值需兼容 | SRC-M1-SPEC |
| CTR-INGEST-01 | MOD-INGEST-BATCH | 入站 | events[].payloadRef | 对象存储键 | 证据包 | FLD-INGEST-12 | 字符串 | 可空 | 512 字符 | 校验对象存在后存储 | 对象不存在该事件计为失败 | 否 | 无 | SRC-M1-SPEC |
| CTR-INGEST-01 | MOD-INGEST-BATCH | 入站 | events[].checksum | 对象校验和 | 证据包 | FLD-INGEST-13 | 字符串 | 可空 | SHA-256 十六进制小写 64 字符 | 与对象 SHA-256 摘要比对 | 不一致该事件计为失败 | 否 | 无 | SRC-M1-SPEC |
| CTR-INGEST-01 | MOD-INGEST-BATCH | 入站 | events[].sqlTemplate | SQL 模板 | 证据事件 | FLD-INGEST-11 | 字符串 | 可空 | 2048 字符 | 原样存储，不接收参数值 | 空值省略 | 是 | 无 | SRC-M1-SPEC |
| CTR-INGEST-01 | MOD-INGEST-BATCH | 入站 | lostCount | 丢失计数 | 证据批次 | FLD-INGEST-17 | 整数 | 可空 | 非负 | 原样存储 | 空值写 0 | 否 | 无 | SRC-M1-SPEC |
| CTR-INGEST-01 | MOD-INGEST-BATCH | 入站 | coverageRange | 覆盖区间 | 证据批次 | FLD-INGEST-18 | 时间区间 | 可空 | ISO 8601 | 原样存储 | 空值省略 | 否 | 无 | SRC-M1-SPEC |
| CTR-INGEST-01 | MOD-INGEST-RESULT | 出站 | batchId | 批次标识 | 证据批次 | FLD-INGEST-14 | 字符串 | 必填 | 36 字符 | 原样回显 | 无 | 否 | 无 | SRC-M1-SPEC |
| CTR-INGEST-01 | MOD-INGEST-RESULT | 出站 | batchStatus | 批次状态 | 证据批次 | FLD-INGEST-15 | 枚举 | 必填 | PERSISTED、PARTIAL、REJECTED、RECEIVED（仅 202 幂等重发等待超时） | 服务端判定后回显；202 时为首次当前状态 RECEIVED | 无 | 否 | 新增枚举值需兼容 | SRC-M1-SPEC |
| CTR-INGEST-01 | MOD-INGEST-RESULT | 出站 | acceptedCount | 已接收事件数 | 证据批次 | FLD-INGEST-29 | 整数 | 必填 | 非负 | 落库成功的事件数 | 无 | 否 | 无 | SRC-M1-SPEC |
| CTR-INGEST-01 | MOD-INGEST-RESULT | 出站 | skippedCount | 跳过事件数 | 证据事件 | FLD-INGEST-30 | 整数 | 可空 | 非负 | 重复 eventId 的条数 | 空值写 0 | 否 | 新增字段向后兼容 | SRC-M1-SPEC |
| CTR-INGEST-01 | MOD-INGEST-RESULT | 出站 | rejectedEvents[] | 失败事件列表 | 证据事件 | FLD-INGEST-31 | 数组 | 可空 | 含 eventId 与原因 | PARTIAL 与全部事件非法时列出 | 空数组表示无失败项 | 否 | 新增字段向后兼容 | SRC-M1-SPEC |
| CTR-INGEST-01 | MOD-INGEST-RESULT | 出站 | httpStatus | 响应状态码 | 证据批次 | N/A（响应元数据） | 整数 | 必填 | 200 或 202 | 200 表示处理完成；202 表示首次仍在 RECEIVED，响应体含 batchId、batchStatus=RECEIVED、acceptedCount=0、skippedCount=0、rejectedEvents=[] | 无 | 否 | 无 | SRC-M1-SPEC |
| CTR-INGEST-02 | MOD-INGEST-QUERY | 入站 | instanceId | 实例标识 | 证据批次 | FLD-INGEST-05 | 字符串 | 可空 | 64 字符 | 等值过滤 | 空值不过滤 | 否 | 无 | SRC-M1-SPEC |
| CTR-INGEST-02 | MOD-INGEST-QUERY | 入站 | traceId | 链路标识 | 证据事件 | FLD-INGEST-03 | 字符串 | 可空 | 32 至 64 字符 | 等值过滤 | 空值不过滤 | 否 | 无 | SRC-M1-SW |
| CTR-INGEST-02 | MOD-INGEST-QUERY | 入站 | nodeId | 节点键 | 证据事件 | FLD-INGEST-02 | 字符串 | 可空 | 128 字符 | 等值过滤 | 空值不过滤 | 否 | 无 | SRC-M1-SPEC |
| CTR-INGEST-02 | MOD-INGEST-QUERY | 入站 | objectKey | 对象键 | 证据包 | FLD-INGEST-12 | 字符串 | 可空 | 512 字符 | view 为 DOWNLOAD_AUDIT 时等值过滤 | 空值不过滤 | 否 | 无 | SRC-M1-SPEC |
| CTR-INGEST-02 | MOD-INGEST-QUERY | 入站 | batchStatus | 批次状态 | 证据批次 | FLD-INGEST-15 | 枚举 | 可空 | 五个取值 | 等值过滤 | 空值不过滤 | 否 | 无 | SRC-M1-SPEC |
| CTR-INGEST-02 | MOD-INGEST-QUERY | 入站 | from | 起始时间 | 证据事件 | FLD-INGEST-07 | 时间戳 | 可空 | 毫秒 | EVENT 视图为发生时间下限，DOWNLOAD_AUDIT 视图为下载时间下限 | 空值不设下限 | 否 | 无 | SRC-M1-SPEC |
| CTR-INGEST-02 | MOD-INGEST-QUERY | 入站 | to | 截止时间 | 证据事件 | FLD-INGEST-07 | 时间戳 | 可空 | 毫秒 | EVENT 视图为发生时间上限，DOWNLOAD_AUDIT 视图为下载时间上限 | 空值不设上限 | 否 | 无 | SRC-M1-SPEC |
| CTR-INGEST-02 | MOD-INGEST-QUERY | 入站 | view | 查询视图 | 查询结果 | FLD-INGEST-37 | 枚举 | 可空，默认 EVENT | EVENT、DOWNLOAD_AUDIT | EVENT 返回事件记录；DOWNLOAD_AUDIT 返回下载审计 | 非法值回 BAD_QUERY | 否 | 新增枚举值需兼容 | SRC-M1-SPEC |
| CTR-INGEST-02 | MOD-INGEST-QUERY | 入站 | cursor | 分页游标 | 查询结果 | FLD-INGEST-33 | 字符串 | 可空 | 组合游标 | 从游标处继续 | 非法游标回 BAD_QUERY | 否 | 无 | SRC-M1-SPEC |
| CTR-INGEST-02 | MOD-INGEST-QUERY | 入站 | limit | 每页条数 | 查询结果 | FLD-INGEST-36 | 整数 | 可空，默认 100 | 1 至 500 | 超过 500 回 BAD_QUERY | 空值取默认 | 否 | 无 | SRC-M1-SPEC |
| CTR-INGEST-02 | MOD-INGEST-LIST | 出站 | items[] | 记录列表 | 查询结果 | FLD-INGEST-34 | 数组 | 必填 | EVENT 视图每条含批次字段与嵌套 events[]；DOWNLOAD_AUDIT 视图每条含下载审计字段 | EVENT 视图按发生时间倒序，DOWNLOAD_AUDIT 视图按下载时间倒序 | 无匹配返回空数组 | 否 | 新增字段向后兼容 | SRC-M1-SPEC |
| CTR-INGEST-02 | MOD-INGEST-LIST | 出站 | items[].batchId | 批次标识 | 证据批次 | FLD-INGEST-14 | 字符串 | 必填 | 36 字符 | 原样返回 | 无 | 否 | 无 | SRC-M1-SPEC |
| CTR-INGEST-02 | MOD-INGEST-LIST | 出站 | items[].batchStatus | 批次状态 | 证据批次 | FLD-INGEST-15 | 枚举 | 必填 | RECEIVED、PERSISTED、PARTIAL、REJECTED、EXPIRED | 原样返回 | 无 | 否 | 新增枚举值需兼容 | SRC-M1-SPEC |
| CTR-INGEST-02 | MOD-INGEST-LIST | 出站 | items[].instanceId | 实例标识 | 证据批次 | FLD-INGEST-05 | 字符串 | 必填 | 64 字符 | 原样返回 | 无 | 否 | 无 | SRC-M1-SPEC |
| CTR-INGEST-02 | MOD-INGEST-LIST | 出站 | items[].receivedAt | 接收时间 | 证据批次 | FLD-INGEST-16 | 时间戳 | 必填 | 毫秒 | 原样返回 | 无 | 否 | 无 | SRC-M1-SPEC |
| CTR-INGEST-02 | MOD-INGEST-LIST | 出站 | items[].exportId | 导出包标识 | 证据包 | FLD-INGEST-19 | 字符串 | 可空 | 36 字符 | 原样返回 | 空值省略该键 | 否 | 无 | SRC-M1-SPEC |
| CTR-INGEST-02 | MOD-INGEST-LIST | 出站 | items[].events[] | 事件数组 | 证据事件 | FLD-INGEST-34 | 数组 | 必填 | 嵌套的事件字段列表 | 按事件接收顺序返回 | 无事件时为空数组 | 否 | 新增字段向后兼容 | SRC-M1-SPEC |
| CTR-INGEST-02 | MOD-INGEST-LIST | 出站 | items[].events[].eventId | 事件幂等键 | 证据事件 | FLD-INGEST-01 | 字符串 | 必填 | UUID | 原样返回 | 无 | 否 | 无 | SRC-M1-SPEC |
| CTR-INGEST-02 | MOD-INGEST-LIST | 出站 | items[].events[].nodeId | 节点键 | 证据事件 | FLD-INGEST-02 | 字符串 | 必填 | 128 字符 | 原样返回 | 无 | 否 | 无 | SRC-M1-SPEC |
| CTR-INGEST-02 | MOD-INGEST-LIST | 出站 | items[].events[].traceId | 链路标识 | 证据事件 | FLD-INGEST-03 | 字符串 | 必填 | 32 至 64 字符或 TRACE_MISSING | 原样返回 | 无 | 否 | 无 | SRC-M1-SW |
| CTR-INGEST-02 | MOD-INGEST-LIST | 出站 | items[].events[].spanId | 片段标识 | 证据事件 | FLD-INGEST-04 | 字符串 | 必填 | 16 至 32 字符或 TRACE_MISSING | 原样返回 | 无 | 否 | 无 | SRC-M1-SW |
| CTR-INGEST-02 | MOD-INGEST-LIST | 出站 | items[].events[].eventType | 事件类型 | 证据事件 | FLD-INGEST-06 | 枚举 | 必填 | 入口、方法、SQL、触发、导出、状态收敛 | 原样返回 | 无 | 否 | 新增枚举值需兼容 | SRC-M1-SPEC |
| CTR-INGEST-02 | MOD-INGEST-LIST | 出站 | items[].events[].occurredAt | 事件发生时间 | 证据事件 | FLD-INGEST-07 | 时间戳 | 必填 | 毫秒 | 原样返回 | 无 | 否 | 无 | SRC-M1-SPEC |
| CTR-INGEST-02 | MOD-INGEST-LIST | 出站 | items[].events[].status | 节点状态 | 证据事件 | FLD-INGEST-08 | 枚举 | 必填 | RUNNING、COMPLETED、UNKNOWN_END | 原样返回 | 无 | 否 | 新增枚举值需兼容 | SRC-M1-SPEC |
| CTR-INGEST-02 | MOD-INGEST-LIST | 出站 | items[].events[].sqlTemplate | SQL 模板 | 证据事件 | FLD-INGEST-11 | 字符串 | 可空 | 2048 字符 | 原样返回，不含参数值 | 空值省略该键 | 是 | 无 | SRC-M1-SPEC |
| CTR-INGEST-02 | MOD-INGEST-LIST | 出站 | items[].events[].payloadRef | 对象存储键 | 证据包 | FLD-INGEST-12 | 字符串 | 可空 | 512 字符 | 原样返回 | 空值省略该键 | 否 | 无 | SRC-M1-SPEC |
| CTR-INGEST-02 | MOD-INGEST-LIST | 出站 | items[].events[].checksum | 对象校验和 | 证据包 | FLD-INGEST-13 | 字符串 | 可空 | SHA-256 十六进制小写 64 字符 | 原样返回 | 空值省略该键 | 否 | 无 | SRC-M1-SPEC |
| CTR-INGEST-02 | MOD-INGEST-LIST | 出站 | items[].downloadAuditId | 下载审计标识 | 下载审计 | FLD-INGEST-26 | 字符串 | 必填（DOWNLOAD_AUDIT 视图） | 36 字符 | 原样返回 | EVENT 视图不返回该键 | 否 | 新增视图字段向后兼容 | SRC-M1-SPEC |
| CTR-INGEST-02 | MOD-INGEST-LIST | 出站 | items[].downloadTime | 下载时间 | 下载审计 | FLD-INGEST-27 | 时间戳 | 必填（DOWNLOAD_AUDIT 视图） | 毫秒 | 原样返回 | EVENT 视图不返回该键 | 否 | 新增视图字段向后兼容 | SRC-M1-SPEC |
| CTR-INGEST-02 | MOD-INGEST-LIST | 出站 | items[].downloaderId | 下载调用方标识 | 下载审计 | FLD-INGEST-28 | 字符串 | 必填（DOWNLOAD_AUDIT 视图） | 128 字符 | 原样返回 | EVENT 视图不返回该键 | 是 | 新增视图字段向后兼容 | SRC-M1-SPEC |
| CTR-INGEST-02 | MOD-INGEST-LIST | 出站 | items[].objectKey | 对象键 | 证据包 | FLD-INGEST-12 | 字符串 | 必填（DOWNLOAD_AUDIT 视图） | 512 字符 | 原样返回 | EVENT 视图不返回该键 | 否 | 新增视图字段向后兼容 | SRC-M1-SPEC |
| CTR-INGEST-02 | MOD-INGEST-LIST | 出站 | nextCursor | 下一页游标 | 查询结果 | FLD-INGEST-33 | 字符串 | 可空 | 组合游标 | 末页为空 | 无 | 否 | 无 | SRC-M1-SPEC |
| CTR-INGEST-02 | MOD-INGEST-LIST | 出站 | total | 匹配总数 | 查询结果 | FLD-INGEST-32 | 整数 | 必填 | 非负 | 精确计数 | 无 | 否 | 无 | SRC-M1-SPEC |
| CTR-INGEST-02 | MOD-INGEST-LIST | 出站 | gap | 缺口提示 | 证据批次 | FLD-INGEST-18 | 字符串 | 可空 | 文本 | 由覆盖区间与丢失计数生成 | 无缺口时不返回该键 | 否 | 无 | SRC-M1-SPEC |
| CTR-INGEST-03 | MOD-INGEST-OBJ | 入站 | objectKey | 对象键 | 证据包 | FLD-INGEST-12 | 字符串 | 必填 | 解码后 512 字符 | 路径参数整体按 RFC 3986 百分号编码传输，服务端在单路径段匹配后解码并原样存储；未编码的 / 视为多段并回 BAD_BATCH | 缺失回 BAD_BATCH | 否 | 无 | SRC-M1-SPEC |
| CTR-INGEST-03 | MOD-INGEST-OBJ | 入站 | checksum | 对象校验和 | 证据包 | FLD-INGEST-13 | 字符串 | 必填 | SHA-256 十六进制小写 64 字符 | 按 SHA-256 计算后比对 | 不一致回 CHECKSUM_MISMATCH | 否 | 无 | SRC-M1-SPEC |
| CTR-INGEST-03 | MOD-INGEST-OBJ | 入站 | contentLength | 对象字节数 | 证据包 | FLD-INGEST-13 | 整数 | 必填 | 0 至 209715200 | 超过上限回 OBJECT_TOO_LARGE | 缺失回 BAD_BATCH | 否 | 无 | SRC-M1-SPEC |
| CTR-INGEST-03 | MOD-INGEST-RESULT | 出站 | objectKey | 对象键 | 证据包 | FLD-INGEST-12 | 字符串 | 必填 | 512 字符 | 写入后回显 | 无 | 否 | 无 | SRC-M1-SPEC |
| CTR-INGEST-03 | MOD-INGEST-RESULT | 出站 | objectUploadTime | 对象上传时间 | 证据包 | FLD-INGEST-35 | 时间戳 | 必填 | 毫秒 | 服务端时钟 | 无 | 否 | 无 | SRC-M1-SPEC |
| CTR-INGEST-03 | MOD-INGEST-RESULT | 出站 | checksum | 对象校验和 | 证据包 | FLD-INGEST-13 | 字符串 | 必填 | SHA-256 十六进制小写 64 字符 | 回显计算值 | 无 | 否 | 无 | SRC-M1-SPEC |
| CTR-INGEST-03 | MOD-INGEST-OBJ | 出站 | objectStream | 对象字节流 | 证据包 | FLD-INGEST-12 | 二进制流 | 必填 | 无 | 授权后返回 | 无权限回 FORBIDDEN | 否 | 无 | SRC-M1-SPEC |
| CTR-INGEST-04 | MOD-INGEST-STATS | 入站 | from | 处理接收时间下限 | 接入计数 | FLD-INGEST-16 | 时间戳 | 可空 | 毫秒 | 按计数事件对应的接收时间过滤下限 | 空值不设下限 | 否 | 新增参数向后兼容 | SRC-M1-SPEC |
| CTR-INGEST-04 | MOD-INGEST-STATS | 入站 | to | 处理接收时间上限 | 接入计数 | FLD-INGEST-16 | 时间戳 | 可空 | 毫秒 | 按计数事件对应的接收时间过滤上限 | 空值不设上限 | 否 | 新增参数向后兼容 | SRC-M1-SPEC |
| CTR-INGEST-04 | MOD-INGEST-STATS | 入站 | batchStatus | 结果状态过滤 | 接入计数 | FLD-INGEST-15 | 枚举 | 可空 | 五个取值 | 按处理流水的结果状态过滤；cleanedObjectCount 不受该参数影响 | 空值不过滤 | 否 | 新增参数向后兼容 | SRC-M1-SPEC |
| CTR-INGEST-04 | MOD-INGEST-STATS | 出站 | receivedBatchCount | 接收批次数 | 接入计数 | FLD-INGEST-21 | 整数 | 必填 | 非负 | 按处理流水累计；可按 batchStatus 与接收时间窗过滤 | 无 | 否 | 新增字段向后兼容 | SRC-M1-SPEC |
| CTR-INGEST-04 | MOD-INGEST-STATS | 出站 | receivedEventCount | 接收事件数 | 接入计数 | FLD-INGEST-22 | 整数 | 必填 | 非负 | 落库成功事件累计 | 无 | 否 | 新增字段向后兼容 | SRC-M1-SPEC |
| CTR-INGEST-04 | MOD-INGEST-STATS | 出站 | failedEventCount | 失败事件数 | 接入计数 | FLD-INGEST-23 | 整数 | 必填 | 非负 | 校验失败事件累计 | 无 | 否 | 新增字段向后兼容 | SRC-M1-SPEC |
| CTR-INGEST-04 | MOD-INGEST-STATS | 出站 | rejectedBatchCount | 拒收批次数 | 接入计数 | FLD-INGEST-24 | 整数 | 必填 | 非负 | 按处理流水累计进入 REJECTED 的次数，覆盖不回退 | 无 | 否 | 新增字段向后兼容 | SRC-M1-SPEC |
| CTR-INGEST-04 | MOD-INGEST-STATS | 出站 | cleanedObjectCount | 清理对象数 | 接入计数 | FLD-INGEST-25 | 整数 | 必填 | 非负 | 按清理时间窗累计清理任务删除对象数，batchStatus 不适用 | 无 | 否 | 新增字段向后兼容 | SRC-M1-SPEC |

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
| CTR-INGEST-02 | OP-INGEST-02 | ERR-INGEST-07 | 400 | BAD_QUERY | 条件非法或游标非法 | 查询条件无效 | 否 | 调整条件后重试 | traceId | SRC-M1-SPEC |
| CTR-INGEST-02 | OP-INGEST-02 | ERR-INGEST-08 | 401 | UNAUTHENTICATED | 凭据缺失或无效 | 未认证 | 否 | 重新取得凭据 | traceId | SRC-M1-SPEC |
| CTR-INGEST-02 | OP-INGEST-02 | ERR-INGEST-09 | 403 | FORBIDDEN | 无查询权限 | 无权限 | 否 | 申请授权 | traceId | SRC-M1-SPEC |
| CTR-INGEST-03 | OP-INGEST-03 | ERR-INGEST-10 | 400 | CHECKSUM_MISMATCH | 上传校验和与内容不符 | 对象校验失败 | 否 | 丢弃该证据包并计入丢失计数与缺口，不重试、不自动重建后重传（`CONFIRM-M1-24`） | objectKey | SRC-M1-SPEC |
| CTR-INGEST-03 | OP-INGEST-03 | ERR-INGEST-11 | 400 | SENSITIVE_CONTENT | 对象命中敏感模式 | 内含敏感内容 | 否 | 丢弃该证据包并告警 | objectKey | SRC-M1-SPEC |
| CTR-INGEST-03 | OP-INGEST-03 | ERR-INGEST-12 | 413 | OBJECT_TOO_LARGE | 单个对象超过 200 MB | 对象过大 | 否 | 丢弃该证据包并计入丢失计数与缺口，不重试（`CONFIRM-M1-23`） | objectKey | SRC-M1-SPEC |
| CTR-INGEST-03 | OP-INGEST-04 | ERR-INGEST-13 | 400 | OBJECT_EXPIRED | 对象已过期或不存在 | 对象不可用 | 否 | 记录缺失，不再重试 | objectKey | SRC-M1-SPEC |
| CTR-INGEST-03 | OP-INGEST-04 | ERR-INGEST-14 | 403 | FORBIDDEN | 无查询权限 | 无权限 | 否 | 申请授权 | 调用方标识 | SRC-M1-SPEC |
| CTR-INGEST-03 | OP-INGEST-03 | ERR-INGEST-15 | 401 | UNAUTHENTICATED | 上传请求凭据缺失或无效 | 未认证 | 否 | 重新取得凭据后重传；停止上传并计数 | objectKey | SRC-M1-SPEC |
| CTR-INGEST-03 | OP-INGEST-03 | ERR-INGEST-16 | 403 | FORBIDDEN | 凭据有效但无上报权限 | 无权限 | 否 | 停止上传并告警 | objectKey | SRC-M1-SPEC |
| CTR-INGEST-02 | OP-INGEST-02 | ERR-INGEST-17 | 503 | QUERY_TIMEOUT | 查询超过硬超时 10 秒 | 查询超时 | 是 | 按最多 3 次、指数退避 1/2/4 秒重试；超限丢弃并计数 | traceId | SRC-M1-SPEC |
| CTR-INGEST-04 | OP-INGEST-05 | ERR-INGEST-17 | 503 | QUERY_TIMEOUT | 计数查询超过硬超时 10 秒 | 查询超时 | 是 | 按最多 3 次、指数退避 1/2/4 秒重试；超限丢弃并计数 | 查询方标识 | SRC-M1-SPEC |

#### <a id="spec-unit-requirement-sequence-diagram"></a>明细：unit:requirement.sequence-diagram
<!-- unit:requirement.sequence-diagram -->

```mermaid
sequenceDiagram
    participant P as 采集侧
    participant I as 接入服务
    participant D as 元数据库
    participant S as 对象存储
    participant Q as 运维值班人员
    P->>I: REQ-INGEST-04 上传证据包与校验和
    alt BDD-INGEST-16 未认证
        I-->>P: 401 ERR-INGEST-15
    else BDD-INGEST-17 无上报权限
        I-->>P: 403 ERR-INGEST-16
    else BDD-INGEST-13 校验和不符或命中敏感内容
        I-->>P: 400 拒绝写入
    else ERR-INGEST-12 超过 200 MB
        I-->>P: 413 拒绝写入
    else BDD-INGEST-14 校验通过
        I->>S: RULE-INGEST-06 写入对象并记录上传时间
        S-->>I: 写入成功
        I-->>P: 对象键、校验和与上传时间
    end
    P->>I: REQ-INGEST-01 提交批次
    alt BDD-INGEST-12 未认证或无权限
        I-->>P: 401 或 403
    else BDD-INGEST-03 批次键已存在且为 PERSISTED 或 PARTIAL
        I-->>P: 返回首次结果
    else BDD-INGEST-22 批次键已存在且首次仍在 RECEIVED
        I-->>P: 等待 5 秒，未完成返回 202 与首次当前状态 RECEIVED
    else BDD-INGEST-02 批头校验失败
        I->>D: RULE-INGEST-01 写入 REJECTED 记录且事件数为 0
        I-->>P: 400 BAD_BATCH
    else BDD-INGEST-18 全部事件非法
        I->>D: RULE-INGEST-15 写入 REJECTED 记录且事件数为 0
        I-->>P: 400 BAD_BATCH 与全部失败事件
    else ERR-INGEST-04 或 ERR-INGEST-05 并发或体积超限
        I-->>P: 429 或 413
    else ERR-INGEST-06 存储不可用
        I-->>P: 整批回滚返回 503；元数据库不可用不写批次记录，否则保留 RECEIVED 由补偿处置
    else BDD-INGEST-01 正常处理
        I->>D: RULE-INGEST-03 与 RULE-INGEST-04 去重并收敛节点状态
        alt 全部成功
            I-->>P: PERSISTED 与已接收计数
        else BDD-INGEST-05 部分失败
            I-->>P: PARTIAL 与失败事件列表
        end
    end
    Q->>I: REQ-INGEST-05 查询或下载
    alt BDD-INGEST-11 有查询权限且未超时
        I->>D: RULE-INGEST-11 读取记录
        I-->>Q: 记录、游标与总数
    else ERR-INGEST-17 硬超时 10 秒
        I-->>Q: 503 QUERY_TIMEOUT 并允许有限重试
    else ERR-INGEST-09 无权限
        I-->>Q: 403
    end
    Q->>I: REQ-INGEST-09 查询接入计数
    alt BDD-INGEST-15 有查询权限且未超时
        I->>D: RULE-INGEST-14 读取计数
        I-->>Q: 五项计数
    else ERR-INGEST-17 硬超时 10 秒
        I-->>Q: 503 QUERY_TIMEOUT
    end
```

### A6.4. 复杂流程

#### <a id="spec-unit-requirement-processes"></a>明细：unit:requirement.processes
<!-- unit:requirement.processes -->
| 流程ID | 需求ID | 流程类型 | 触发 | 角色动作 | 系统处理 | 状态变化 | 下游影响 | 可观察结果 |
|---|---|---|---|---|---|---|---|---|
| FLOW-INGEST-01 | REQ-INGEST-01 | 接收 | 批次到达 | ROLE-COLLECTOR 提交批次 | 认证、校验、去重、落库；REJECTED 批次同 batchId 重发时以新记录覆盖原记录，不追加记录 | 无到 RECEIVED 再到 PERSISTED、PARTIAL 或 REJECTED | 查询可见 | 批次状态与计数可查 |
| FLOW-INGEST-02 | REQ-INGEST-03 | 更新 | 事件落库 | 无 | 按节点键与发生时间更新最新状态并追加历史 | 节点最新状态变化 | 查询可见 | 最新状态与历史行一致 |
| FLOW-INGEST-03 | REQ-INGEST-04 | 对象 | 证据包上传或下载 | ROLE-COLLECTOR 上传、ROLE-OPS 下载 | 鉴权、校验和比对、敏感扫描、存储写入并记录上传时间、授权下载与审计 | 对象写入或读取 | 证据包可取回 | 对象键、上传时间与审计记录可查 |
| FLOW-INGEST-04 | REQ-INGEST-06 | 清理 | 每 1 小时清理任务与独立的 1 分钟滞留补偿扫描到达（初值可调） | ROLE-MAINT 查看清理结果 | 到期批次置 EXPIRED 并删除对象；孤儿对象按上传时间同日到期删除；RECEIVED 超过 5 分钟由 1 分钟扫描置 REJECTED | 终态到 EXPIRED 或 RECEIVED 到 REJECTED | 存储释放 | 清理与拒收计数可查 |
| FLOW-INGEST-05 | REQ-INGEST-05 | 查询 | 查询请求到达 | ROLE-OPS 提交条件 | 鉴权、过滤、排序、分页；超时返回 QUERY_TIMEOUT | 无状态变化 | 无 | 记录、游标与总数可核对 |
| FLOW-INGEST-06 | REQ-INGEST-09 | 查询 | 计数查询请求到达 | ROLE-OPS 发起查询 | 鉴权并读取五项计数；超时返回 QUERY_TIMEOUT | 无状态变化 | 无 | 五项计数可核对 |

#### <a id="spec-unit-requirement-flowchart"></a>明细：unit:requirement.flowchart
<!-- unit:requirement.flowchart -->

```mermaid
flowchart TD
    A["批次到达 REQ-INGEST-01"] --> B{"认证与权限 RULE-INGEST-13"}
    B -->|未认证或无权限 ERR-INGEST-02| B1["返回 401 或 403"]
    B -->|通过| C{"batchId 已存在 RULE-INGEST-02"}
    C -->|"PERSISTED 或 PARTIAL BDD-INGEST-03"| C1["返回首次结果"]
    C -->|"REJECTED 重发 ST-INGEST-08"| C3["覆盖原记录后重新处理"]
    C -->|"RECEIVED 且等待超时 BDD-INGEST-22"| C4["返回 202 与首次当前状态"]
    C -->|不存在| D{"体积与并发 RULE-INGEST-08"}
    C3 --> D
    D -->|超过 5 MB ERR-INGEST-04| D1["返回 413"]
    D -->|并发超过 4 ERR-INGEST-05| D2["返回 429"]
    D -->|通过| E{"批头校验 RULE-INGEST-01"}
    E -->|失败 ERR-INGEST-01| E1["写入 REJECTED 且事件数为 0"]
    E -->|通过| F["逐条校验事件 RULE-INGEST-05"]
    F --> F2{"全部事件非法 RULE-INGEST-15"}
    F2 -->|是 BDD-INGEST-18| E2["写入 REJECTED，acceptedCount=0 并列出全部失败事件"]
    F2 -->|否| G{"eventId 已存在 RULE-INGEST-03"}
    G -->|是| G1["跳过并计数"]
    G -->|否| H["按 nodeId 与 occurredAt 更新状态 RULE-INGEST-04"]
    H --> I{"存储写入 RULE-INGEST-12"}
    I -->|失败或超时 ERR-INGEST-06| I1["整批回滚并返回 503；不写 REJECTED"]
    I -->|成功| J{"是否存在失败事件"}
    J -->|否 BDD-INGEST-01| K["PERSISTED ST-INGEST-02"]
    J -->|是 BDD-INGEST-05| L["PARTIAL 并返回失败列表 ST-INGEST-03"]
    K --> M["计数更新 RULE-INGEST-14"]
    L --> M
    E1 --> M
    E2 --> M
    M --> N["结束"]
    C1 --> N
    C4 --> N
    D1 --> N
    D2 --> N
    I1 --> N
    O["清理周期到达 REQ-INGEST-06"] --> P{"超过留存期且状态可清理 RULE-INGEST-10"}
    P -->|是 BDD-INGEST-10| Q["置 EXPIRED 并删除对象 ST-INGEST-05"]
    P -->|否| O2{"孤儿对象超过留存期 RULE-INGEST-16"}
    O2 -->|是 BDD-INGEST-20| Q3["删除孤儿对象并计入清理对象数"]
    O2 -->|否| R["跳过"]
    R2["滞留补偿扫描每 1 分钟到达 RULE-INGEST-17"] --> P2{"批次处于 RECEIVED 超过 5 分钟 RULE-INGEST-17"}
    P2 -->|是 BDD-INGEST-21| Q2["置 REJECTED 并计入拒收数"]
    P2 -->|否| R3["跳过"]
    Q --> S["结束"]
    Q2 --> S
    Q3 --> S
    R --> S
    R3 --> S
    T["查询请求 REQ-INGEST-05"] --> U{"条件与游标合法 RULE-INGEST-11"}
    U -->|否 ERR-INGEST-07| V["返回 400 BAD_QUERY"]
    U -->|是| U2{"超过硬超时 10 秒"}
    U2 -->|是 ERR-INGEST-17| V2["返回 503 QUERY_TIMEOUT"]
    U2 -->|否 BDD-INGEST-11| W["返回记录与游标"]
    V --> X["结束"]
    V2 --> X
    W --> X
    Y["计数查询 REQ-INGEST-09"] --> Z{"查询权限 RULE-INGEST-13"}
    Z -->|否 ERR-INGEST-09| Z1["返回 403"]
    Z -->|是 BDD-INGEST-15| Z2["返回五项计数"]
    Z1 --> Z3["结束"]
    Z2 --> Z3
```
