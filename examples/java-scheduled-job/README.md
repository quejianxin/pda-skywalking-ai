# Java 定时任务日志样例

使用 JDK 8 的 `ScheduledExecutorService` 串行执行合成任务，输出正常、慢、失败三种日志。样例不依赖 Maven、Docker、SkyWalking Agent 或外部服务，不生成 Trace 或 Span。

## 编译与运行

在仓库根目录执行：

```sh
sample_dir="$(mktemp -d)" &&
  javac -encoding UTF-8 -d "$sample_dir" examples/java-scheduled-job/ScheduledJobSample.java &&
  java -cp "$sample_dir" ScheduledJobSample 6 500 > "$sample_dir/scheduled-job.jsonl" &&
  printf '日志路径：%s/scheduled-job.jsonl\n' "$sample_dir"
```

去掉重定向可直接在终端查看日志。两个位置参数依次为执行次数和间隔毫秒，默认 `6` 和 `500`，均须为正整数；`--help` 显示用法。第一轮立即执行，此后从上一轮结束起计时，不重叠。达到次数自动退出，也可对前台任务按 `Ctrl+C`，或向 Java 进程发送 `SIGTERM`。收到停止信号后不再启动等待中的执行，最多等待 2 秒让正在运行的任务收尾；超时退出可能留下缺失或不完整的末条日志。验证结束后可删除该临时目录。

每次执行输出一条 `STARTED` 和一条结果日志，使用相同的 `executionId`。结果以 `NORMAL`（`INFO`）、`SLOW`（`WARN`，模拟等待约 1.2 秒）、`FAILED`（`ERROR`，模拟超时）的顺序循环。模拟失败不终止后续执行。默认完成 6 次，共 12 行 JSON。

## Elasticsearch 检索与诊断

1. 用已有采集器将每行 JSON 解析成独立文档，写入测试索引（例如 `scheduled-job-sample-*`，不要写入生产索引）。将 `@timestamp` 映射为 `date`，`service`、`job`、`executionId`、`event`、`level` 映射为 `keyword`，`message` 映射为 `text`，`durationMs` 映射为 `long`。开始记录的 `durationMs` 为 `null`；结果记录的耗时用单调时钟测量，不含调度间隔。
2. 按[本地运维手册](../../docs/m0-runbook.md#原生日志与-elasticsearch)接入该测试索引，在 Horizon 的 **日志** 页切换到 Elasticsearch，时间范围覆盖运行时刻，时间字段为 `@timestamp`，内容字段包含 `message`。
3. 执行下列查询。要核对一次执行的起点和结果，在设置了 `keyword` 映射后，用实际一行中的值查询 `executionId:"该行的实际执行ID"`。

| 验证项 | Horizon 查询 |
| --- | --- |
| 样例的全部记录 | `service:"java-scheduled-job-sample" AND job:"inventory-reconcile-demo"` |
| 正常完成 | `service:"java-scheduled-job-sample" AND event:NORMAL` |
| 慢执行 | `service:"java-scheduled-job-sample" AND event:SLOW` |
| 模拟超时 | `service:"java-scheduled-job-sample" AND level:ERROR AND message:/timeout/` |

所有记录均标记 `synthetic: true`。可从错误日志行发起纯日志诊断，检查日志时间、级别和超时文案是否与原行一致；这些日志不能证明生产服务发生超时或发生真实业务失败。`executionId` 只关联同一次样例执行的日志，不是 Trace ID，不要加入数据源的 Trace ID 字段列表。
