---
schemaVersion: "5.0"
specSetId: "SPECSET-PDA-COSMIC7"
specSetVersion: "0.1.0"
unitId: "PDA-PROBE"
unitType: "API"
version: "0.1.0"
previousVersion: "N/A"
changeLevel: "INITIAL"
status: "DRAFT"
title: "证据采集 Agent 侧"
owner: "监控工程维护方"
acceptanceOwner: "项目方"
contextRef: "CTX-PROJECT"
sharedRefs: "N/A"
baselineState: "NEW"
---

# 证据采集 Agent 侧 · M1 需求候选

> 状态 `DRAFT`：本文件是 M1 需求候选，尚未在 `manifest.md` 登记，未进入任何 Snapshot，不构成 G1 通过。目标是 JVM 内的采集扩展，不修改标准 Trace 通道。

| 项目 | 结论 |
|---|---|
| 文档 | `PDA-PROBE` v0.1.0（候选，2026-11-24） |
| 职责 | 采集与本地留存：监控工程维护方；验收：项目方 |
| 前置阻断 | 目标 JDK 版本未确认（`BLOCK-M1-JDK`），`jdk.jfr` 需 JDK 11+ |
| 来源 | [M1 需求候选](../../项目级材料/M1需求候选.md)；A-1.0 §2、§10.1 |

## 0. 概述与边界

### 0.1 一句话说明

在目标 JVM 内维护活跃执行表，按本地阈值判定“活跃但超时”，保护并导出卡顿前 JFR 窗口，用有界非阻塞队列把证据异步送到接入侧；接入侧不可用时本地限额保留、恢复后幂等补传，且不阻塞业务线程。

### 0.2 边界

- 采集：入口、方法、SQL 生命周期事件，JFR 滚动录制，线程采样与冻结命令结果为后续阶段（M2）使用。
- 不做：执行关系图与关联分析（M2）、规则与 AI 调查（M3）、权限与审计（M4）。
- 不改动：SkyWalking Agent 既有插件行为、OAP、BanyanDB、Horizon；标准 Trace 仍是通道一。
- 不保存：SQL 参数明文、凭据、客户数据；证据中敏感字段按规则脱敏或丢弃。

<!-- unit:sources -->
| 证据ID | 类型 | 来源 | 说明 |
|---|---|---|---|
| EVD-M1-SPEC | SPEC | A-1.0 §2.1-2.5、§10.1 | 双通道、限额、JFR、pin、断链、脱敏要求 |
| EVD-M1-JFR | OFFICIAL | JDK 21 jdk.jfr.Recording | dump 需 running 或 stopped 且 toDisk；maxAge/maxSize 控制磁盘仓库 |
| EVD-M1-SW | OFFICIAL | SkyWalking Java Agent v9.8 插件开发指南 | capture/continued、prepareForAsync/asyncFinish、enhanceClass、witnessClasses、PluginConfig、V2 API |
| EVD-M1-REQCAND | CANDIDATE | M1需求候选.md | 三方比对与九项需求候选 |
| EVD-M1-TARGET | MISSING | 真实苍穹 7.0 | NOT_RUN：版本、JDK、部署形态未提供 |

<!-- unit:requirement.summary -->
| 需求ID | 名称 | 优先级 | 目标结果 |
|---|---|---|---|
| REQ-PROBE-01 | 活跃执行表 | P0 | 请求进行中即可查到该节点的运行状态与耗时 |
| REQ-PROBE-02 | 超阈值触发与 JFR 导出 | P0 | 请求未结束时已触发并生成含故障前窗口的证据 |
| REQ-PROBE-03 | 滚动录制与限额 | P0 | 录制只占受限磁盘，导出不因容量或并发失控 |
| REQ-PROBE-04 | 有界事件流与丢失可见 | P0 | 事件洪峰下业务不阻塞，丢失量与区间可核对 |
| REQ-PROBE-05 | 断链保留与幂等补传 | P0 | 接入侧不可用时业务正常，恢复后不重不漏 |
| REQ-PROBE-06 | Trace 关联 | P1 | 证据可按 traceId 与标准链路对齐 |
| REQ-PROBE-07 | 脱敏与未完成标注 | P0 | 敏感值不落盘；未结束请求标 RUNNING 或 UNKNOWN_END |

