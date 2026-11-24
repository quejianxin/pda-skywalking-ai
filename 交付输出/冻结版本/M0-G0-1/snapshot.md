---
schemaVersion: "5.0"
specSetId: "SPECSET-PDA-COSMIC7"
specSetVersion: "0.1.0"
snapshotId: "SNAPSHOT-M0-G0-1"
parentSnapshotId: "N/A"
status: "CURRENT"
purpose: "G0_BASELINE"
rootHash: "fdb5914aa9fa877640d1ba21797feac600971f0c1539ea5149e66884e365ce7b"
historyMode: "git"
sourceRevision: "da888de8e0654eadc763e7c82446240d5953ef61"
changeScope: "首次冻结：本地 M0 现状；纳入 CTX-PROJECT v0.1.0 与 API-PDA-MONITOR v0.1.0；真实苍穹及 M1–M4 未纳入"
rollbackTargetSnapshotId: "N/A"
createdAt: "2026-11-24T06:10:45Z"
sealedAt: "2026-11-24T06:10:45Z"
confirmedBy: "项目方（2026-11-24 回复：确认 M0 基线）"
---

# SpecSet Snapshot · M0-G0-1

> 本快照冻结本地 M0 现状评审与回滚输入，不复制 Spec 正文。G0 范围仅限本地合成验证；真实苍穹环境未纳入。

## 成员文件

<!-- snapshot:files -->
| Document ID | 类型 | 相对路径 | 版本 | SHA256 | 状态 |
|---|---|---|---|---|---|
| CTX-PROJECT | CONTEXT | 项目公共信息/project.md | 0.1.0 | 232eab937ed44d29897039076beab6f400956e8a4d6c40b13eb8dffa8f8caee7 | CURRENT |
| API-PDA-MONITOR | UNIT | 业务单元/本地原生监控底座/spec.md | 0.1.0 | 6b87637f6a93f3c53bcd0ce7a3c8cafba9eedce35350f313b261139b6065c648 | CURRENT |

## 冻结检查

| 检查项 | 结果 | Evidence |
|---|---|---|
| 路径均在 Spec 根目录内且不存在越界符号链接 | PASS | 两份成员均为 `交付输出/` 下普通文件 |
| 文件版本、状态和 SHA256 与 Manifest 一致 | PASS | 提交 `da888de8e0654eadc763e7c82446240d5953ef61` 中的成员字节 |
| Root Hash 按相对路径升序重新计算一致 | PASS | `fdb5914aa9fa877640d1ba21797feac600971f0c1539ea5149e66884e365ce7b` |
| Unit/Shared 依赖可解析且无未批准循环 | PASS | 本快照无 Shared 成员、无依赖行 |
| 用户已确认本次 Baseline/Target 范围 | PASS | `EVD-M0-G0-CONFIRM`：2026-11-24 用户回复“确认 M0 基线” |
| Source Revision 可重现全部成员正文 | PASS | `git show da888de8…:<相对路径>` 逐字节一致 |
| 回滚目标、回滚组和 HARD 依赖影响已核对 | PASS | 回滚组 `M0-LOCAL`；无 HARD 依赖；仅文档冻结 |

## 回滚锚点

<!-- snapshot:rollback -->
| 回滚目标Snapshot | 适用Unit/回滚组 | 代码/制品引用 | 平台对象/配置引用 | 数据恢复方式 | Contract兼容 | 必需验证 | 结论 |
|---|---|---|---|---|---|---|---|
| N/A | `API-PDA-MONITOR` / `M0-LOCAL` | 代码锚点标签 `m0-local-v0.1.0`（`a58d1b95c4fb5a1fafc021ea2063912d911f0cbe`） | 无平台对象；本地 Compose 配置见该代码锚点 | 文档按本快照 `sourceRevision` 重取；本地观测卷与临时库不属本快照 | 不适用：本版无对外契约变更 | 不适用：仅文档冻结，无实现与数据变更 | 无实现回滚需求 |
