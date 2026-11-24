# M0 本地验收记录

日期：2026-11-24。环境：ARM64 Docker Desktop、JDK 17/Tomcat 容器、PostgreSQL 临时测试库。所有请求和数据均为合成样本。

| 验收项 | 结果 | 观察到的证据 |
| --- | --- | --- |
| 构建与健康 | PASS | Maven 构建和 8 个 JUnit 用例通过；六个容器健康 |
| 请求边界 | PASS | 非法、超出 12 秒、重复的 `delayMs` 均返回 400 |
| 跨服务 Trace | PASS | OAP 对同一 Trace 查到 Tomcat 入口、HTTP Client 出口、`CROSS_PROCESS` 引用、下游入口及 JDBC 子 Span |
| SQL 参数 | PASS | 1,237 ms 合成慢请求的 JDBC Span 为 1,252 ms；语句为 `SELECT 1 FROM pg_sleep(?)`，未出现绑定参数标签 |
| 原生 Profiling | PASS | Agent 收到任务，对同一慢请求查询到已采样分段和 `pda.m0.AuditServlet.doGet` 堆栈；该帧有 49 个样本 |
| Horizon 权限与查询 | PASS | 匿名查询、错误口令均返回 401；Chrome 使用 `viewer` 登录并展开同一 Trace 的两段调用 |
| 本地 OAP 断链 | PASS | OAP 停止期间 8 次审核均成功，最大 19.75 ms；OAP 恢复后新 Trace 可查 |
| 本地探针回退 | PASS | 关闭 Agent 后业务成功且响应无 Trace ID；恢复后再次查到跨服务和 JDBC Trace |
| 本地隔离 | PASS | 启动和回退命令拒绝远程 Docker 端点；三个发布端口均绑定 `127.0.0.1`，数据库无宿主机端口 |

链路冒烟 Trace ID：`ee0ad3b679354fba9089e11b9591d900.46.17954911541720001`。浏览器查询证据：`a87d0ef1f3b84ba5a2cc657739f49fb6.41.17954908146610001`。探针恢复后 Trace ID：`c3a474f22482439089dd2fed7690f4e6.40.17954912395930001`。原生 Profiling Trace ID：`c3a474f22482439089dd2fed7690f4e6.47.17954912843770027`。ID 只在该本地观测卷与保留周期内有效。

## AI 设置入口（2026-11-24 追加）

在独立项目与端口上以本分支构建的镜像连接同一套本机 OAP 11.1.0，使用合成账号与虚构密钥验证管理页。真实模型供应商未接入。

| 验收项 | 结果 | 观察到的证据 |
| --- | --- | --- |
| 管理入口 | PASS | 管理员侧栏出现 **Admin → AI assistant**；保存后显示 Enabled 与 Ready |
| 输入校验 | PASS | 含查询参数的地址返回 400 且不落盘；仅获批准端点可保存 |
| 密钥处理 | PASS | 读写接口均不返回密钥，保存后输入框为空；卷内 `/data/ai-settings.json` 权限 `0600` |
| 即时生效 | PASS | 保存后 `/api/ai/config` 返回 `ready: true`，无需重启容器 |
| 权限边界 | PASS | `viewer` 只读且写入返回 403；`operator` 无菜单且读取返回 403 |
| 持久化 | PASS | 重建容器后模型、地址与密钥状态保持；显式删除密钥后 `ready: false` |
| 助手界面 | PASS | `/ai` 页面显示新建会话与保存历史开关 |
| 真实链路 | PASS | 经本机 OAP 查到合成 Trace `7901bcc153f6430aaf38b52f3be999d6.41.17955200940510259` 的两段调用 |

### Anthropic 提供方与中文界面（2026-11-24 追加）

镜像固定为 Horizon 提交 `59a515519220d854a1ca1f6bec1961040c1b7758`（新增 `anthropic` 提供方、`source` 三态与中文文案）。完整脚本在端口 28081 的隔离容器上复跑：管理菜单、输入校验、保存且不回显、热生效、助手界面、只读与未授权权限、经本机 OAP 渲染同一合成链路、配置台登录与退登全部 PASS；容器重启后配置保留、显式删除密钥立即生效。本次链路 Trace ID 为 `6e69a81ce80344928c7368d3cdcf4496.43.17955227293300013`。

| 验收项 | 结果 | 观察到的证据 |
| --- | --- | --- |
| 中文界面 | PASS | 设置文件不存在时页面显示“尚未保存”，不再误报“已在当前页面保存”；提供方下拉包含 `anthropic` |
| Anthropic 留空地址 | PASS | 选择 `anthropic`、模型 `claude-sonnet-4-5`、地址留空保存返回 200，`baseUrl` 为空且 `ready: true` |
| DeepSeek 端点放行 | PASS | 在批准名单含 `https://api.deepseek.com` 的隔离容器中，保存 `openai-compatible` + `deepseek-chat` + 该地址返回 200，`source` 由 `unset` 变为 `settings-file` |
| 未批准端点 | PASS | 名单外的地址仍返回 400，页面显示部署方批准提示 |

`NOT_RUN`：真实模型供应商的连通性、回答质量、计费与限流；多实例共享设置文件；生产 TLS 与反向代理。

排查记录：多套验收栈并行时，BanyanDB 曾返回 `RESOURCE_EXHAUSTED: query memory pool exhausted`，导致新 Trace 查询为空而旧 Trace 可查；停止克隆验收栈与旧验收栈后，同一新 Trace 查询恢复为 1 条。这是本机资源压力，不是代码缺陷，但说明本机并行栈数量会影响查询可用性。

## 请求延迟对照

每种模式在各自启动后预热 30 次，以 100 次串行 `delayMs=0` 请求测量宿主侧端到端延迟。Agent 加载时采样率为 100%，不触发慢请求 Profiling。

| 模式 | P50 | P95 |
| --- | ---: | ---: |
| 未加载 Agent | 3.21 ms | 4.56 ms |
| 加载 Agent | 5.31 ms | 9.12 ms |

这是一次 Docker 本地对照。数据包括 HTTP、JDBC 和 Docker 转发成本，不是 Agent 独立开销，也不能用来判定生产性能达标。CPU、内存、吞吐和并发压力测试未执行。

## 未执行

- `NOT_RUN`：真实苍穹 7.0 服务器部署、启动及类加载验证、真实 RPC/JDBC、业务性能及回退。
- `NOT_RUN`：规格矩阵 T07 的限额丢弃计数、T16 的真实敏感数据场景。本地只验证断链期间的业务行为、新 Trace 恢复和合成 SQL 不采集绑定参数，不声称断链期间零丢失。
- `NOT_RUN`：M1–M4 对应的事前证据、关系图、RCA、AI 和生产治理验收。
