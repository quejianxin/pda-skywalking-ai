---
schemaVersion: "5.0"
specSetId: "SPECSET-PDA-COSMIC7"
specSetVersion: "0.1.0"
snapshotId: "SNAPSHOT-M1-G1C-3"
parentSnapshotId: "SNAPSHOT-M1-G1C-2"
status: "DRAFT"
purpose: "G1_REVIEW"
rootHash: "1c5852ee0dc4a338e6eaacfa64e970b59b018cec099a2e2388b2e7e23efb251f"
historyMode: "git"
sourceRevision: "f65af3fd2c3cf14428d255520de90d10e7a5b0cb"
changeScope: "M1 需求候选评审输入（替代 SNAPSHOT-M1-G1C-2）：纳入 CTX-PROJECT v0.1.0、M0 基线 API-PDA-MONITOR v0.1.0、按首轮独立需求质检 findings 加固后的 PDA-PROBE v0.2.1 与 PDA-INGEST v0.2.1；不含设计、任务与实现"
rollbackTargetSnapshotId: "SNAPSHOT-M1-G1C-2"
createdAt: "2026-11-24T08:33:04Z"
sealedAt: "2026-11-24T08:33:04Z"
confirmedBy: "项目方 2026-11-24 确认 G1 就绪意向；候选已按首轮独立需求质检加固，G1 结论待第二轮独立质检复检"
---

# SpecSet Snapshot · M1-G1C-3

> 本快照冻结 M1 需求候选的评审与回滚输入，不复制 Spec 正文。状态为 `DRAFT`，仅用于 G1 评审；G1 仍为 `NOT_EVALUATED`。本快照替代 `SNAPSHOT-M1-G1C-2`：成员内容已按首轮独立需求质检（`RUN-M1-QA2-PROBE-20261124` 68 分、`RUN-M1-QA2-INGEST-20261124` 65 分，均为 `BLOCKED`）的 findings 加固，业务确认结论沿用项目方 2026-11-24 的 18 项答复。

## 成员文件

<!-- snapshot:files -->
| Document ID | 类型 | 相对路径 | 版本 | SHA256 | 状态 |
|---|---|---|---|---|---|
| CTX-PROJECT | CONTEXT | 项目公共信息/project.md | 0.1.0 | 232eab937ed44d29897039076beab6f400956e8a4d6c40b13eb8dffa8f8caee7 | CURRENT |
| API-PDA-MONITOR | UNIT | 业务单元/本地原生监控底座/spec.md | 0.1.0 | 6b87637f6a93f3c53bcd0ce7a3c8cafba9eedce35350f313b261139b6065c648 | CURRENT |
| PDA-PROBE | UNIT | 业务单元/证据采集Agent/spec.md | 0.2.1 | 4e34a495aa6a0052262677a36b16842c2f8ff1da13af25733783d83b2a7f160f | DRAFT |
| PDA-INGEST | UNIT | 业务单元/证据接入服务/spec.md | 0.2.1 | 119e44b165f53f9269ffd0dc25880309982ccdef88d88a82e908c9a796809d2b | DRAFT |

## 冻结检查

| 检查项 | 结果 | Evidence |
|---|---|---|
| 路径均在 Spec 根目录内且不存在越界符号链接 | PASS | 四份成员均为 `交付输出/` 下普通文件 |
| 文件版本、状态和 SHA256 与 Manifest 一致 | PASS | 提交 `f65af3fd2c3cf14428d255520de90d10e7a5b0cb` 中的成员字节，与本次 Manifest 0.2.1 行一致 |
| Root Hash 按相对路径升序重新计算一致 | PASS | `1c5852ee0dc4a338e6eaacfa64e970b59b018cec099a2e2388b2e7e23efb251f` |
| Unit/Shared 依赖可解析且无未批准循环 | PASS | `PDA-PROBE` 依赖 `API-PDA-MONITOR`（SOFT），`PDA-INGEST` 依赖 `PDA-PROBE`（HARD），无环 |
| 需求确定性校验已执行 | PASS | 两份均为 `STRUCTURE_PASS`，BLOCKER 0、MAJOR 0（`RUN-M1-QA-20261124-PROBE-3`、`RUN-M1-QA-20261124-INGEST-3`） |
| 用户已确认本次评审范围 | PASS | 项目方 2026-11-24 确认 G1 就绪（`EVD-M1-G1-CONFIRM`），范围与 18 项答复一致；加固未改变已确认的业务结论 |
| Source Revision 可重现全部成员正文 | PASS | `git show f65af3fd…:<相对路径>` 逐字节一致 |

## 与上一候选的差异

| 项 | SNAPSHOT-M1-G1C-2 | SNAPSHOT-M1-G1C-3 |
|---|---|---|
| PDA-PROBE | 0.2.0 | 0.2.1（`CHG-M1-PROBE-QA2`） |
| PDA-INGEST | 0.2.0 | 0.2.1（`CHG-M1-INGEST-QA2`） |
| Root Hash | `04335bfa…` | `1c5852ee…` |
| Root 变更原因 | — | 两份 Unit 需求候选按首轮独立质检 findings 加固，成员哈希变化 |

## 效力边界

| 项 | 状态 |
|---|---|
| G1 需求就绪 | `NOT_EVALUATED`：待第二轮独立需求质检结论 |
| 真实苍穹版本/补丁/部署拓扑 | `NOT_RUN`：未取得 |
| 接入端部署位置与租户隔离 | `TO_CONFIRM`：进入 G2 前由项目方确认 |
| 认证方式与凭据来源 | `TO_CONFIRM`：`Q-PROBE-04`、`Q-INGEST-03` |
| 目标环境只读观察 | `NOT_RUN`：未授权 |
