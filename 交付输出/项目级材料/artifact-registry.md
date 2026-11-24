---
documentVersion: "3.1"
specSetId: "SPECSET-PDA-COSMIC7"
specSetVersion: "0.1.0"
manifestHash: "22181aa531a678e83492bf155486f3e1a95d32dfb3757f300dd82e6043f6b364"
snapshotId: "SNAPSHOT-M1-G1C-5"
snapshotRootHash: "d8e4fe8986e28069e14c708e1e3c30bc66fcd24432c5c17c746fb37c66bd16ce"
updatedAt: "2026-11-24"
---

# Artifact Registry

> 只登记 SpecSet 派生制品、代码和证据，不保存业务正文。仅 Orchestrator 可写。

| 制品ID | 类型 | Snapshot ID | Snapshot Root Hash | Unit/Shared ID | 文档版本 | 中文名称 | 文档哈希 | 来源分区/ID | 来源类型 | 来源 Run | Baseline准入 | Run ID | 环境 | Owner | 状态 | 权威路径/对象 | 客户交付路径 | SHA256 | 依赖 | 被依赖项 | 生成时间 |
|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|
| `ART-M1-CAND` | 需求候选说明 | `SNAPSHOT-M1-G1C-5` | d8e4fe8986e28069e14c708e1e3c30bc66fcd24432c5c17c746fb37c66bd16ce | `PDA-PROBE`、`PDA-INGEST` | 0.2.3 | M1 需求候选（含三方比对与 18 项确认回填） | 4f1ebdfcba9c120dd42497a5e1a88bdba60f208fdc0c8f9501dc043b12e8882e；8421e5f9b7dad493797279555dc9920b0750e815737b0d8d4f108837b83dbadd | `unit:requirement.*`、`unit:sources` | Spec 分区 | 业务单元/证据采集Agent/spec.md；业务单元/证据接入服务/spec.md | NO | `RUN-M1-QA4-REWORK-20261124` | 本地 | 总控 | DRAFT | 项目级材料/M1需求候选.md | 未交付 | a5aad4100818c83dfba4bb956896288c28636b58cd53a837c7fef0dcc3bd3e9a | `SNAPSHOT-M1-G1C-5` | `SNAPSHOT-M1-G1C-5` | 2026-11-24 |
| `ART-M1-QA-PROBE` | 质检报告 | `SNAPSHOT-M1-G1C-5` | d8e4fe8986e28069e14c708e1e3c30bc66fcd24432c5c17c746fb37c66bd16ce | `PDA-PROBE` | 0.2.3 | 需求确定性检查报告（`STRUCTURE_PASS`，BLOCKER 0、MAJOR 0） | 4f1ebdfcba9c120dd42497a5e1a88bdba60f208fdc0c8f9501dc043b12e8882e | `unit:requirement.*` | Spec 分区 | 业务单元/证据采集Agent/spec.md | NO | `RUN-M1-QA-20261124-PROBE-5` | 本地 | 需求质检 | DRAFT | 业务单元/证据采集Agent/质检/需求确定性检查-20261124.md | 未交付 | e3615a08ccf98027ad299f052397c8d3793575f1daa6b411a9ec2b57a275fcc6 | `SNAPSHOT-M1-G1C-5` | `SNAPSHOT-M1-G1C-5` | 2026-11-24 |
| `ART-M1-QA-INGEST` | 质检报告 | `SNAPSHOT-M1-G1C-5` | d8e4fe8986e28069e14c708e1e3c30bc66fcd24432c5c17c746fb37c66bd16ce | `PDA-INGEST` | 0.2.2 | 需求确定性检查报告（`STRUCTURE_PASS`，BLOCKER 0、MAJOR 0） | 8421e5f9b7dad493797279555dc9920b0750e815737b0d8d4f108837b83dbadd | `unit:requirement.*` | Spec 分区 | 业务单元/证据接入服务/spec.md | NO | `RUN-M1-QA-20261124-INGEST-5` | 本地 | 需求质检 | DRAFT | 业务单元/证据接入服务/质检/需求确定性检查-20261124.md | 未交付 | 8a6752ce9ae9e02728dedd02212c816a52308e33a8baed718417a9f21d7ada59 | `SNAPSHOT-M1-G1C-5` | `SNAPSHOT-M1-G1C-5` | 2026-11-24 |
| `ART-M1-REQ-PROBE` | 需求说明书 | `SNAPSHOT-M1-G1C-5` | d8e4fe8986e28069e14c708e1e3c30bc66fcd24432c5c17c746fb37c66bd16ce | PDA-PROBE | 0.2.3 | 证据采集Agent 客户化需求设计说明书（评审稿） | 750588fd09cdbbb18884707352d1b7da2050fa2ab17df1cf3fe246c933290374 | `unit:requirement.*`、`unit:contract.*` | Spec 分区 | 业务单元/证据采集Agent/spec.md | NO | `RUN-M1-DOC-20261124-5` | 本地 | 需求文档 | DRAFT | 业务单元/证据采集Agent/需求/证据采集Agent-客户化需求设计说明书-v0.5-评审稿.md | 未交付 | 750588fd09cdbbb18884707352d1b7da2050fa2ab17df1cf3fe246c933290374 | `SNAPSHOT-M1-G1C-5`；来源 PDA-PROBE@0.2.3（4f1ebdfcba9c120dd42497a5e1a88bdba60f208fdc0c8f9501dc043b12e8882e） | `SNAPSHOT-M1-G1C-5` | 2026-11-24 |
| `ART-M1-REQ-INGEST` | 需求说明书 | `SNAPSHOT-M1-G1C-5` | d8e4fe8986e28069e14c708e1e3c30bc66fcd24432c5c17c746fb37c66bd16ce | PDA-INGEST | 0.2.2 | 证据接入服务 客户化需求设计说明书（评审稿） | c5c363c308f6060a1a5c8115c0f046b18fb8901baa16d92fb4e5619065060a01 | `unit:requirement.*`、`unit:contract.*` | Spec 分区 | 业务单元/证据接入服务/spec.md | NO | `RUN-M1-DOC-20261124-5` | 本地 | 需求文档 | DRAFT | 业务单元/证据接入服务/需求/证据接入服务-客户化需求设计说明书-v0.5-评审稿.md | 未交付 | c5c363c308f6060a1a5c8115c0f046b18fb8901baa16d92fb4e5619065060a01 | `SNAPSHOT-M1-G1C-5`；来源 PDA-INGEST@0.2.2（8421e5f9b7dad493797279555dc9920b0750e815737b0d8d4f108837b83dbadd） | `SNAPSHOT-M1-G1C-5` | 2026-11-24 |
| `ART-M1-RISK-ACCEPT` | 证据 | `SNAPSHOT-M1-G1C-5` | d8e4fe8986e28069e14c708e1e3c30bc66fcd24432c5c17c746fb37c66bd16ce | N/A | 1.0 | G1 风险接受记录（项目方 2026-11-24，`EVD-M1-G1-RISK-ACCEPT`） | eb5424be6b80c7895c62e06cfe06b94a0133a20e5ddde113536c749c564ae533 | `EVD-M1-G1-RISK-ACCEPT` | 本地确认 | `RUN-M1-QA3-REWORK-20261124` | NO | `RUN-M1-QA3-REWORK-20261124` | 本地 | 总控 | DRAFT | 项目级材料/执行证据/M1/G1风险接受记录.md | 未交付 | eb5424be6b80c7895c62e06cfe06b94a0133a20e5ddde113536c749c564ae533 | `SNAPSHOT-M1-G1C-5` | `SNAPSHOT-M1-G1C-5` | 2026-11-24 |
| `ART-M1-G1-CONFIRM` | 证据 | `SNAPSHOT-M1-G1C-5` | d8e4fe8986e28069e14c708e1e3c30bc66fcd24432c5c17c746fb37c66bd16ce | PDA-PROBE,PDA-INGEST | 1.4 | G1 需求就绪确认（`EVD-M1-G1-CONFIRM`，仅确认意向，不构成 G1 通过） | 0a56b0d1b02a82af526838db0ea6976d3f9351ad07c531449f9d56c8c057bcd5 | `EVD-M1-G1-CONFIRM` | 本地确认 | `RUN-M1-G1-CONFIRM-20261124` | NO | `RUN-M1-G1-CONFIRM-20261124` | 本地 | 总控 | DRAFT | 项目级材料/执行证据/M1/G1需求就绪确认.md | 未交付 | 0a56b0d1b02a82af526838db0ea6976d3f9351ad07c531449f9d56c8c057bcd5 | `SNAPSHOT-M1-G1C-5`；来源 PDA-PROBE@0.2.3、PDA-INGEST@0.2.2 | `SNAPSHOT-M1-G1C-5` | 2026-11-24 |
| `ART-M1-QA3-PROBE-R3` | 质检报告 | `SNAPSHOT-M1-G1C-4` | 442b3a3fb41ade20a589ee3ea12634c67b2900e494b1e1f0e5f9787e9033f868 | PDA-PROBE | 2.0 | 需求质量检查（第三轮，`BLOCKED`，83 分，BLOCKER 1、MAJOR 1） | 458ae1e61f4c64fd4465f051f2a4118b7786a8998a5f353ea72415ff3e095f40 | `unit:requirement.*` | Spec 分区 | 业务单元/证据采集Agent/spec.md | NO | `RUN-M1-QA3-PROBE-20261124-R3` | 本地 | 独立需求质检 | DRAFT | 业务单元/证据采集Agent/质检/需求质量检查-20261124-R3.md | 未交付 | 458ae1e61f4c64fd4465f051f2a4118b7786a8998a5f353ea72415ff3e095f40 | `SNAPSHOT-M1-G1C-4`；`ART-M1-REQ-PROBE`（06b15384…） | `SNAPSHOT-M1-G1C-4` | 2026-11-24 |
| `ART-M1-QA3-INGEST-R3` | 质检报告 | `SNAPSHOT-M1-G1C-4` | 442b3a3fb41ade20a589ee3ea12634c67b2900e494b1e1f0e5f9787e9033f868 | PDA-INGEST | 2.0 | 需求质量检查（第三轮，`PASS_WITH_RISK`，90 分，BLOCKER 0、MAJOR 0） | 5716a2bfa353da0d7956a5dee26b7d84585346501c4d4e0e0828425bd5a6f903 | `unit:requirement.*` | Spec 分区 | 业务单元/证据接入服务/spec.md | NO | `RUN-M1-QA3-INGEST-20261124-R3` | 本地 | 独立需求质检 | DRAFT | 业务单元/证据接入服务/质检/需求质量检查-20261124-R3.md | 未交付 | 5716a2bfa353da0d7956a5dee26b7d84585346501c4d4e0e0828425bd5a6f903 | `SNAPSHOT-M1-G1C-4`；`ART-M1-REQ-INGEST`（fd28853e…） | `SNAPSHOT-M1-G1C-4` | 2026-11-24 |

