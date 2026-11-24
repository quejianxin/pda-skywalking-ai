---
documentVersion: "3.0"
specSetId: "SPECSET-PDA-COSMIC7"
specSetVersion: "0.1.0"
manifestHash: "c8570dbf6810e8326128843f5d5954197b5de56d86f45d739c37d1190a336c8e"
snapshotId: "SNAPSHOT-M1-G1C-1"
snapshotRootHash: "7283d9b04d3cd055f06b6079b610c9145a2012a8d9d24ec32303980ce042b91c"
updatedAt: "2026-11-24"
---

# Artifact Registry

> 只登记 SpecSet 派生制品、代码和证据，不保存业务正文。仅 Orchestrator 可写。

| 制品ID | 类型 | Snapshot ID | Snapshot Root Hash | Unit/Shared ID | 文档版本 | 中文名称 | 文档哈希 | 来源分区/ID | 来源类型 | 来源 Run | Baseline准入 | Run ID | 环境 | Owner | 状态 | 权威路径/对象 | 客户交付路径 | SHA256 | 依赖 | 被依赖项 | 生成时间 |
|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|
| `ART-M1-CAND` | 需求候选说明 | `SNAPSHOT-M1-G1C-1` | 7283d9b04d3cd055f06b6079b610c9145a2012a8d9d24ec32303980ce042b91c | `PDA-PROBE`、`PDA-INGEST` | 0.1.0 | M1 需求候选（含三方比对） | 1f649107a1c2c59bb575d079ba7a0e63069c08709414f8ee95818494daf719a7；2e849f89a6efabd5d6726e775b254534fa8e618954d59c3968edc5286ca44104 | `unit:requirement.*`、`unit:sources` | Spec 分区 | 业务单元/证据采集Agent/spec.md；业务单元/证据接入服务/spec.md | NO | `RUN-M1-REQ-20261124` | 本地 | 总控 | DRAFT | 项目级材料/M1需求候选.md | 未交付 | a5aad4100818c83dfba4bb956896288c28636b58cd53a837c7fef0dcc3bd3e9a | `SNAPSHOT-M1-G1C-1` | `SNAPSHOT-M1-G1C-1` | 2026-11-24 |
| `ART-M1-QA-PROBE` | 质检报告 | `SNAPSHOT-M1-G1C-1` | 7283d9b04d3cd055f06b6079b610c9145a2012a8d9d24ec32303980ce042b91c | `PDA-PROBE` | 0.1.0 | 需求确定性检查报告 | 1f649107a1c2c59bb575d079ba7a0e63069c08709414f8ee95818494daf719a7 | `unit:requirement.*` | Spec 分区 | 业务单元/证据采集Agent/spec.md | NO | `RUN-M1-QA-20261124-PROBE` | 本地 | 需求质检 | BLOCKED | 业务单元/证据采集Agent/质检/需求确定性检查-20261124.md | 未交付 | ed57dc38f07bc269083f3cf784414d0038260f8f975f8d0f444ce19e01d4fbb5 | `SNAPSHOT-M1-G1C-1` | `SNAPSHOT-M1-G1C-1` | 2026-11-24 |
| `ART-M1-QA-INGEST` | 质检报告 | `SNAPSHOT-M1-G1C-1` | 7283d9b04d3cd055f06b6079b610c9145a2012a8d9d24ec32303980ce042b91c | `PDA-INGEST` | 0.1.0 | 需求确定性检查报告 | 2e849f89a6efabd5d6726e775b254534fa8e618954d59c3968edc5286ca44104 | `unit:requirement.*` | Spec 分区 | 业务单元/证据接入服务/spec.md | NO | `RUN-M1-QA-20261124-INGEST` | 本地 | 需求质检 | BLOCKED | 业务单元/证据接入服务/质检/需求确定性检查-20261124.md | 未交付 | 9c9611a4fb55a41a5283773e69825836b7619bd870963eb3c6c29b9f020fc95d | `SNAPSHOT-M1-G1C-1` | `SNAPSHOT-M1-G1C-1` | 2026-11-24 |
| `ART-M1-REQ-PROBE` | 需求说明书 | `SNAPSHOT-M1-G1C-1` | 7283d9b04d3cd055f06b6079b610c9145a2012a8d9d24ec32303980ce042b91c | PDA-PROBE | 0.1.0 | 证据采集Agent 客户化需求设计说明书（评审稿） | e08f2feaf009b6bf8f37eee370e879d819ee1435afc1dfb0aa0b574fda8dd99c | `unit:requirement.*`、`unit:contract.*` | Spec 分区 | 业务单元/证据采集Agent/spec.md | NO | `RUN-M1-DOC-20261124` | 本地 | 需求文档 | DRAFT | 业务单元/证据采集Agent/需求/证据采集Agent-客户化需求设计说明书-v0.1-评审稿.md | 未交付 | e08f2feaf009b6bf8f37eee370e879d819ee1435afc1dfb0aa0b574fda8dd99c | `SNAPSHOT-M1-G1C-1`；来源 PDA-PROBE@0.1.0（1f649107a1c2c59bb575d079ba7a0e63069c08709414f8ee95818494daf719a7） | `SNAPSHOT-M1-G1C-1` | 2026-11-24 |
| `ART-M1-REQ-INGEST` | 需求说明书 | `SNAPSHOT-M1-G1C-1` | 7283d9b04d3cd055f06b6079b610c9145a2012a8d9d24ec32303980ce042b91c | PDA-INGEST | 0.1.0 | 证据接入服务 客户化需求设计说明书（评审稿） | a014177875f8fc176896f05c251319e2d55a3ab153ec0325aeca17cb44c8a8ee | `unit:requirement.*`、`unit:contract.*` | Spec 分区 | 业务单元/证据接入服务/spec.md | NO | `RUN-M1-DOC-20261124` | 本地 | 需求文档 | DRAFT | 业务单元/证据接入服务/需求/证据接入服务-客户化需求设计说明书-v0.1-评审稿.md | 未交付 | a014177875f8fc176896f05c251319e2d55a3ab153ec0325aeca17cb44c8a8ee | `SNAPSHOT-M1-G1C-1`；来源 PDA-INGEST@0.1.0（2e849f89a6efabd5d6726e775b254534fa8e618954d59c3968edc5286ca44104） | `SNAPSHOT-M1-G1C-1` | 2026-11-24 |

M0 只冻结现状规格，没有派生制品、代码变更或新增 Evidence 文件；历史验收证据见 `执行证据/`，不属于 `SNAPSHOT-M0-G0-1` 派生制品。M1 五行均为需求阶段评审输入，`Baseline准入` 为 `NO`，不构成 G1 通过；两份说明书状态为 `DRAFT` 评审稿，来源守门判定 `ALLOW_REVIEW_DRAFT`，尚未取得项目方确认。

## 状态说明

`DRAFT`、`CURRENT`、`STALE`、`BLOCKED`、`SUPERSEDED`、`ACCEPTED`、`ARCHIVED`。

实现制品只登记真实源码路径或平台对象标识，不保存第二份代码。当前 Run 产物的 `Baseline准入` 必须为 `NO`。
