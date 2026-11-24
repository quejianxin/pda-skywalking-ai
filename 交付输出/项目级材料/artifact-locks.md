---
documentVersion: "3.0"
specSetId: "SPECSET-PDA-COSMIC7"
specSetVersion: "0.1.0"
manifestHash: "6fc4db1dcc528930688ecb92e9525ac33b865fb5e7c78e4e549e2d25231d3cd9"
snapshotId: "SNAPSHOT-M1-G1C-2"
snapshotRootHash: "04335bfa3a5c6d167bcd0823e0fb15e133017f59cbe9eb1314b8b19e6a2fb63d"
updatedAt: "2026-11-24"
---

# SpecSet 文档写入锁

> 仅 Orchestrator 可写。锁定单个 Document/分区，不锁整个 SpecSet；Snapshot 提交阶段另取提交锁。

| 锁ID | Document/Unit ID | 分区/写入范围 | Plan Hash | 并行组 | Agent ID | 工作区 | 基础版本 | 基础文档哈希 | 基础Snapshot | 责任组件 | Run ID | 获取时间 | 心跳时间 | 租约到期 | 释放时间 | 状态 |
|---|---|---|---|---|---|---|---|---|---|---:|---|---|---|---|---|---|---|---|---|
| `LOCK-M0-G0-SNAPSHOT` | `SNAPSHOT-M0-G0-1` | Snapshot 提交（Manifest、Snapshot、State、Registry、Locks） | N/A：无派生计划 | 1 | 总控（单任务顺序执行） | 工程根 | 0.1.0 | fdb5914aa9fa877640d1ba21797feac600971f0c1539ea5149e66884e365ce7b | N/A | 总控 | `RUN-M0-G0-20261124` | 2026-11-24T06:10:45Z | 2026-11-24T06:10:45Z | 2026-11-24T07:10:45Z | 2026-11-24T06:10:45Z | RELEASED |
| `LOCK-M1-G1C-SNAPSHOT` | `SNAPSHOT-M1-G1C-1` | Snapshot 提交（Manifest、Snapshot、State、Registry、Locks） | N/A：无派生计划 | 1 | 总控（单任务顺序执行） | 工程根 | 0.1.0 | 7e38c65d6f1bd469d66047621828deedbb6532b3655fe6a41a6d93f9ab329b3b | `SNAPSHOT-M0-G0-1` | 总控 | `RUN-M1-REQ-20261124` | 2026-11-24T06:46:26Z | 2026-11-24T06:46:26Z | 2026-11-24T07:46:26Z | 2026-11-24T06:46:26Z | RELEASED |
| `LOCK-M1-G1C-2-SNAPSHOT` | `SNAPSHOT-M1-G1C-2` | Snapshot 提交（Manifest、Snapshot、State、Registry、Locks） | N/A：无派生计划 | 1 | 总控（单任务顺序执行） | 工程根 | 0.2.0 | 7283d9b04d3cd055f06b6079b610c9145a2012a8d9d24ec32303980ce042b91c | `SNAPSHOT-M1-G1C-1` | 总控 | `RUN-M1-CONFIRM-20261124` | 2026-11-24T07:47:26Z | 2026-11-24T07:47:26Z | 2026-11-24T08:47:26Z | 2026-11-24T07:48:40Z | RELEASED |
