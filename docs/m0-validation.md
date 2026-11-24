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

### 默认管理员变更复验（2026-11-24）

本地 Horizon 默认账号由查看员 `pda-local` 改为管理员 `admin`、默认口令 `admin`，删除私有口令文件；`PDA_M0_ADMIN_USER`、`PDA_M0_ADMIN_PASSWORD` 可覆盖。重新执行 `node deploy/local.mjs` 后复验：

| 验收项 | 结果 | 观察到的证据 |
| --- | --- | --- |
| 账号注入 | PASS | Horizon 容器环境变量含 `admin`、角色 `admin` |
| 登录与鉴权 | PASS | `POST /api/auth/login` 以 admin/admin 返回 200；错误口令返回 401；匿名 `POST /api/explore/query` 返回 401；`/api/auth/me` 返回 `roles: ["admin"]`、`verbs: ["*"]` |
| 浏览器查询 | PASS | Playwright 以 admin/admin 登录后可展开同一 Trace `1d34e9ad9adf496eb1a1a158020bdf74.39.17955100997970003` 的两段调用 |

默认口令只用于本机回环调试，不得用于共享、UAT 或生产环境。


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
