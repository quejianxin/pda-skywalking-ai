---
schemaVersion: "5.0"
specSetId: "SPECSET-PDA-COSMIC7"
specSetVersion: "0.1.0"
unitId: "API-PDA-MONITOR"
unitType: "API"
version: "0.1.1"
previousVersion: "0.1.0"
changeLevel: "PATCH"
status: "CURRENT"
title: "本地原生监控底座"
owner: "监控工程维护方"
acceptanceOwner: "项目方"
contextRef: "CTX-PROJECT"
sharedRefs: "N/A"
baselineState: "BASELINE_ACCEPTED"
---

# 本地原生监控底座 · M0 现状规格

| 项目 | 结论 |
|---|---|
| 文档 | `API-PDA-MONITOR` v0.1.1；确认日期 2026-11-24（v0.1.1 仅修订本地 Horizon 默认管理员口径） |
| 职责 | 本地构建运行：监控工程维护方；本基线范围确认：项目方 |
| 计划 | 本版只冻结现状，无开发任务，不派生 `plan.md` |

## 0. 概述与核心逻辑

### 0.1 一句话说明

维护方可用 Docker 启动仅使用合成数据的 M0，从一次模拟审核观察跨服务 HTTP 与 JDBC 调用，在 Horizon 以本地管理员身份查同一 Trace；已有原生 Profiling 和本地探针回退。v0.1.1 只调整本地默认账号，不改变业务行为。

### 0.2 系统全景

模拟业务流与采集流独立：HTTP 调用查临时 PostgreSQL；两处 JVM 的 SkyWalking Agent 另向 OAP 上报。OAP 持久化到 BanyanDB，Horizon 通过 OAP 查询。该链路不触达真实苍穹。

```mermaid
flowchart LR
    Operator[本地测试者] -->|合成审核| Web[模拟 Web 与 Agent]
    Web -->|内部 HTTP| Service[模拟下游与 Agent]
    Service -->|参数化 JDBC| Db[(临时 PostgreSQL)]
    Web -->|观测数据| Oap[SkyWalking OAP]
    Service -->|观测数据| Oap
    Oap -->|读写观测数据| Store[(BanyanDB)]
    Admin[本地管理员] -->|登录并查询 Trace| Ui[Horizon]
    Ui -->|调用查询接口| Oap
```

### 0.3 一次业务处理的主流程

1. 请求 `/orders/audit`；延时缺省为 0，若传入则必须是单个 0–12,000 毫秒整数。非法值在调用下游之前返回 400。
2. Web 按服务端配置向 `/internal/audit` 发 GET。下游验证延时后执行参数化 `SELECT 1 FROM pg_sleep(?)`，不读写业务数据。
3. 成功时 Web 返回 `{"audited":true}`，若探针可用并取得有效上下文则同时返回 `X-Trace-Id`。下游失败时 Web 返回 502，不重试。
4. 探针独立向 OAP 上报；用 `X-Trace-Id` 查询，展开跨进程 HTTP 和下游 JDBC Span。查询晚于业务返回，不要求同步。

```mermaid
flowchart TD
    Entry[访问模拟审核] --> Valid{延时参数有效}
    Valid -->|否| Bad[返回 400 不调用下游]
    Valid -->|是| Query[下游执行参数化查询]
    Query --> Result{下游成功}
    Result -->|否| Failed[返回 502 不重试]
    Result -->|是| Ok[返回 200 与可用的 Trace ID]
    Ok --> Inspect[用 Trace ID 查询原生链路]
```

### 0.4 调用时序

```mermaid
sequenceDiagram
    participant U as 测试者
    participant W as 模拟 Web
    participant S as 模拟下游
    participant D as 临时数据库
    U->>W: GET /orders/audit
    alt 参数无效
        W-->>U: 400，未调用下游
    else 参数有效
        W->>S: GET /internal/audit
        S->>D: 传入绑定值执行合成 SQL
        D-->>S: 查询结果或错误
        alt 查询成功
            S-->>W: 200
            W-->>U: 200，探针可用时附 Trace ID
        else 查询失败
            S-->>W: 503
            W-->>U: 502，不重试
        end
    end
```

