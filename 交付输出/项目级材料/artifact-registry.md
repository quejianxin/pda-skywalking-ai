---
documentVersion: "3.0"
specSetId: "SPECSET-PDA-COSMIC7"
specSetVersion: "0.1.0"
manifestHash: "6250efc0a4a5a6dce6f3b1e0686508bc6a3c5028381e4bb3af9a95b6f2ad8ecd"
snapshotId: "SNAPSHOT-M1-G1C-3"
snapshotRootHash: "1c5852ee0dc4a338e6eaacfa64e970b59b018cec099a2e2388b2e7e23efb251f"
updatedAt: "2026-11-24"
---

# Artifact Registry

> 只登记 SpecSet 派生制品、代码和证据，不保存业务正文。仅 Orchestrator 可写。

| 制品ID | 类型 | Snapshot ID | Snapshot Root Hash | Unit/Shared ID | 文档版本 | 中文名称 | 文档哈希 | 来源分区/ID | 来源类型 | 来源 Run | Baseline准入 | Run ID | 环境 | Owner | 状态 | 权威路径/对象 | 客户交付路径 | SHA256 | 依赖 | 被依赖项 | 生成时间 |
|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|
| `ART-M1-CAND` | 需求候选说明 | `SNAPSHOT-M1-G1C-3` | 1c5852ee0dc4a338e6eaacfa64e970b59b018cec099a2e2388b2e7e23efb251f | `PDA-PROBE`、`PDA-INGEST` | 0.2.1 | M1 需求候选（含三方比对与 18 项确认回填） | 4e34a495aa6a0052262677a36b16842c2f8ff1da13af25733783d83b2a7f160f；119e44b165f53f9269ffd0dc25880309982ccdef88d88a82e908c9a796809d2b | `unit:requirement.*`、`unit:sources` | Spec 分区 | 业务单元/证据采集Agent/spec.md；业务单元/证据接入服务/spec.md | NO | `RUN-M1-QA2-REWORK-20261124` | 本地 | 总控 | DRAFT | 项目级材料/M1需求候选.md | 未交付 | a5aad4100818c83dfba4bb956896288c28636b58cd53a837c7fef0dcc3bd3e9a | `SNAPSHOT-M1-G1C-3` | `SNAPSHOT-M1-G1C-3` | 2026-11-24 |
| `ART-M1-QA-PROBE` | 质检报告 | `SNAPSHOT-M1-G1C-3` | 1c5852ee0dc4a338e6eaacfa64e970b59b018cec099a2e2388b2e7e23efb251f | `PDA-PROBE` | 0.2.1 | 需求确定性检查报告（`STRUCTURE_PASS`，BLOCKER 0、MAJOR 0） | 4e34a495aa6a0052262677a36b16842c2f8ff1da13af25733783d83b2a7f160f | `unit:requirement.*` | Spec 分区 | 业务单元/证据采集Agent/spec.md | NO | `RUN-M1-QA-20261124-PROBE-3` | 本地 | 需求质检 | DRAFT | 业务单元/证据采集Agent/质检/需求确定性检查-20261124.md | 未交付 | 37ead70cefbd06b318a64ddaaf0fe88a7af1504d3d2be8a3695d1b8f2f959408 | `SNAPSHOT-M1-G1C-3` | `SNAPSHOT-M1-G1C-3` | 2026-11-24 |
| `ART-M1-QA-INGEST` | 质检报告 | `SNAPSHOT-M1-G1C-3` | 1c5852ee0dc4a338e6eaacfa64e970b59b018cec099a2e2388b2e7e23efb251f | `PDA-INGEST` | 0.2.1 | 需求确定性检查报告（`STRUCTURE_PASS`，BLOCKER 0、MAJOR 0） | 119e44b165f53f9269ffd0dc25880309982ccdef88d88a82e908c9a796809d2b | `unit:requirement.*` | Spec 分区 | 业务单元/证据接入服务/spec.md | NO | `RUN-M1-QA-20261124-INGEST-3` | 本地 | 需求质检 | DRAFT | 业务单元/证据接入服务/质检/需求确定性检查-20261124.md | 未交付 | 4c089f0eae73046540a427af816f8b574d64766f4a7241df641fb471de625a53 | `SNAPSHOT-M1-G1C-3` | `SNAPSHOT-M1-G1C-3` | 2026-11-24 |
| `ART-M1-REQ-PROBE` | 需求说明书 | `SNAPSHOT-M1-G1C-3` | 1c5852ee0dc4a338e6eaacfa64e970b59b018cec099a2e2388b2e7e23efb251f | PDA-PROBE | 0.2.1 | 证据采集Agent 客户化需求设计说明书（评审稿） | d399b6b3ef8dc4dec970b8cc3baa568e17e9f481dea8087a9c7d51b5a98844a0 | `unit:requirement.*`、`unit:contract.*` | Spec 分区 | 业务单元/证据采集Agent/spec.md | NO | `RUN-M1-DOC-20261124-3` | 本地 | 需求文档 | DRAFT | 业务单元/证据采集Agent/需求/证据采集Agent-客户化需求设计说明书-v0.3-评审稿.md | 未交付 | d399b6b3ef8dc4dec970b8cc3baa568e17e9f481dea8087a9c7d51b5a98844a0 | `SNAPSHOT-M1-G1C-3`；来源 PDA-PROBE@0.2.1（4e34a495aa6a0052262677a36b16842c2f8ff1da13af25733783d83b2a7f160f） | `SNAPSHOT-M1-G1C-3` | 2026-11-24 |
| `ART-M1-REQ-INGEST` | 需求说明书 | `SNAPSHOT-M1-G1C-3` | 1c5852ee0dc4a338e6eaacfa64e970b59b018cec099a2e2388b2e7e23efb251f | PDA-INGEST | 0.2.1 | 证据接入服务 客户化需求设计说明书（评审稿） | bbe441a8176f095f163621d5c4539bc66d4931d7c6dca722cfda2fcae29909dc | `unit:requirement.*`、`unit:contract.*` | Spec 分区 | 业务单元/证据接入服务/spec.md | NO | `RUN-M1-DOC-20261124-3` | 本地 | 需求文档 | DRAFT | 业务单元/证据接入服务/需求/证据接入服务-客户化需求设计说明书-v0.3-评审稿.md | 未交付 | bbe441a8176f095f163621d5c4539bc66d4931d7c6dca722cfda2fcae29909dc | `SNAPSHOT-M1-G1C-3`；来源 PDA-INGEST@0.2.1（119e44b165f53f9269ffd0dc25880309982ccdef88d88a82e908c9a796809d2b） | `SNAPSHOT-M1-G1C-3` | 2026-11-24 |

M0 只冻结现状规格，没有派生制品、代码变更或新增 Evidence 文件；历史验收证据见 `执行证据/`，不属于 `SNAPSHOT-M0-G0-1` 派生制品。M1 五行均为需求阶段评审输入，`Baseline准入` 为 `NO`，不构成 G1 通过；两份说明书为 v0.3 评审稿（`REVIEWING`），来源守门判定 `ALLOW_REVIEW_DRAFT`。项目方已于 2026-11-24 确认 G1 就绪意向；首轮独立需求质检为 `BLOCKED`（68 分、65 分），候选已按 findings 加固并重新封存为 `SNAPSHOT-M1-G1C-3`，G1 结论待第二轮独立质检。

## 状态说明

`DRAFT`、`CURRENT`、`STALE`、`BLOCKED`、`SUPERSEDED`、`ACCEPTED`、`ARCHIVED`。

实现制品只登记真实源码路径或平台对象标识，不保存第二份代码。当前 Run 产物的 `Baseline准入` 必须为 `NO`。