<!-- unit:requirement.rules -->
| 规则ID | 需求ID | 触发与条件 | 判断规则 | 结果 | 可观察结果 |
|---|---|---|---|---|---|
| RULE-PROBE-01 | REQ-PROBE-01 | 请求进入/方法进入/离开/完成 | 记录状态与时间戳；扫描周期 500 毫秒 | 更新活跃表 | 活跃表含 RUNNING 节点 |
| RULE-PROBE-02 | REQ-PROBE-02 | 活跃且耗时达到阈值（初值 3 秒） | 本地判定，不等待请求结束 | 生成触发记录并 pin 缓存 | 触发时间早于请求结束 |
| RULE-PROBE-03 | REQ-PROBE-03 | 录制启动 | toDisk 为真；maxAge 初值 30 分钟；maxSize 取配置值 | 超限淘汰最旧数据 | 磁盘占用不超过配置 |
| RULE-PROBE-04 | REQ-PROBE-03 | 同时导出请求 | 跨实例最多 1 个导出 | 其余排队或拒绝并计数 | 并发触发时业务耗时无显著变化 |
| RULE-PROBE-05 | REQ-PROBE-04 | 队列满 | 丢弃低价值普通事件，保留故障相关事件 | 计数与覆盖区间递增 | 丢失计数与注入量对得上 |
| RULE-PROBE-06 | REQ-PROBE-05 | 上报失败 | 本地保留至缓存上限（初值 5-10 分钟），退避重试 | 恢复后按幂等键补传 | 接入侧无重复事件 |
| RULE-PROBE-07 | REQ-PROBE-07 | 事件含参数或未完成请求 | 参数默认不保存或脱敏；END 缺失标 UNKNOWN_END | 写入前过滤 | 明文参数不出现 |

<!-- unit:requirement.processes -->
| 流程ID | 需求ID | 触发 | 系统处理 | 可观察结果 |
|---|---|---|---|---|
| FLOW-PROBE-01 | REQ-PROBE-01 | 请求或方法开始 | 建节点并登记活跃表 | 节点可见且 RUNNING |
| FLOW-PROBE-02 | REQ-PROBE-02 | 扫描命中超阈值节点 | pin 缓存、导出 JFR、生成证据元数据 | 证据含触发前窗口 |
| FLOW-PROBE-03 | REQ-PROBE-05 | 上报失败 | 本地缓冲、限额、重试、补传 | 恢复后完整入库 |
| FLOW-PROBE-04 | REQ-PROBE-07 | 请求完成或长期未完成 | 标记完成或 UNKNOWN_END 并增量更新 | 状态可由接入侧查询 |

```mermaid
flowchart TD
    A[请求开始] --> B[登记活跃表 RUNNING]
    B --> C{扫描: 超阈值且未结束}
    C -->|否| D[正常完成并更新]
    C -->|是| E[pin 缓存并导出 JFR]
    E --> F[生成证据元数据并入队]
    F --> G{接入侧可用}
    G -->|否| H[本地限额保留并重试]
    H --> G
    G -->|是| I[幂等上报成功]
    D --> J[终态写回 RUNNING 或 UNKNOWN_END 更新]
```

<!-- unit:requirement.data -->
| 字段ID | 名称 | 含义 | 类型 | 必填 | 脱敏 |
|---|---|---|---|---|---|
| FLD-PROBE-01 | eventId | 事件幂等键 | 字符串（UUID） | 是 | 否 |
| FLD-PROBE-02 | traceId | 关联标准链路 | 字符串 | 否 | 否 |
| FLD-PROBE-03 | spanId | 关联片段 | 字符串 | 否 | 否 |
| FLD-PROBE-04 | instanceId | 采集实例标识 | 字符串 | 是 | 否 |
| FLD-PROBE-05 | eventType | 事件类型 | 枚举 | 是 | 否 |
| FLD-PROBE-06 | nodeStatus | RUNNING、COMPLETED、UNKNOWN_END | 枚举 | 是 | 否 |
| FLD-PROBE-07 | startTime | 开始时间 | 时间戳 | 是 | 否 |
| FLD-PROBE-08 | elapsedMs | 已耗时 | 整数 | 否 | 否 |
| FLD-PROBE-09 | sqlText | SQL 模板（无参数值） | 字符串 | 否 | 是 |
| FLD-PROBE-10 | lostCount | 丢弃计数 | 整数 | 否 | 否 |
| FLD-PROBE-11 | coverageRange | 数据覆盖区间 | 时间区间 | 否 | 否 |

