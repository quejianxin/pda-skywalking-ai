---
schemaVersion: "5.0"
specSetId: "SPECSET-PDA-COSMIC7"
specSetVersion: "0.1.0"
snapshotId: "SNAPSHOT-M1-G1C-2"
parentSnapshotId: "SNAPSHOT-M1-G1C-1"
status: "DRAFT"
purpose: "G1_REVIEW"
rootHash: "04335bfa3a5c6d167bcd0823e0fb15e133017f59cbe9eb1314b8b19e6a2fb63d"
historyMode: "git"
sourceRevision: "370ddbec50c7675b18ca84d70f2ecd6a25b0ffd6"
changeScope: "M1 需求候选评审输入（替代 SNAPSHOT-M1-G1C-1）：纳入 CTX-PROJECT v0.1.0、M0 基线 API-PDA-MONITOR v0.1.0、按项目方 18 项确认清单回填后的 PDA-PROBE v0.2.0 与 PDA-INGEST v0.2.0；不含设计、任务与实现"
rollbackTargetSnapshotId: "SNAPSHOT-M0-G0-1"
createdAt: "2026-11-24T07:44:33Z"
sealedAt: "2026-11-24T07:44:33Z"
confirmedBy: "项目方已答复 18 项确认清单（2026-11-24）；G1 结论待确认"
---

# SpecSet Snapshot · M1-G1C-2

> 本快照冻结 M1 需求候选的评审与回滚输入，不复制 Spec 正文。状态为 `DRAFT`，仅用于 G1 评审；G1 仍为 `NOT_EVALUATED`。本快照替代 `SNAPSHOT-M1-G1C-1`，后者成员未变而需求候选已按项目方确认回填，不再作为评审输入。

## 成员文件

<!-- snapshot:files -->
| Document ID | 类型 | 相对路径 | 版本 | SHA256 | 状态 |
|---|---|---|---|---|---|
| CTX-PROJECT | CONTEXT | 项目公共信息/project.md | 0.1.0 | 232eab937ed44d29897039076beab6f400956e8a4d6c40b13eb8dffa8f8caee7 | CURRENT |
| API-PDA-MONITOR | UNIT | 业务单元/本地原生监控底座/spec.md | 0.1.0 | 6b87637f6a93f3c53bcd0ce7a3c8cafba9eedce35350f313b261139b6065c648 | CURRENT |
| PDA-PROBE | UNIT | 业务单元/证据采集Agent/spec.md | 0.2.0 | 80cad30033088b9275b3e8074c6d5b2e2cb2595507b0f1c866f0dfc28699e2c6 | DRAFT |
| PDA-INGEST | UNIT | 业务单元/证据接入服务/spec.md | 0.2.0 | 45fa36c6789a6e018e5a1da29b41202c53f1fdda10ddb32e1a459ee848c5cdf8 | DRAFT |

## 冻结检查

| 检查项 | 结果 | Evidence |
|---|---|---|
| 路径均在 Spec 根目录内且不存在越界符号链接 | PASS | 四份成员均为 `交付输出/` 下普通文件 |
| 文件版本、状态和 SHA256 与 Manifest 一致 | PASS | 提交 `370ddbec50c7675b18ca84d70f2ecd6a25b0ffd6` 中的成员字节 |
| Root Hash 按相对路径升序重新计算一致 | PASS | `04335bfa3a5c6d167bcd0823e0fb15e133017f59cbe9eb1314b8b19e6a2fb63d` |
| Unit/Shared 依赖可解析且无未批准循环 | PASS | `PDA-PROBE` 依赖 `API-PDA-MONITOR`（SOFT），`PDA-INGEST` 依赖 `PDA-PROBE`（HARD），无环 |
| 需求确定性校验已执行 | PASS | 两份质检均为 `STRUCTURE_PASS`，BLOCKER 0、MAJOR 0（`RUN-M1-QA-20261124-PROBE-2`、`RUN-M1-QA-20261124-INGEST-2`） |
| 用户已确认本次评审范围 | NOT_RUN | 项目方已答复 18 项确认清单；G1 评审结论与交付范围确认待完成；确认项见 `项目级材料/M1业务确认清单.md` 与回复记录 |
| Source Revision 可重现全部成员正文 | PASS | `git show 370ddbec…:<相对路径>` 逐字节一致 |