HTTP 连接失败也映射为 502；观测上报与查看顺序见全景图，不是返回响应的同步步骤。

### 0.5 重试与超时规则

[Web 客户端](../../../tests/m0-fixture/src/main/java/pda/m0/AuditServlet.java#L77)不自动重试或跟随重定向；连接和连接池取连接各 2 秒，响应和套接字各 18 秒。[数据库客户端](../../../tests/m0-fixture/src/main/java/pda/m0/QueryServlet.java#L58)登录 2 秒、查询 15 秒、套接字 17 秒。它们是各层配置，不是合并 SLA。测试脚本对明确瞬态查询错误有限等待，不等于业务调用重试。

### 0.6 限流与并发规则

夹具只限制单请求延时，没有自研限流、租户配额或证据并发预算；未取得生产压测依据。不从本机串行请求推导生产并发能力。

### 0.7 状态流转与熔断规则

模拟审核只有本次成功/失败，不保存业务状态；没有自研熔断或恢复探测。Docker 健康状态及探针启停不是审批状态机。

### 0.8 术语表

| 术语 | 本单元含义 |
|---|---|
| Trace / Span | 一次请求的原生调用链及其中的时间段；Trace ID 可跨服务查询。 |
| Profiling | SkyWalking 原生任务针对匹配的慢请求采线程堆栈；不是滚动 JFR，也不保证保留卡顿前历史。 |
| 探针回退 | 在本地重建模拟 JVM 容器时撤除 Java Agent，再恢复；不代表真实苍穹回退。 |

## 1. 背景与问题

M0 用 JDK 17/Tomcat 模拟真实系统的多进程调用形态，核验原生采集链路与 Docker 可复现性。模拟 HTTP 不等同于苍穹 RPC，合成 SQL 延时不代表数据库真实锁等待。证据见[现状候选](../../项目级材料/执行证据/基线/现状基线候选.md)及[固定提交复验](../../项目级材料/执行证据/M0远程克隆验收.md)。

## 2. 目标与非目标

确认合成审核、原生链路/Profiling 和本机回退为一个独立的 M0 单元。生产部署与性能、真实苍穹类加载与入口、PDA 证据接入、执行图、规则/AI 诊断、配置台均不进入本次冻结；需求仍见[实施方案](../../项目级材料/交付实施方案.md)。

## 3. 用户与场景

维护方构建、启停和测试同目录本地 Docker 栈；默认本地管理员 `admin`（默认口令 `admin`，可用 `PDA_M0_ADMIN_USER`、`PDA_M0_ADMIN_PASSWORD` 覆盖）在 Horizon 的 **Trace inspect → Trace ID** 输入本次链路 ID 查询。错误口令或匿名查询被拒绝；Horizon 只绑定本机回环，默认口令仅用于本地调试。测试者只能提交合成延时，失败按 HTTP 状态区分。

## 4. 功能需求

本版只恢复已实现的行为（见附录的 `BL-M0-*`），不登记新增需求、优先级或未经确认的验收目标，不据此开始开发。

## 5. 非功能需求

M0 的运行边界是本地 Unix socket、仅回环发布三端口、临时库仅在 Docker 内部数据网。JDBC 关闭绑定参数采集；原生 Profiling 可能附带请求参数，因此只允许合成数据。串行 P50/P95 仅为已记录的本地观测，不是生产性能预算或可用性 SLA。

## 6. 接口与数据

| 入口 | 当前输入与返回 | 边界或失败 |
|---|---|---|
| `GET /orders/audit?delayMs=1237` | 本地回环合成请求；成功为 200、`{"audited":true}`，有有效探针上下文时附 `X-Trace-Id`。 | 400：参数无效；404：角色不匹配；502：下游调用失败。 |
| `GET /internal/audit?delayMs=1237` | 容器间使用，成功为 200；`delayMs` 转成秒作为 JDBC 绑定值。 | 角色不匹配 404、参数无效 400、数据库失败或无结果 503。无宿主端口。 |
| `GET /health` | 两个模拟应用的健康探针，返回 200。 | 不表示链路已上报或业务可用性达标。 |
| OAP `/graphql` 与 Horizon | OAP 原生 Trace/Profiling；Horizon 使用本地管理员凭据查询，匿名或错误口令 401。 | OAP 无应用认证，只用于本机；未约定新的 PDA 接口、持久化模式或兼容版本。 |

模拟应用记录调用失败或查询失败，不新增审计表。Trace 使用原生 Trace/Segment/Span 标识关联；PG 临时数据与 BanyanDB 观测数据分离，不提交凭据或运行文件。

## 7. 验收标准

本版未新定义 BDD/TCOND。作为已确认现状的可复核条件：合法合成审核须能按同一 Trace 关联 Web、下游和 JDBC；非法参数须被拒绝；本地管理员可查同一链路而匿名不可查；按原入口触发 Profiling 可找到审核堆栈；断开本地 OAP 不影响合成审核，恢复后新 Trace 可查，撤探针时不发 Trace ID。对应脚本及实际结果见[远程克隆验收记录](../../项目级材料/执行证据/M0远程克隆验收.md)。

## 8. 约束与假设

当前以已验证的 ARM64 Docker Desktop、JDK 17、固定镜像和合成数据为边界，版本及环境责任见[项目公共信息](../../项目公共信息/project.md)。原生底座与后续 PDA 证据通道分开，调试 OAP 不暴露到共享网络。

## 9. 开放问题

| 问题 | 影响 | 处理路径 |
|---|---|---|
| 真实苍穹目标补丁、构建、Java 启动和部署拓扑尚未提供 | 不评价真实环境兼容性，不能确认真实插件插点或生产回退。 | 目标环境所有者在专项验收前提供非敏感版本、部署信息及授权；当前 `NOT_RUN`。 |
| 本地串行测量不能给出生产容量或资源上限 | 不承诺生产开销、丢失率或 SLA。 | 在获准目标环境、明确负载和预算后复验；日期未指定。 |

## 10. 变更记录

2026-11-24，项目方确认本地 M0 现状候选与单元边界；首次冻结 v0.1.0，无源码和配置变更。

2026-11-24，按使用方指令把本地 Horizon 默认账号改为 `admin`、默认口令 `admin`，删除私有口令文件与查看员角色；启动器与浏览器验收同步调整并实测通过，升版 v0.1.1。

## 附录：结构化事实明细

<!-- unit:identity -->
| 业务对象 | 触发 | 可观察结果 | 范围 | 非范围 | 事务/数据边界 | 发布/回滚边界 | 回滚组 | 上游Unit | 下游Unit |
|---|---|---|---|---|---|---|---|---|---|
| 本地原生监控底座 | 模拟审核或人工发起原生 Profiling | OAP 与 Horizon 可查询合成 Trace/堆栈 | 本地 Docker 和合成数据 | 真实苍穹及 M1–M4 | 模拟 PostgreSQL 与观测卷分离；无业务写入 | 本地 Compose 启停及模拟 JVM 探针回退 | M0-LOCAL | N/A | N/A |

<!-- unit:sources -->
| 来源ID | 类型 | 位置/对象 | 版本/Commit | SHA256 | 置信度 | 状态 |
|---|---|---|---|---|---|---|
| EVD-M0-PREWRITE | EXISTING_CODE | [写入前代码清单](../../项目级材料/执行证据/基线/写入前代码清单.md) | a58d1b95c4fb5a1fafc021ea2063912d911f0cbe | 07819331bf7e82f366d6df1c38c6bb235d9815d279f6d64f1e5e0bc23f2c1eb1 | high | CONFIRMED |
| EVD-M0-COMPOSE | RUNTIME_OBSERVATION | [现状候选：本地编排](../../项目级材料/执行证据/基线/现状基线候选.md#现状与依据) | c1908ef110ef1baa8b7e953393b991f8de938030 | afe4773f4972642155be5e084277d91f5539db3dd128a7e09829790f97affc96 | high | CONFIRMED |
| EVD-M0-TRACE | RUNTIME_OBSERVATION | [现状候选：链路](../../项目级材料/执行证据/基线/现状基线候选.md#现状与依据) | c1908ef110ef1baa8b7e953393b991f8de938030 | afe4773f4972642155be5e084277d91f5539db3dd128a7e09829790f97affc96 | high | CONFIRMED |
| EVD-M0-RECOVERY | RUNTIME_OBSERVATION | [现状候选：回退](../../项目级材料/执行证据/基线/现状基线候选.md#现状与依据) | c1908ef110ef1baa8b7e953393b991f8de938030 | afe4773f4972642155be5e084277d91f5539db3dd128a7e09829790f97affc96 | high | CONFIRMED |
| EVD-M0-G0-CONFIRM | HISTORICAL_REFERENCE | [现状候选](../../项目级材料/执行证据/基线/现状基线候选.md) | c1908ef110ef1baa8b7e953393b991f8de938030 | afe4773f4972642155be5e084277d91f5539db3dd128a7e09829790f97affc96 | high | CONFIRMED |
| EVD-M0-CLONE | RUNTIME_OBSERVATION | [远程克隆复验](../../项目级材料/执行证据/M0远程克隆验收.md) | c1908ef110ef1baa8b7e953393b991f8de938030 | 28a11a10c4f2a8cdf5c7bf34f3035154864dac628fd9f9f8b8d3a9b99e6526bf | high | CONFIRMED |

<!-- unit:baseline.behaviors -->
| Baseline ID | 入口/对象 | 当前行为 | 扩展点 | 依赖 | Evidence ID | 置信度 | 知识缺口 |
|---|---|---|---|---|---|---|---|
| BL-M0-BOOT | Compose / 启动器 | 六服务本机运行；三端口回环，DB 临时且不映射 | 固定镜像、环境变量、受限用户 | Docker、Node | EVD-M0-COMPOSE、EVD-M0-CLONE | high | 真实服务器未验证 |
| BL-M0-TRACE | 模拟审核/原生查询 | 跨进程 Trace 含 JDBC；无绑定值；本地管理员按 ID 查询 | 原生 Agent 插件及查询接口 | SkyWalking、BanyanDB、Horizon | EVD-M0-TRACE、EVD-M0-CLONE | high | 真实苍穹 RPC 和 SQL 未验证 |
| BL-M0-PROFILE | 原生 Profiling | 手工创建短任务，取同 Trace 的审核堆栈 | 原生 Profiling API | SkyWalking Agent、OAP | EVD-M0-TRACE、EVD-M0-CLONE | high | 无 JFR 事前证据 |
| BL-M0-RECOVERY | 本地 OAP 与模拟 JVM | 断链期业务继续，恢复后新链路可查；可关闭和恢复探针 | 本地 Compose 控制 | Docker、SkyWalking | EVD-M0-RECOVERY、EVD-M0-CLONE | high | 不代表 PDA 断链计数或生产回退 |

<!-- unit:applicability -->
| 分区组 | 适用性 | 依据/理由 |
|---|---|---|
| 字段与数据 | 适用 | 合成延时、原生链路 ID 和两类本地存储见第 6 章。 |
| 界面与导航 | 适用 | 已有 Horizon Trace 查询；不新增 PDA 页面。 |
| 状态流转 | 不适用 | 模拟审核只有请求成功/失败，没有业务状态或审批。 |
| 系统集成 | 适用 | 本地 HTTP、JDBC 和 Agent/OAP 原生通道。 |
| 复杂流程 | 不适用 | 串行模拟链路，无实际业务审批、MQ 或编排。 |

<!-- unit:changeHistory -->
| CHG ID | Run ID | 版本级别 | 前版本 | 当前版本 | 时间 | 目标分区 | 原因 | 回滚影响 | 用户确认 |
|---|---|---|---|---|---|---|---|---|---|
| CHG-PDA-M0-G0 | RUN-M0-G0-20261124 | INITIAL | N/A | 0.1.0 | 2026-11-24 | 现状 | 首次冻结本地 M0 | 无运行变更；本地代码锚点 m0-local-v0.1.0 | EVD-M0-G0-CONFIRM |
| CHG-PDA-M0-ADMIN | RUN-M1-ADMIN-DEFAULT-20261124 | PATCH | 0.1.0 | 0.1.1 | 2026-11-24 | 现状 | 本地 Horizon 默认管理员改为 admin，删除私有口令文件 | 回滚：恢复查看员 `pda-local` 与口令文件生成，重新执行浏览器验收 | 使用方指令（2026-11-24） |