<!-- unit:requirement.nfr -->
| NFR ID | 需求ID | 类型 | 指标或边界 | 验证方式 |
|---|---|---|---|---|
| NFR-PROBE-01 | REQ-PROBE-01 | 性能 | 业务线程仅做内存登记，开销待测量 | 压测对比基准 |
| NFR-PROBE-02 | REQ-PROBE-03 | 容量 | 录制磁盘与导出大小受配置上限 | 磁盘水位观察 |
| NFR-PROBE-03 | REQ-PROBE-04 | 稳定性 | 队列有界，满时丢弃不阻塞 | 洪峰注入 |
| NFR-PROBE-04 | REQ-PROBE-05 | 连续性 | 断链期间业务成功率不受影响 | 断开接入端后验收 |
| NFR-PROBE-05 | REQ-PROBE-07 | 安全 | 不落盘凭据与参数明文 | 敏感值扫描 |

<!-- unit:scenario.bdd -->
| 场景ID | 需求ID | 类型 | 前置条件 | 用户动作 | 可观察结果 |
|---|---|---|---|---|---|
| SCN-PROBE-01 | REQ-PROBE-02 | 正常 | 服务运行，阈值 3 秒 | 发起慢 3 秒请求 | 请求未结束时已触发且导出含前 10 分钟窗口 |
| SCN-PROBE-02 | REQ-PROBE-04 | 边界 | 洪峰注入超过队列容量 | 持续发送事件 | 业务不阻塞，丢失计数与区间可核对 |
| SCN-PROBE-03 | REQ-PROBE-05 | 异常 | 接入端不可用 | 触发证据 | 本地保留、恢复后补传且无重复 |
| SCN-PROBE-04 | REQ-PROBE-07 | 异常 | 请求含敏感参数 | 触发证据并导出 | 证据与接入侧均无明文参数 |

<!-- unit:contract.catalog -->
| Contract ID | 接口 | 方向 | 说明 |
|---|---|---|---|
| CTR-PROBE-01 | 证据批次上报 | 出站（PROBE 到 INGEST） | 幂等批量上传，契约方为 PDA-INGEST |

## 适用性

| 分区 | 结论 | 原因 |
|---|---|---|
| 字段与数据 | 适用 | 事件字段与时序数据是本 Unit 核心 |
| 界面与导航 | 不适用 | 采集侧无界面 |
| 系统集成 | 适用 | 与标准 Trace、接入侧、目标 JVM 交互 |
| 状态流转 | 适用 | 节点状态与录制状态 |
| 复杂流程 | 不适用 | 无审批或多人协作流程 |

<!-- unit:changeHistory -->
| 变更ID | Run ID | 类型 | 前版本 | 新版本 | 日期 | 状态 | 说明 | Evidence |
|---|---|---|---|---|---|---|---|---|
| CHG-M1-PROBE-REQ | RUN-M1-REQ-20261124 | INITIAL | N/A | 0.1.0 | 2026-11-24 | 候选 | 形成 M1 采集侧需求候选 | EVD-M1-REQCAND；EVD-M1-JFR；EVD-M1-SW |

## 未解决项

| 编号 | 内容 | 状态 |
|---|---|---|
| BLOCK-M1-JDK | 目标 JDK 版本与发行版；JDK 8 需替代方案 | UNKNOWN |
| OPEN-PROBE-01 | 真实苍穹入口插桩点与异步执行模型 | NOT_RUN：需授权资料 |
| OPEN-PROBE-02 | 目标磁盘容量与导出并发上限 | UNKNOWN |
| OPEN-PROBE-03 | 上报契约的认证方式与压缩格式 | 待设计阶段确认 |
