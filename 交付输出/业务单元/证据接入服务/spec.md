---
schemaVersion: "5.0"
specSetId: "SPECSET-PDA-COSMIC7"
specSetVersion: "0.1.0"
unitId: "PDA-INGEST"
unitType: "API"
version: "0.1.0"
previousVersion: "N/A"
changeLevel: "INITIAL"
status: "DRAFT"
title: "证据接入服务"
owner: "监控工程维护方"
acceptanceOwner: "项目方"
contextRef: "CTX-PROJECT"
sharedRefs: "N/A"
baselineState: "NEW"
---

# 证据接入服务 · M1 需求候选

> 状态 `DRAFT`：本文件是 M1 需求候选，尚未在 `manifest.md` 登记，未进入任何 Snapshot，不构成 G1 通过。接入侧是 M1 新增范围，M0 没有对应源码与部署形态。

| 项目 | 结论 |
|---|---|
| 文档 | `PDA-INGEST` v0.1.0（候选，2026-11-24） |
| 职责 | 接入与留存：监控工程维护方；验收：项目方 |
| 依赖 | `PDA-PROBE`（出站契约）；`API-PDA-MONITOR`（Trace 关联参照） |
| 来源 | [M1 需求候选](../../项目级材料/M1需求候选.md)；A-1.0 §2.4 与 M1 定义 |

## 0. 概述与边界

### 0.1 一句话说明

接收采集侧异步上报的证据批次，按幂等键去重后把元数据写入关系库、大对象写入 S3 兼容存储，并对外提供按实例、请求与时间窗检索证据的能力；缺数据时明确标注缺口，而不是静默补零。

### 0.2 边界

- 纳入：批次接收与校验、幂等入库、大对象存储、证据检索、缺口与丢失计数呈现、过期清理。
- 不做：SQL/线程/异步的执行关系图（M2）、AI 调查与报告（M3）、完整 RBAC 与审计（M4）；这些阶段只能消费本 Unit 的契约，不得反向依赖其内部表结构。
- 不改动：SkyWalking OAP、BanyanDB、Horizon；标准链路查询仍走 OAP。

<!-- unit:sources -->
| 证据ID | 类型 | 来源 | 说明 |
|---|---|---|---|
| EVD-M1-SPEC | SPEC | A-1.0 §2.4、M1 定义 | 异步上传、幂等、限额、丢失计数 |
| EVD-M1-REQCAND | CANDIDATE | M1需求候选.md | 九项需求候选与 Unit 边界建议 |
| EVD-M1-TARGET | MISSING | 真实苍穹 7.0 与目标存储 | NOT_RUN：部署位置与存储未确认 |

<!-- unit:requirement.summary -->
| 需求ID | 名称 | 优先级 | 目标结果 |
|---|---|---|---|
| REQ-INGEST-01 | 批次接收与校验 | P0 | 合法批次入库，非法批次被拒绝且可诊断 |
| REQ-INGEST-02 | 幂等入库 | P0 | 重复批次不产生重复证据 |
| REQ-INGEST-03 | 大对象与元数据分离存储 | P0 | JFR 等大文件进入对象存储，元数据可检索 |
| REQ-INGEST-04 | 证据检索 | P1 | 按实例、时间窗、traceId 查到证据与缺口 |
| REQ-INGEST-05 | 限额与背压 | P0 | 过载时拒绝或降级并计数，不拖垮接入侧 |
| REQ-INGEST-06 | 缺口标注 | P0 | 丢失计数与覆盖区间可查询，不伪装成完整 |
| REQ-INGEST-07 | 生命周期清理 | P1 | 过期证据按策略删除，存储不无限增长 |

<!-- unit:requirement.rules -->
| 规则ID | 需求ID | 触发与条件 | 判断规则 | 结果 | 可观察结果 |
|---|---|---|---|---|---|
| RULE-INGEST-01 | REQ-INGEST-01 | 收到批次 | 校验 schema、实例标识、时间范围 | 通过则入库 | 非法批次返回明确错误 |
| RULE-INGEST-02 | REQ-INGEST-02 | 幂等键已存在 | 同一 eventId 只入库一次 | 重复请求返回成功且不新增 | 记录数不随重试增长 |
| RULE-INGEST-03 | REQ-INGEST-03 | 批次含大对象 | 元数据入关系库，对象入 S3 兼容存储，记录对象键与校验和 | 两部分可关联 | 可按元数据取回对象 |
| RULE-INGEST-04 | REQ-INGEST-05 | 并发或体积超限 | 拒绝并返回可重试标识，计入限额指标 | 不排队膨胀 | 过载期间响应时间有界 |
| RULE-INGEST-05 | REQ-INGEST-06 | 上报携带丢失计数或覆盖区间 | 原样保存并可在检索中呈现 | 缺口可见 | 检索结果标明缺口 |
| RULE-INGEST-06 | REQ-INGEST-07 | 超过保留期 | 按策略删除元数据与对象 | 存储回收 | 过期证据不可检索 |

<!-- unit:requirement.processes -->
| 流程ID | 需求ID | 触发 | 系统处理 | 可观察结果 |
|---|---|---|---|---|
| FLOW-INGEST-01 | REQ-INGEST-01 | 收到批次 | 校验、拆分、写入 | 批次状态可查 |
| FLOW-INGEST-02 | REQ-INGEST-02 | 重试批次 | 幂等判重后短路 | 无重复记录 |
| FLOW-INGEST-03 | REQ-INGEST-04 | 检索请求 | 按条件查询元数据并定位对象 | 返回证据与缺口 |

