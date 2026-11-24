---
documentVersion: "3.3"
specSetId: "SPECSET-PDA-COSMIC7"
specSetVersion: "0.1.0"
manifestHash: "6b88ba8a076f0037b2df325536291a1c390a6f9c227a8ca59a065c4a48ce3561"
snapshotId: "SNAPSHOT-M1-G1C-6"
snapshotRootHash: "09e0515d4ad307ab5f92e855317eb2977093758fdb5a7e9694ec8a3eabf5d8ef"
updatedAt: "2026-11-24"
---

# SpecSet 文档写入锁

> 仅 Orchestrator 可写。锁定单个 Document/分区，不锁整个 SpecSet；Snapshot 提交阶段另取提交锁。

| 锁ID | Document/Unit ID | 分区/写入范围 | Plan Hash | 并行组 | Agent ID | 工作区 | 基础版本 | 基础文档哈希 | 基础Snapshot | 责任组件 | Run ID | 获取时间 | 心跳时间 | 租约到期 | 释放时间 | 状态 |
|---|---|---|---|---|---|---|---|---|---|---:|---|---|---|---|---|---|---|---|---|
| `LOCK-M0-G0-SNAPSHOT` | `SNAPSHOT-M0-G0-1` | Snapshot 提交（Manifest、Snapshot、State、Registry、Locks） | N/A：无派生计划 | 1 | 总控（单任务顺序执行） | 工程根 | 0.1.0 | fdb5914aa9fa877640d1ba21797feac600971f0c1539ea5149e66884e365ce7b | N/A | 总控 | `RUN-M0-G0-20261124` | 2026-11-24T06:10:45Z | 2026-11-24T06:10:45Z | 2026-11-24T07:10:45Z | 2026-11-24T06:10:45Z | RELEASED |
| `LOCK-M1-G1C-SNAPSHOT` | `SNAPSHOT-M1-G1C-1` | Snapshot 提交（Manifest、Snapshot、State、Registry、Locks） | N/A：无派生计划 | 1 | 总控（单任务顺序执行） | 工程根 | 0.1.0 | 7e38c65d6f1bd469d66047621828deedbb6532b3655fe6a41a6d93f9ab329b3b | `SNAPSHOT-M0-G0-1` | 总控 | `RUN-M1-REQ-20261124` | 2026-11-24T06:46:26Z | 2026-11-24T06:46:26Z | 2026-11-24T07:46:26Z | 2026-11-24T06:46:26Z | RELEASED |
| `LOCK-M1-G1C-2-SNAPSHOT` | `SNAPSHOT-M1-G1C-2` | Snapshot 提交（Manifest、Snapshot、State、Registry、Locks） | N/A：无派生计划 | 1 | 总控（单任务顺序执行） | 工程根 | 0.2.0 | 7283d9b04d3cd055f06b6079b610c9145a2012a8d9d24ec32303980ce042b91c | `SNAPSHOT-M1-G1C-1` | 总控 | `RUN-M1-CONFIRM-20261124` | 2026-11-24T07:47:26Z | 2026-11-24T07:47:26Z | 2026-11-24T08:47:26Z | 2026-11-24T07:48:40Z | RELEASED |
| `LOCK-M1-G1C-3-SNAPSHOT` | `SNAPSHOT-M1-G1C-3` | Snapshot 提交（Manifest、Snapshot、State、Registry、Locks） | N/A：无派生计划 | 1 | 总控（单任务顺序执行） | 工程根 | 0.2.1 | 04335bfa3a5c6d167bcd0823e0fb15e133017f59cbe9eb1314b8b19e6a2fb63d | `SNAPSHOT-M1-G1C-2` | 总控 | `RUN-M1-QA2-REWORK-20261124` | 2026-11-24T08:30:00Z | 2026-11-24T08:30:00Z | 2026-11-24T09:30:00Z | 2026-11-24T08:36:00Z | RELEASED |
| `LOCK-M1-G1C-4-SNAPSHOT` | `SNAPSHOT-M1-G1C-4` | Snapshot 提交（Manifest、Snapshot、State、Registry、Locks） | N/A：无派生计划 | 1 | 总控（单任务顺序执行） | 工程根 | 0.2.2 | 1c5852ee0dc4a338e6eaacfa64e970b59b018cec099a2e2388b2e7e23efb251f | `SNAPSHOT-M1-G1C-3` | 总控 | `RUN-M1-QA3-REWORK-20261124` | 2026-11-24T08:52:00Z | 2026-11-24T08:52:00Z | 2026-11-24T09:52:00Z | 2026-11-24T08:55:00Z | RELEASED |
| `LOCK-M1-G1C-5-SNAPSHOT` | `SNAPSHOT-M1-G1C-5` | Snapshot 提交（Manifest、Snapshot、State、Registry、Locks） | N/A：无派生计划 | 1 | 总控（单任务顺序执行） | 工程根 | 0.2.3 | 4f1ebdfcba9c120dd42497a5e1a88bdba60f208fdc0c8f9501dc043b12e8882e | `SNAPSHOT-M1-G1C-4` | 总控 | `RUN-M1-QA4-REWORK-20261124` | 2026-11-24T09:40:00Z | 2026-11-24T09:40:00Z | 2026-11-24T10:40:00Z | 2026-11-24T09:42:00Z | RELEASED |
| `LOCK-M1-G1C-6-SNAPSHOT` | `SNAPSHOT-M1-G1C-6` | Snapshot 提交（Manifest、Snapshot、State、Registry、Locks） | N/A：无派生计划 | 1 | 总控（单任务顺序执行） | 工程根 | 0.2.4 | eb465193fefe35e3b519190ecfa4dc3f4aef153bffa249ff799959ca258d2c8e | `SNAPSHOT-M1-G1C-5` | 总控 | `RUN-M1-QA5-REWORK-20261124` | 2026-11-24T11:00:00Z | 2026-11-24T11:00:00Z | 2026-11-24T12:00:00Z | 2026-11-24T11:02:00Z | RELEASED |
