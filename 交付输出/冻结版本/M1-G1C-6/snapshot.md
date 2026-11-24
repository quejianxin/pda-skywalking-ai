---
schemaVersion: "5.0"
specSetId: "SPECSET-PDA-COSMIC7"
specSetVersion: "0.1.0"
snapshotId: "SNAPSHOT-M1-G1C-6"
parentSnapshotId: "SNAPSHOT-M1-G1C-5"
status: "DRAFT"
purpose: "G1_REVIEW"
rootHash: "09e0515d4ad307ab5f92e855317eb2977093758fdb5a7e9694ec8a3eabf5d8ef"
historyMode: "git"
sourceRevision: "41fa034d8770c0d452e8d5a8a1d7faebf102d597"
changeScope: "M1 需求候选评审输入（替代 SNAPSHOT-M1-G1C-5）：按第四轮独立需求质检 MAJOR R4-01 与项目方 2026-11-24 裁决（CONFIRM-M1-24）修订的 PDA-PROBE v0.2.4 与 PDA-INGEST v0.2.3；含 CTX-PROJECT v0.1.1 与 API-PDA-MONITOR v0.1.1；不含设计、任务与实现"
rollbackTargetSnapshotId: "SNAPSHOT-M1-G1C-5"
createdAt: "2026-11-24T11:00:00Z"
sealedAt: "2026-11-24T11:00:00Z"
confirmedBy: "项目方 2026-11-24 就 ERR-PROBE-06（400 CHECKSUM_MISMATCH）处置作出书面裁决（CONFIRM-M1-24：丢弃并计数）并授权另起检查 Run；G1 结论待第五轮独立需求质检"
---

# SpecSet Snapshot · M1-G1C-6

> 本快照冻结 M1 需求候选的评审与回滚输入，不复制 Spec 正文。状态为 `DRAFT`，仅用于 G1 评审。父快照 `SNAPSHOT-M1-G1C-5` 在第四轮独立需求质检中未通过（`RUN-M1-QA4-PROBE-20261124-R4` 为 `REWORK` 87 分，`RUN-M1-QA4-INGEST-20261124-R4` 为 `PASS_WITH_RISK` 88 分），本快照按项目方 2026-11-24 裁决（`CONFIRM-M1-24` 校验和不符取丢弃并计数，`CONFIRM-M1-23` 证据包超 200 MB 同口径）修订两侧候选后重新封存；G1 结论待第五轮独立需求质检，不因本快照封存而改变。

## 成员文件

<!-- snapshot:files -->
| Document ID | 类型 | 相对路径 | 版本 | SHA256 | 状态 |
|---|---|---|---|---|---|
| CTX-PROJECT | CONTEXT | 项目公共信息/project.md | 0.1.1 | 557afb80a1b033c46eb99934dd02e34bb803f00143dc2398edd55f3b5b2ae261 | CURRENT |
| API-PDA-MONITOR | UNIT | 业务单元/本地原生监控底座/spec.md | 0.1.1 | cda1e7532b5f392be6cf32bf95d877a7fd561f4aa0a1d2a783139e4ba4d63fce | CURRENT |
| PDA-PROBE | UNIT | 业务单元/证据采集Agent/spec.md | 0.2.4 | eb465193fefe35e3b519190ecfa4dc3f4aef153bffa249ff799959ca258d2c8e | DRAFT |
| PDA-INGEST | UNIT | 业务单元/证据接入服务/spec.md | 0.2.3 | baa0ccc33433e11ed8eec492e5882f959ea3366eeb978abd065726a198e1705c | DRAFT |

## 冻结检查

| 检查项 | 结果 | Evidence |
|---|---|---|
| 路径均在 Spec 根目录内且不存在越界符号链接 | PASS | 四份成员均为 `交付输出/` 下普通文件 |
| 文件版本、状态和 SHA256 与 Manifest 一致 | PASS | 提交 `41fa034d8770c0d452e8d5a8a1d7faebf102d597` 中的成员字节，与 Manifest 行一致 |
| Root Hash 按相对路径升序重新计算一致 | PASS | `09e0515d4ad307ab5f92e855317eb2977093758fdb5a7e9694ec8a3eabf5d8ef` |
| Unit/Shared 依赖可解析且无未批准循环 | PASS | `PDA-PROBE` 依赖 `API-PDA-MONITOR`（SOFT），`PDA-INGEST` 依赖 `PDA-PROBE`（HARD），无环 |
| 需求确定性校验已执行 | PASS | 两份均为 `STRUCTURE_PASS`，BLOCKER 0、MAJOR 0（`RUN-M1-QA-20261124-PROBE-6`、`RUN-M1-QA-20261124-INGEST-6`） |
| 用户已确认本次评审范围 | PASS | 项目方 2026-11-24 裁决 `CONFIRM-M1-24`（`ERR-PROBE-06` 丢弃并计数）并明确授权另起检查 Run；`CONFIRM-M1-22`、`CONFIRM-M1-23` 与 G1 就绪意向、鉴权口径、本地合成范围、单租户假设沿用既有书面裁决 |
| Source Revision 可重现全部成员正文 | PASS | `git show 41fa034d…:<相对路径>` 逐字节一致 |
| 说明书来源守门（评审模式） | PASS | 两份 v0.6 评审稿均为 `ALLOW_REVIEW_DRAFT`（`RUN-M1-DOC-20261124-6`） |

## 与上一候选的差异

| 项 | SNAPSHOT-M1-G1C-5 | SNAPSHOT-M1-G1C-6 |
|---|---|---|
| CTX-PROJECT | 0.1.1 | 0.1.1（未变） |
| API-PDA-MONITOR | 0.1.1 | 0.1.1（未变） |
| PDA-PROBE | 0.2.3 | 0.2.4（`CHG-M1-G1C-6`，规格内 `CHG-M1-PROBE-QA5`） |
| PDA-INGEST | 0.2.2 | 0.2.3（`CHG-M1-G1C-6`，规格内 `CHG-M1-INGEST-QA5`） |
| Root Hash | `d8e4fe89…` | `09e0515d…` |
| Root 变更原因 | — | 两侧按 `CONFIRM-M1-24` 统一校验和不符与超限处置，补 `BDD-PROBE-22/23`、`TCOND-PROBE-20/21`，修订 `Q-PROBE-09` 断言与 `Q-PROBE-11` 期限，成员哈希变化 |

## 效力边界

| 项 | 状态 |
|---|---|
| G1 需求就绪 | `BLOCKED`：父快照第四轮 `PDA-PROBE` 未通过；本快照为第五轮评审输入，结论待独立需求质检 |
| 真实苍穹版本/补丁/部署拓扑 | `NOT_RUN`：未取得，按 `EVD-M1-G1-RISK-ACCEPT` 结转 G2 |
| 接入端租户隔离 | 单租户假设（`CONFIRM-M1-21`），G2 复核 |
| 认证方式与凭据来源 | G2 设计输入（`CONFIRM-M1-19`），G2 设计评审前关闭 |
| 目标环境只读观察 | `NOT_RUN`：未授权 |