```mermaid
flowchart TD
    A[采集侧上报批次] --> B{校验通过}
    B -->|否| C[拒绝并返回错误]
    B -->|是| D{幂等键已存在}
    D -->|是| E[返回成功不重复入库]
    D -->|否| F[元数据入库与对象落存储]
    F --> G[更新丢失计数与覆盖区间]
    G --> H[检索与呈现]
```

```mermaid
sequenceDiagram
    participant P as 采集侧
    participant I as 接入侧
    participant D as 关系库
    participant S as 对象存储
    P->>I: 上报批次（含 eventId 与缺口信息）
    alt 校验失败
        I-->>P: 400 明确错误
    else 重复批次
        I-->>P: 200 幂等短路
    else 正常
        I->>D: 写入元数据
        I->>S: 写入大对象
        I-->>P: 200 已接收
    end
```

<!-- unit:requirement.data -->
| 字段ID | 名称 | 含义 | 类型 | 必填 |
|---|---|---|---|---|
| FLD-INGEST-01 | batchId | 批次标识 | 字符串 | 是 |
| FLD-INGEST-02 | eventId | 幂等键 | 字符串 | 是 |
| FLD-INGEST-03 | instanceId | 采集实例 | 字符串 | 是 |
| FLD-INGEST-04 | receivedAt | 接收时间 | 时间戳 | 是 |
| FLD-INGEST-05 | payloadRef | 对象存储键 | 字符串 | 否 |
| FLD-INGEST-06 | checksum | 对象校验和 | 字符串 | 否 |
| FLD-INGEST-07 | lostCount | 丢失计数 | 整数 | 否 |
| FLD-INGEST-08 | coverageRange | 覆盖区间 | 时间区间 | 否 |
| FLD-INGEST-09 | retentionUntil | 保留截止 | 时间戳 | 否 |

<!-- unit:requirement.nfr -->
| NFR ID | 需求ID | 类型 | 指标或边界 | 验证方式 |
|---|---|---|---|---|
| NFR-INGEST-01 | REQ-INGEST-02 | 一致性 | 重复上报不产生重复证据 | 重放相同批次 |
| NFR-INGEST-02 | REQ-INGEST-05 | 稳定性 | 过载时拒绝且响应有界 | 并发压测 |
| NFR-INGEST-03 | REQ-INGEST-06 | 可信度 | 缺口与丢失必须可见 | 人工核对检索结果 |
| NFR-INGEST-04 | REQ-INGEST-07 | 容量 | 存储按保留期回收 | 过期后检索为空 |
| NFR-INGEST-05 | REQ-INGEST-01 | 安全 | 不保存凭据与参数明文；租户隔离待确认 | 敏感值扫描 |

<!-- unit:scenario.bdd -->
| 场景ID | 需求ID | 类型 | 前置条件 | 用户动作 | 可观察结果 |
|---|---|---|---|---|---|
| SCN-INGEST-01 | REQ-INGEST-02 | 正常 | 接入侧可用 | 同一批次上报两次 | 只入库一次，两次均返回成功 |
| SCN-INGEST-02 | REQ-INGEST-05 | 边界 | 并发超过配置上限 | 持续上报 | 超限批次被拒绝并计数，服务不失效 |
| SCN-INGEST-03 | REQ-INGEST-06 | 异常 | 采集侧发生丢弃 | 上报含缺口信息的批次 | 检索结果标明缺口区间 |
| SCN-INGEST-04 | REQ-INGEST-07 | 正常 | 证据超过保留期 | 执行清理后检索 | 过期证据不可检索，对象被删除 |

<!-- unit:contract.catalog -->
| Contract ID | 接口 | 方向 | 说明 |
|---|---|---|---|
| CTR-INGEST-01 | 证据批次接收 | 入站（PROBE 到 INGEST） | 与 PDA-PROBE 的 CTR-PROBE-01 成对 |
| CTR-INGEST-02 | 证据检索 | 入站（查询方到 INGEST） | 供 M2/M3 与运维检索，字段待设计阶段细化 |

## 适用性

| 分区 | 结论 | 原因 |
|---|---|---|
| 字段与数据 | 适用 | 证据元数据与对象的字段与存储规则 |
| 界面与导航 | 不适用 | M1 不提供管理台，检索能力以接口为准 |
| 系统集成 | 适用 | 与采集侧、关系库、对象存储、标准链路参照 |
| 状态流转 | 适用 | 批次接收状态与生命周期清理 |
| 复杂流程 | 不适用 | 无审批流 |

<!-- unit:changeHistory -->
| 变更ID | Run ID | 类型 | 前版本 | 新版本 | 日期 | 状态 | 说明 | Evidence |
|---|---|---|---|---|---|---|---|---|
| CHG-M1-INGEST-REQ | RUN-M1-REQ-20261124 | INITIAL | N/A | 0.1.0 | 2026-11-24 | 候选 | 形成 M1 接入侧需求候选 | EVD-M1-REQCAND；EVD-M1-SPEC |

## 未解决项

| 编号 | 内容 | 状态 |
|---|---|---|
| OPEN-INGEST-01 | 部署位置与存储（PostgreSQL、S3 兼容）是否沿用现有环境 | UNKNOWN：CONFIRM-M1-04 未确认 |
| OPEN-INGEST-02 | 多租户与环境隔离要求 | UNKNOWN |
| OPEN-INGEST-03 | 保留期与容量上限 | UNKNOWN |
| OPEN-INGEST-04 | 认证方式与内网访问边界 | 待设计阶段确认 |
