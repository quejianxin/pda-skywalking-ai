---
documentVersion: "3.0"
specSetId: "SPECSET-PDA-COSMIC7"
specSetVersion: "0.1.0"
manifestHash: "6fc4db1dcc528930688ecb92e9525ac33b865fb5e7c78e4e549e2d25231d3cd9"
snapshotId: "SNAPSHOT-M1-G1C-2"
snapshotRootHash: "04335bfa3a5c6d167bcd0823e0fb15e133017f59cbe9eb1314b8b19e6a2fb63d"
updatedAt: "2026-11-24"
---

# Artifact Registry

> 只登记 SpecSet 派生制品、代码和证据，不保存业务正文。仅 Orchestrator 可写。

| 制品ID | 类型 | Snapshot ID | Snapshot Root Hash | Unit/Shared ID | 文档版本 | 中文名称 | 文档哈希 | 来源分区/ID | 来源类型 | 来源 Run | Baseline准入 | Run ID | 环境 | Owner | 状态 | 权威路径/对象 | 客户交付路径 | SHA256 | 依赖 | 被依赖项 | 生成时间 |
|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|
| `ART-M1-CAND` | 需求候选说明 | `SNAPSHOT-M1-G1C-2` | 04335bfa3a5c6d167bcd0823e0fb15e133017f59cbe9eb1314b8b19e6a2fb63d | `PDA-PROBE`、`PDA-INGEST` | 0.2.0 | M1 需求候选（含三方比对与 18 项确认回填） | 80cad30033088b9275b3e8074c6d5b2e2cb2595507b0f1c866f0dfc28699e2c6；45fa36c6789a6e018e5a1da29b41202c53f1fdda10ddb32e1a459ee848c5cdf8 | `unit:requirement.*`、`unit:sources` | Spec 分区 | 业务单元/证据采集Agent/spec.md；业务单元/证据接入服务/spec.md | NO | `RUN-M1-CONFIRM-20261124` | 本地 | 总控 | DRAFT | 项目级材料/M1需求候选.md | 未交付 | a5aad4100818c83dfba4bb956896288c28636b58cd53a837c7fef0dcc3bd3e9a | `SNAPSHOT-M1-G1C-2` | `SNAPSHOT-M1-G1C-2` | 2026-11-24 |
| `ART-M1-QA-PROBE` | 质检报告 | `SNAPSHOT-M1-G1C-2` | 04335bfa3a5c6d167bcd0823e0fb15e133017f59cbe9eb1314b8b19e6a2fb63d | `PDA-PROBE` | 0.2.0 | 需求确定性检查报告（`STRUCTURE_PASS`，BLOCKER 0、MAJOR 0） | 80cad30033088b9275b3e8074c6d5b2e2cb2595507b0f1c866f0dfc28699e2c6 | `unit:requirement.*` | Spec 分区 | 业务单元/证据采集Agent/spec.md | NO | `RUN-M1-QA-20261124-PROBE-2` | 本地 | 需求质检 | DRAFT | 业务单元/证据采集Agent/质检/需求确定性检查-20261124.md | 未交付 | 77c511dee933bd17d0178e7baee3f43d8c68127dbb426599fb05cf506865e09e | `SNAPSHOT-M1-G1C-2` | `SNAPSHOT-M1-G1C-2` | 2026-11-24 |
| `ART-M1-QA-INGEST` | 质检报告 | `SNAPSHOT-M1-G1C-2` | 04335bfa3a5c6d167bcd0823e0fb15e133017f59cbe9eb1314b8b19e6a2fb63d | `PDA-INGEST` | 0.2.0 | 需求确定性检查报告（`STRUCTURE_PASS`，BLOCKER 0、MAJOR 0） | 45fa36c6789a6e018e5a1da29b41202c53f1fdda10ddb32e1a459ee848c5cdf8 | `unit:requirement.*` | Spec 分区 | 业务单元/证据接入服务/spec.md | NO | `RUN-M1-QA-20261124-INGEST-2` | 本地 | 需求质检 | DRAFT | 业务单元/证据接入服务/质检/需求确定性检查-20261124.md | 未交付 | 4d4b1b2ff21ae783b7b378748f4f75d71e8ee0ea55bc9808ad2d581838a8d49f | `SNAPSHOT-M1-G1C-2` | `SNAPSHOT-M1-G1C-2` | 2026-11-24 |
| `ART-M1-REQ-PROBE` | 需求说明书 | `SNAPSHOT-M1-G1C-2` | 04335bfa3a5c6d167bcd0823e0fb15e133017f59cbe9eb1314b8b19e6a2fb63d | PDA-PROBE | 0.2.0 | 证据采集Agent 客户化需求设计说明书（评审稿） | e6e077bfff5d75eedef949ad1db55493bc44dbddf77a7a3834583c9bc3879c83 | `unit:requirement.*`、`unit:contract.*` | Spec 分区 | 业务单元/证据采集Agent/spec.md | NO | `RUN-M1-DOC-20261124-2` | 本地 | 需求文档 | DRAFT | 业务单元/证据采集Agent/需求/证据采集Agent-客户化需求设计说明书-v0.2-评审稿.md | 未交付 | e6e077bfff5d75eedef949ad1db55493bc44dbddf77a7a3834583c9bc3879c83 | `SNAPSHOT-M1-G1C-2`；来源 PDA-PROBE@0.2.0（80cad30033088b9275b3e8074c6d5b2e2cb2595507b0f1c866f0dfc28699e2c6） | `SNAPSHOT-M1-G1C-2` | 2026-11-24 |
| `ART-M1-REQ-INGEST` | 需求说明书 | `SNAPSHOT-M1-G1C-2` | 04335bfa3a5c6d167bcd0823e0fb15e133017f59cbe9eb1314b8b19e6a2fb63d | PDA-INGEST | 0.2.0 | 证据接入服务 客户化需求设计说明书（评审稿） | 36de6e30e4d0d8342dce1366585f0f45f5da162428ca3157dff1b7b760116a83 | `unit:requirement.*`、`unit:contract.*` | Spec 分区 | 业务单元/证据接入服务/spec.md | NO | `RUN-M1-DOC-20261124-2` | 本地 | 需求文档 | DRAFT | 业务单元/证据接入服务/需求/证据接入服务-客户化需求设计说明书-v0.2-评审稿.md | 未交付 | 36de6e30e4d0d8342dce1366585f0f45f5da162428ca3157dff1b7b760116a83 | `SNAPSHOT-M1-G1C-2`；来源 PDA-INGEST@0.2.0（45fa36c6789a6e018e5a1da29b41202c53f1fdda10ddb32e1a459ee848c5cdf8） | `SNAPSHOT-M1-G1C-2` | 2026-11-24 |

M0 只冻结现状规格，没有派生制品、代码变更或新增 Evidence 文件；历史验收证据见 `执行证据/`，不属于 `SNAPSHOT-M0-G0-1` 派生制品。M1 五行均为需求阶段评审输入，`Baseline准入` 为 `NO`，不构成 G1 通过；两份说明书状态为 `DRAFT` 评审稿，来源守门判定 `ALLOW_REVIEW_DRAFT`。项目方已于 2026-11-24 答复 18 项确认清单，两份确定性检查由 `BLOCKED` 转为 `STRUCTURE_PASS`；G1 结论仍待项目方确认。

## 状态说明

`DRAFT`、`CURRENT`、`STALE`、`BLOCKED`、`SUPERSEDED`、`ACCEPTED`、`ARCHIVED`。

实现制品只登记真实源码路径或平台对象标识，不保存第二份代码。当前 Run 产物的 `Baseline准入` 必须为 `NO`。