M0 只冻结现状规格，没有派生制品、代码变更或新增 Evidence 文件；历史验收证据见 `执行证据/`，不属于 `SNAPSHOT-M0-G0-1` 派生制品。M1 九行均为需求阶段评审输入（含两条项目方确认/风险接受证据与两份第三轮质检报告），`Baseline准入` 为 `NO`，不构成 G1 通过；两份说明书为 v0.5 评审稿（`REVIEWING`），来源守门判定 `ALLOW_REVIEW_DRAFT`。项目方已于 2026-11-24 确认 G1 就绪意向，并就鉴权口径、本地合成范围、租户模型作出书面裁决，随后就第三轮质检阻断项裁决 `CONFIRM-M1-22`（确认 `BDD-PROBE-16..21`）与 `CONFIRM-M1-23`（证据包超 200 MB 丢弃并计数）。首轮、第二轮、第三轮独立需求质检分别为 `BLOCKED`（68/65、84/76、83/90 分）；第三轮 `PDA-INGEST` 为 `PASS_WITH_RISK`、`PDA-PROBE` 为 `BLOCKED`，采集侧已按裁决修订为 0.2.3 并重新封存 `SNAPSHOT-M1-G1C-5`，G1 仍为未通过，结论待第四轮独立需求质检。

## 状态说明

`DRAFT`、`CURRENT`、`STALE`、`BLOCKED`、`SUPERSEDED`、`ACCEPTED`、`ARCHIVED`。

实现制品只登记真实源码路径或平台对象标识，不保存第二份代码。当前 Run 产物的 `Baseline准入` 必须为 `NO`。
