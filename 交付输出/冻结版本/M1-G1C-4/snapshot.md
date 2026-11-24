---
schemaVersion: "5.0"
specSetId: "SPECSET-PDA-COSMIC7"
specSetVersion: "0.1.0"
snapshotId: "SNAPSHOT-M1-G1C-4"
parentSnapshotId: "SNAPSHOT-M1-G1C-3"
status: "DRAFT"
purpose: "G1_REVIEW"
rootHash: "442b3a3fb41ade20a589ee3ea12634c67b2900e494b1e1f0e5f9787e9033f868"
historyMode: "git"
sourceRevision: "1ee9c9adc70642c38c9d552cf64a5c688ffa13ac"
changeScope: "M1 需求候选评审输入（替代 SNAPSHOT-M1-G1C-3）：纳入 CTX-PROJECT v0.1.1、API-PDA-MONITOR v0.1.1（本地默认管理员口径）、按第二轮独立质检 findings 加固的 PDA-PROBE v0.2.2 与 PDA-INGEST v0.2.2；不含设计、任务与实现"
rollbackTargetSnapshotId: "SNAPSHOT-M1-G1C-3"
createdAt: "2026-11-24T08:52:00Z"
sealedAt: "2026-11-24T08:52:00Z"
confirmedBy: "项目方 2026-11-24 确认 G1 就绪意向，并就鉴权口径、本地合成范围与租户模型作出书面裁决；G1 结论待第三轮独立需求质检"
---

# SpecSet Snapshot · M1-G1C-4

> 本快照冻结 M1 需求候选的评审与回滚输入，不复制 Spec 正文。状态为 `DRAFT`，仅用于 G1 评审；G1 仍为 `NOT_EVALUATED`。本快照替代 `SNAPSHOT-M1-G1C-3`：成员已按第二轮独立需求质检（`RUN-M1-QA-20261124-PROBE-R2` 84 分、`RUN-M1-QA-20261124-INGEST-R2` 76 分，均为 `BLOCKED`）的 findings 加固，并纳入本地默认管理员口径修订；业务结论沿用项目方 2026-11-24 的 18 项答复与 `CONFIRM-M1-19～21` 三项裁决。

## 成员文件

<!-- snapshot:files -->
| Document ID | 类型 | 相对路径 | 版本 | SHA256 | 状态 |
|---|---|---|---|---|---|
| CTX-PROJECT | CONTEXT | 项目公共信息/project.md | 0.1.1 | 557afb80a1b033c46eb99934dd02e34bb803f00143dc2398edd55f3b5b2ae261 | CURRENT |
| API-PDA-MONITOR | UNIT | 业务单元/本地原生监控底座/spec.md | 0.1.1 | cda1e7532b5f392be6cf32bf95d877a7fd561f4aa0a1d2a783139e4ba4d63fce | CURRENT |
| PDA-PROBE | UNIT | 业务单元/证据采集Agent/spec.md | 0.2.2 | a22e0259bf5b5147c9d12ff307f15761ba2c2e73bfaa33313770fb5e617b5f73 | DRAFT |
| PDA-INGEST | UNIT | 业务单元/证据接入服务/spec.md | 0.2.2 | 8421e5f9b7dad493797279555dc9920b0750e815737b0d8d4f108837b83dbadd | DRAFT |

## 冻结检查

| 检查项 | 结果 | Evidence |
|---|---|---|
| 路径均在 Spec 根目录内且不存在越界符号链接 | PASS | 四份成员均为 `交付输出/` 下普通文件 |
| 文件版本、状态和 SHA256 与 Manifest 一致 | PASS | 提交 `1ee9c9adc70642c38c9d552cf64a5c688ffa13ac` 中的成员字节，与本次 Manifest 行一致 |
| Root Hash 按相对路径升序重新计算一致 | PASS | `442b3a3fb41ade20a589ee3ea12634c67b2900e494b1e1f0e5f9787e9033f868` |
| Unit/Shared 依赖可解析且无未批准循环 | PASS | `PDA-PROBE` 依赖 `API-PDA-MONITOR`（SOFT），`PDA-INGEST` 依赖 `PDA-PROBE`（HARD），无环 |
| 需求确定性校验已执行 | PASS | 两份均为 `STRUCTURE_PASS`，BLOCKER 0、MAJOR 0（`RUN-M1-QA-20261124-PROBE-4`、`RUN-M1-QA-20261124-INGEST-4`） |
| 用户已确认本次评审范围 | PASS | 项目方 2026-11-24 确认 G1 就绪意向（`EVD-M1-G1-CONFIRM`），并对鉴权口径、本地合成范围、租户模型作出书面裁决（`CONFIRM-M1-19～21`） |
| Source Revision 可重现全部成员正文 | PASS | `git show 1ee9c9ad…:<相对路径>` 逐字节一致 |

## 与上一候选的差异

| 项 | SNAPSHOT-M1-G1C-3 | SNAPSHOT-M1-G1C-4 |
|---|---|---|
| CTX-PROJECT | 0.1.0 | 0.1.1（Horizon 本地管理员口径、环境凭据引用） |
| API-PDA-MONITOR | 0.1.0 | 0.1.1（`CHG-PDA-M0-ADMIN`） |
| PDA-PROBE | 0.2.1 | 0.2.2（`CHG-M1-PROBE-QA3`） |
| PDA-INGEST | 0.2.1 | 0.2.2（`CHG-M1-INGEST-QA3`） |
| Root Hash | `1c5852ee…` | `442b3a3f…` |
| Root 变更原因 | — | 两份 Unit 按第二轮独立质检 findings 加固；上下文与 M0 基线同步本地默认管理员口径，成员哈希变化 |

## 效力边界

| 项 | 状态 |
|---|---|
| G1 需求就绪 | `NOT_EVALUATED`：待第三轮独立需求质检结论 |
| 真实苍穹版本/补丁/部署拓扑 | `NOT_RUN`：未取得，按 `EVD-M1-G1-RISK-ACCEPT` 结转 G2 |
| 接入端租户隔离 | 单租户假设（`CONFIRM-M1-21`），G2 复核 |
| 认证方式与凭据来源 | G2 设计输入（`CONFIRM-M1-19`），G2 设计评审前关闭 |
| 目标环境只读观察 | `NOT_RUN`：未授权 |
