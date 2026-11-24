---
schemaVersion: "5.0"
specSetId: "SPECSET-PDA-COSMIC7"
version: "0.1.0"
previousVersion: ""
status: "CURRENT"
title: "金蝶云苍穹 7.0 性能诊断平台统一规格"
owner: "监控工程维护方"
currentSnapshotId: "SNAPSHOT-M0-G0-1"
---

# SpecSet Manifest

> 本文件是 SpecSet 的控制入口，不保存 Unit 的需求、设计或测试正文。同一事实只在一个 Context、Unit 或 Shared Spec 中定义。

## 1. 项目与范围
<!-- specset:scope -->
| 项目编码 | 应用编码 | 产品及版本 | 目标仓库 | Context路径 | 交付范围 | 非范围 |
|---|---|---|---|---|---|---|
| PDA-COSMIC7 | PDA-MONITOR | 目标：金蝶云苍穹 7.0，需求版本 A-1.0；目标补丁/构建未提供。当前仅本地 M0。 | [GitHub 私库](https://github.com/quejianxin/pda-skywalking-ai) | 项目公共信息/project.md | 已冻结：本地原生监控 API-PDA-MONITOR v0.1.1。已登记待评审：M1–M4，见[交付实施方案](项目级材料/交付实施方案.md)。 | 真实苍穹部署与取证、PDA 证据通道、执行图、规则/AI 诊断、配置与审计台；M1–M4 未开发。 |

## 2. Unit Spec 目录

> 交付范围/非范围保留产品总边界；本轮完整 Unit 集合、必要依赖、版本和目标阶段在方案/确认及 State 既有范围列对应，目录不等于本轮执行选择。未来未登记想法留方案候选，已登记未来 Unit 必须有真实、安全的初始 Spec 与实际 DRAFT/REVIEWING，不补假设计、不进开发 Snapshot。CURRENT/ACCEPTED 的历史 Unit 不靠降级状态过滤；本轮沿显式 --unit-id 子集。Manifest 字节变化仍影响 manifestHash，changeScope 仅自由文本镜像，不是选择器。
<!-- specset:units -->
| Unit ID | 类型 | 业务域 | 标题 | Spec路径 | 版本 | SHA256 | 状态 | Owner | 验收Owner | 回滚组 | Baseline状态 |
|---|---|---|---|---|---|---|---|---|---|---|---|
| API-PDA-MONITOR | API | 本地监控 | 本地原生监控底座 | 业务单元/本地原生监控底座/spec.md | 0.1.1 | cda1e7532b5f392be6cf32bf95d877a7fd561f4aa0a1d2a783139e4ba4d63fce | CURRENT | 监控工程维护方 | 项目方 | M0-LOCAL | BASELINE_ACCEPTED |
| PDA-PROBE | API | 监控采集 | 证据采集 Agent 侧 | 业务单元/证据采集Agent/spec.md | 0.2.4 | eb465193fefe35e3b519190ecfa4dc3f4aef153bffa249ff799959ca258d2c8e | DRAFT | 监控工程维护方 | 项目方 | M1-PROBE | N/A |
| PDA-INGEST | API | 证据接入 | 证据接入服务 | 业务单元/证据接入服务/spec.md | 0.2.3 | baa0ccc33433e11ed8eec492e5882f959ea3366eeb978abd065726a198e1705c | DRAFT | 监控工程维护方 | 项目方 | M1-INGEST | N/A |

> 类型只使用 `BILL`、`MASTER`、`REPORT`、`FLOW`、`JOB`、`EVENT`、`API`、`UI`、`SHARED`。状态只使用 `DRAFT`、`REVIEWING`、`CURRENT`、`ACCEPTED`、`SUPERSEDED`、`CANCELLED`。Spec路径必须为 `业务单元/<中文业务名>/spec.md`（Shared 为 `公共能力/<中文能力名>/spec.md`），一个 Unit 只能绑定一个唯一中文目录；不从标题或 Unit ID 推导目录。

## 3. Shared Spec 目录
<!-- specset:shared -->
| Shared ID | 类型 | 标题 | Spec路径 | 版本 | SHA256 | 状态 | Owner |
|---|---|---|---|---|---|---|---|

## 4. 业务旅程
<!-- specset:journeys -->
| Journey ID | 名称 | 起点 | 终点 | 参与Unit | Owner | 验收范围 |
|---|---|---|---|---|---|---|

## 5. 单元依赖
<!-- specset:dependencies -->
| 来源Unit | 目标Unit/Shared | 关系 | 强度 | Contract/事件引用 | 失败影响 |
|---|---|---|---|---|---|
| PDA-PROBE | API-PDA-MONITOR | 复用 Trace 上下文与 Agent 安装形态，不改其行为 | SOFT | SkyWalking 公开上下文 API | Trace 上下文不可用时证据标 TRACE_MISSING，采集仍可进行 |
| PDA-INGEST | PDA-PROBE | 消费采集侧证据批次 | HARD | CTR-PROBE-01 与 CTR-INGEST-01 成对 | 采集侧按断链规则本地保留并按限额丢弃，恢复后补传 |

> 强度只使用 `HARD`、`SOFT`。HARD 依赖必须进入同一开发/测试准入影响分析。

## 6. Snapshot 索引
<!-- specset:snapshots -->
| Snapshot ID | 父Snapshot | SpecSet版本 | Snapshot路径 | Root SHA256 | Source Revision | 变更范围 | 回滚目标 | 状态 | 创建时间 | 确认人 |
|---|---|---|---|---|---|---|---|---|---|---|
| SNAPSHOT-M0-G0-1 | N/A | 0.1.0 | 冻结版本/M0-G0-1/snapshot.md | fdb5914aa9fa877640d1ba21797feac600971f0c1539ea5149e66884e365ce7b | da888de8e0654eadc763e7c82446240d5953ef61 | 首次冻结：本地 M0 现状；纳入 CTX-PROJECT v0.1.0 与 API-PDA-MONITOR v0.1.0；真实苍穹及 M1–M4 未纳入 | N/A | CURRENT | 2026-11-24T06:10:45Z | 项目方（2026-11-24 回复：确认 M0 基线） |
| SNAPSHOT-M1-G1C-1 | SNAPSHOT-M0-G0-1 | 0.1.0 | 冻结版本/M1-G1C-1/snapshot.md | 7283d9b04d3cd055f06b6079b610c9145a2012a8d9d24ec32303980ce042b91c | 50a06d00118ada079145b9bdaf55495378d6c912 | M1 需求候选评审输入：纳入 PDA-PROBE v0.1.0 与 PDA-INGEST v0.1.0；不含设计与实现 | SNAPSHOT-M0-G0-1 | SUPERSEDED | 2026-11-24T06:46:26Z | 未确认 |
| SNAPSHOT-M1-G1C-2 | SNAPSHOT-M1-G1C-1 | 0.1.0 | 冻结版本/M1-G1C-2/snapshot.md | 04335bfa3a5c6d167bcd0823e0fb15e133017f59cbe9eb1314b8b19e6a2fb63d | 370ddbec50c7675b18ca84d70f2ecd6a25b0ffd6 | M1 需求候选评审输入（替代 G1C-1）：按项目方 18 项确认清单回填后的 PDA-PROBE v0.2.0 与 PDA-INGEST v0.2.0；不含设计与实现 | SNAPSHOT-M0-G0-1 | SUPERSEDED | 2026-11-24T07:44:33Z | 项目方已答复确认清单（2026-11-24）；已被 G1C-3 替代 |
| SNAPSHOT-M1-G1C-3 | SNAPSHOT-M1-G1C-2 | 0.1.0 | 冻结版本/M1-G1C-3/snapshot.md | 1c5852ee0dc4a338e6eaacfa64e970b59b018cec099a2e2388b2e7e23efb251f | f65af3fd2c3cf14428d255520de90d10e7a5b0cb | M1 需求候选评审输入（替代 G1C-2）：按首轮独立需求质检 findings 加固后的 PDA-PROBE v0.2.1 与 PDA-INGEST v0.2.1；不含设计与实现 | SNAPSHOT-M1-G1C-2 | SUPERSEDED | 2026-11-24T08:33:04Z | 已被 G1C-4 替代（第二轮质检 84/76 分均 BLOCKED） |
| SNAPSHOT-M1-G1C-4 | SNAPSHOT-M1-G1C-3 | 0.1.0 | 冻结版本/M1-G1C-4/snapshot.md | 442b3a3fb41ade20a589ee3ea12634c67b2900e494b1e1f0e5f9787e9033f868 | 1ee9c9adc70642c38c9d552cf64a5c688ffa13ac | M1 需求候选评审输入（替代 G1C-3）：按第二轮独立需求质检 findings 加固后的 PDA-PROBE v0.2.2 与 PDA-INGEST v0.2.2，含 CTX-PROJECT v0.1.1 与 API-PDA-MONITOR v0.1.1；不含设计与实现 | SNAPSHOT-M1-G1C-3 | SUPERSEDED | 2026-11-24T08:52:00Z | 已被 G1C-5 替代（第三轮质检 `PDA-PROBE` `BLOCKED` 83 分，G1 未通过） |
| SNAPSHOT-M1-G1C-5 | SNAPSHOT-M1-G1C-4 | 0.1.0 | 冻结版本/M1-G1C-5/snapshot.md | d8e4fe8986e28069e14c708e1e3c30bc66fcd24432c5c17c746fb37c66bd16ce | 4eba3f707af4b25d8684276ddee38215ef784207 | M1 需求候选评审输入（替代 G1C-4）：按第三轮质检阻断项与项目方 2026-11-24 裁决修订的 PDA-PROBE v0.2.3；PDA-INGEST 保持 v0.2.2；不含设计与实现 | SNAPSHOT-M1-G1C-4 | SUPERSEDED | 2026-11-24T09:40:00Z | 已被 G1C-6 替代（第四轮质检 `PDA-PROBE` `REWORK` 87 分，G1 未通过） |
| SNAPSHOT-M1-G1C-6 | SNAPSHOT-M1-G1C-5 | 0.1.0 | 冻结版本/M1-G1C-6/snapshot.md | 09e0515d4ad307ab5f92e855317eb2977093758fdb5a7e9694ec8a3eabf5d8ef | 41fa034d8770c0d452e8d5a8a1d7faebf102d597 | M1 需求候选评审输入（替代 G1C-5）：按第四轮质检 MAJOR `R4-01` 与项目方裁决 `CONFIRM-M1-24` 修订的 PDA-PROBE v0.2.4 与 PDA-INGEST v0.2.3；不含设计与实现 | SNAPSHOT-M1-G1C-5 | DRAFT | 2026-11-24T11:00:00Z | 项目方裁决 `CONFIRM-M1-24`（2026-11-24）并授权另起检查 Run；G1 结论待第五轮独立需求质检 |

## 7. 变更历史
<!-- specset:changeHistory -->
| CHG ID | Run ID | 版本级别 | 版本 | Snapshot ID | 时间 | 影响Unit/Shared | 原因 | 用户确认 |
|---|---|---|---|---|---|---|---|---|
| `CHG-PDA-M0-G0` | `RUN-M0-G0-20261124` | INITIAL | 0.1.0 | `SNAPSHOT-M0-G0-1` | 2026-11-24 | `CTX-PROJECT`、`API-PDA-MONITOR` | 首次冻结本地 M0 现状与单元边界 | `EVD-M0-G0-CONFIRM` |
| `CHG-M1-G1C` | `RUN-M1-REQ-20261124` | MINOR | 0.1.0 | `SNAPSHOT-M1-G1C-1` | 2026-11-24 | `PDA-PROBE`、`PDA-INGEST` | 登记 M1 需求候选并按独立质检修正后封存评审输入 | 已由 `CHG-M1-G1C-2` 替代 |
| `CHG-M1-G1C-2` | `RUN-M1-CONFIRM-20261124` | MINOR | 0.2.0 | `SNAPSHOT-M1-G1C-2` | 2026-11-24 | `PDA-PROBE`、`PDA-INGEST` | 按项目方 18 项确认清单答复回填确认字段，限定 JFR 采集范围，重新封存 G1 评审候选 | 项目方（2026-11-24 答复确认清单） |
| `CHG-M1-G1C-3` | `RUN-M1-QA2-REWORK-20261124` | PATCH | 0.2.1 | `SNAPSHOT-M1-G1C-3` | 2026-11-24 | `PDA-PROBE`、`PDA-INGEST` | 按首轮独立需求质检 findings 加固两份需求候选并重新封存 G1 评审输入 | 项目方确认 G1 就绪意向（2026-11-24）；待第二轮质检 |
| `CHG-PDA-M0-ADMIN` | `RUN-M1-ADMIN-DEFAULT-20261124` | PATCH | 0.1.1 | `SNAPSHOT-M1-G1C-4` | 2026-11-24 | `CTX-PROJECT`、`API-PDA-MONITOR` | 本地 Horizon 默认管理员改为 admin，删除私有口令文件 | 使用方指令（2026-11-24） |
| `CHG-M1-G1C-4` | `RUN-M1-QA3-REWORK-20261124` | PATCH | 0.2.2 | `SNAPSHOT-M1-G1C-4` | 2026-11-24 | `PDA-PROBE`、`PDA-INGEST` | 按第二轮独立需求质检 findings 加固两份需求候选并重新封存 G1 评审输入 | 项目方书面裁决 `CONFIRM-M1-19～21` 与风险接受 `EVD-M1-G1-RISK-ACCEPT` |
| `CHG-M1-G1C-5` | `RUN-M1-QA4-REWORK-20261124` | PATCH | 0.2.3 | `SNAPSHOT-M1-G1C-5` | 2026-11-24 | `PDA-PROBE` | 按第三轮独立需求质检阻断项修订采集侧候选（`BDD-PROBE-16..21` 确认、证据包超 200 MB 丢弃并计数、`Q-PROBE-09` 期限、新增 `Q-PROBE-11`）并重新封存 G1 评审输入 | 项目方书面裁决 `CONFIRM-M1-22`、`CONFIRM-M1-23`（2026-11-24） |
| `CHG-M1-G1C-6` | `RUN-M1-QA5-REWORK-20261124` | PATCH | 0.2.4 | `SNAPSHOT-M1-G1C-6` | 2026-11-24 | `PDA-PROBE`、`PDA-INGEST` | 按第四轮独立需求质检 `R4-01`/`R4-02`/`F-R4-01` 与项目方裁决 `CONFIRM-M1-24`：校验和不符与证据包超限统一为丢弃并计数、不重试、不自动重建，补 `BDD-PROBE-22/23` 与 `TCOND-PROBE-20/21`，两份说明书升 v0.6 并重新封存 G1 评审输入 | 项目方书面裁决 `CONFIRM-M1-24`（2026-11-24） |
