---
schemaVersion: "5.0"
specSetId: "SPECSET-PDA-COSMIC7"
specSetVersion: "0.1.0"
snapshotId: "SNAPSHOT-M1-G1C-1"
parentSnapshotId: "SNAPSHOT-M0-G0-1"
status: "DRAFT"
purpose: "G1_REVIEW"
rootHash: "7283d9b04d3cd055f06b6079b610c9145a2012a8d9d24ec32303980ce042b91c"
historyMode: "git"
sourceRevision: "50a06d00118ada079145b9bdaf55495378d6c912"
changeScope: "M1 需求候选评审输入：纳入 CTX-PROJECT v0.1.0、M0 基线 API-PDA-MONITOR v0.1.0、新增 PDA-PROBE v0.1.0 与 PDA-INGEST v0.1.0 两份需求候选；不含设计、任务与实现"
rollbackTargetSnapshotId: "SNAPSHOT-M0-G0-1"
createdAt: "2026-11-24T06:46:26Z"
sealedAt: "2026-11-24T06:46:26Z"
confirmedBy: "未确认（G1 候选，待项目方确认需求与确认清单）"
---

# SpecSet Snapshot · M1-G1C-1

> 本快照冻结 M1 需求候选的评审与回滚输入，不复制 Spec 正文。状态为 `DRAFT`，仅用于 G1 评审；G1 仍为 `NOT_EVALUATED`，未取得项目方对需求的确认。

## 成员文件

<!-- snapshot:files -->
| Document ID | 类型 | 相对路径 | 版本 | SHA256 | 状态 |
|---|---|---|---|---|---|
| CTX-PROJECT | CONTEXT | 项目公共信息/project.md | 0.1.0 | 232eab937ed44d29897039076beab6f400956e8a4d6c40b13eb8dffa8f8caee7 | CURRENT |
| API-PDA-MONITOR | UNIT | 业务单元/本地原生监控底座/spec.md | 0.1.0 | 6b87637f6a93f3c53bcd0ce7a3c8cafba9eedce35350f313b261139b6065c648 | CURRENT |
| PDA-PROBE | UNIT | 业务单元/证据采集Agent/spec.md | 0.1.0 | 1f649107a1c2c59bb575d079ba7a0e63069c08709414f8ee95818494daf719a7 | DRAFT |
| PDA-INGEST | UNIT | 业务单元/证据接入服务/spec.md | 0.1.0 | 2e849f89a6efabd5d6726e775b254534fa8e618954d59c3968edc5286ca44104 | DRAFT |

## 冻结检查

| 检查项 | 结果 | Evidence |
|---|---|---|
| 路径均在 Spec 根目录内且不存在越界符号链接 | PASS | 四份成员均为 `交付输出/` 下普通文件 |
| 文件版本、状态和 SHA256 与 Manifest 一致 | PASS | 提交 `50a06d00118ada079145b9bdaf55495378d6c912` 中的成员字节 |
| Root Hash 按相对路径升序重新计算一致 | PASS | `7283d9b04d3cd055f06b6079b610c9145a2012a8d9d24ec32303980ce042b91c` |
| Unit/Shared 依赖可解析且无未批准循环 | PASS | `PDA-PROBE` 依赖 `API-PDA-MONITOR`（SOFT），`PDA-INGEST` 依赖 `PDA-PROBE`（HARD），无环 |
| 需求确定性校验已执行 | PASS | 两份质检报告均为 `BLOCKED`，仅余未确认类 BLOCKER，MAJOR 为 0 |
| 用户已确认本次评审范围 | NOT_RUN | G1 候选，待项目方确认；确认项见 `项目级材料/M1业务确认清单.md` |
| Source Revision 可重现全部成员正文 | PASS | `git show 50a06d00…:<相对路径>` 逐字节一致 |
