# 金蝶云苍穹 7.0 性能诊断平台 · M0 本地监控

本工程用 Docker 运行 SkyWalking 原生监控底座，验证 JDK 17 模拟业务的跨服务链路、JDBC 耗时及慢请求线程采样。不包含苍穹应用，不接入服务器或真实数据库。

## 组件与数据流

| 组件 | 版本与用途 |
| --- | --- |
| SkyWalking Java Agent | 9.8.0，采集 Tomcat、HTTP Client 和 PostgreSQL JDBC Span |
| SkyWalking OAP | 11.1.0，接收并查询链路、指标和原生 Profiling |
| BanyanDB | 0.11.2，保存观测数据 |
| Horizon | 1.1.0，查看服务指标、拓扑与链路 |
| 模拟业务 | 两个 JDK 17/Tomcat 服务和一个临时 PostgreSQL 数据库 |

[Compose 编排](compose.yaml)和[模拟镜像](tests/m0-fixture/Dockerfile)均固定基础镜像版本及摘要。外部请求先进入 `pda-m0-webservice` 的 `/orders/audit`，再用 HTTP 调用 `pda-m0-mservice`，最后执行参数化的 `SELECT 1 FROM pg_sleep(?)`。`delayMs` 只用于制造合成耗时（0–12,000 毫秒），不代表数据库锁等待。服务间 HTTP 模拟 RPC 跳转，不等同于苍穹实际 RPC。

## 本地启动

准备已启动的本地 Docker（使用 Unix socket）、Docker Compose v2、Node.js 24.7 或更新版本，以及 Python 3.10 或更新版本。在工程根目录执行：

```bash
node deploy/local.mjs
```

脚本构建模拟镜像并运行 JUnit，随后等待六个容器健康。首次启动需要下载镜像和 Maven 依赖。每个 Docker 环境只运行一套 `pda-m0`；端口 `18080`、`18081`、`12800` 必须空闲。

- [Horizon](http://127.0.0.1:18081)：默认管理员 `admin`，口令 `admin`，仅绑定本机回环地址。可用 `PDA_M0_ADMIN_USER`、`PDA_M0_ADMIN_PASSWORD` 覆盖；默认口令只用于本地调试，不得用于共享或对外环境。
- [模拟审核](http://127.0.0.1:18080/orders/audit?delayMs=1237)：成功时在响应头返回 `X-Trace-Id`。
- [OAP 健康接口](http://127.0.0.1:12800/healthcheck)：HTTP 200 表示查询服务健康，不代表业务链路已完整上报。

在 Horizon 打开 **Trace inspect → Trace ID**，填写刚获得的 ID 后点 **Run query**。展开结果可查看两个模拟服务、HTTP 调用和 JDBC Span。

## 配置台与 AI 助手

Horizon 1.1.0 的「AI 助手」面板没有内置设置页，模型提供方与 API 密钥只能通过环境变量配置。本工程自带本机配置台：

```bash
node deploy/console.mjs
```

打开 [配置台](http://127.0.0.1:18082)，用 Horizon 管理员账号登录（默认 `admin` / `admin`），在「AI 助手」菜单填写模型提供方、模型名称、接口地址与 API 密钥后保存。配置写入 `.m0/ai.env`（权限 0600，已被 Git 忽略），保存时自动重建 Horizon 容器，约 10–60 秒生效；「运行状态」菜单可查看各容器健康状况。

- 模型提供方支持 OpenAI 兼容接口（OpenAI、DeepSeek、通义等，填写 `baseUrl`）与 Amazon Bedrock（填写区域）。
- API 密钥保存后不再回显，表单留空表示沿用已保存的密钥。
- 配置台只绑定 `127.0.0.1`，写入操作必须使用 Horizon 管理员账号；密钥不写入日志，也不进入 Git。
- 重新执行 `node deploy/local.mjs` 会保留已保存的 AI 配置。

## 可重复验收

```bash
python3 tests/m0_smoke.py
```

验证非法输入、同一 Trace 的 `CROSS_PROCESS` 引用及本段 JDBC 父子关系，检查 SQL 以占位符保存且没有绑定参数标签。脚本打印 Trace ID 和 JDBC 耗时。

```bash
python3 tests/m0_profile.py
```

创建一分钟、最多采样两个慢请求的原生 Profiling 任务。等待 Agent 确认任务后发起慢审核，并按该次请求的 Trace ID 核验 `AuditServlet` 堆栈。

可选的浏览器验收使用 Chrome 和 Playwright 1.59.1。若已有 Playwright，可直接使用本机安装路径；否则只在项目的忽略目录安装：

```bash
npm install --prefix .m0/browser-test --no-save playwright@1.59.1
```

```bash
NODE_PATH="$PWD/.m0/browser-test/node_modules" node tests/m0_horizon.cjs "$TRACE_ID"
```

将 `TRACE_ID` 设为最近一次冒烟打印的 ID。浏览器脚本检查匿名查询和错误口令被拒绝，随后以默认管理员 `admin` 登录并查找同一条链路。

以下验收会临时停止**本地** OAP，并重建两个模拟服务。不要与其他验收并行执行：

```bash
python3 tests/m0_resilience.py
```

验证 OAP 断链时业务正常、恢复后新 Trace 可查，以及不加载 Agent 时业务正常且不再返回 Trace ID。脚本尝试恢复原配置；若进程被强制杀死，重新执行 `node deploy/local.mjs` 可恢复本地栈。两种模式分别预热 30 次后测量 100 次串行请求的延迟 P50、P95。该测量包含 HTTP、JDBC 与 Docker 转发开销，不是生产容量或性能预算验证。实测数据见[本地验收记录](docs/m0-validation.md)。

停止服务（保留 BanyanDB 观测卷）：

```bash
docker compose stop
```

## 使用边界

宿主机端口仅绑定回环地址；PostgreSQL 只接入内部测试网络并使用临时数据。OAP 直连查询端口无登录校验，Horizon 禁用 MCP，模拟库仅为隔离测试使用 `trust` 认证。不要将这套配置暴露到共享或生产网络，也不要输入真实业务数据。JDBC 绑定参数不采集；原生 Profiling 可能附带请求参数，因此只允许使用合成请求。

真实苍穹 7.0 上的 Agent 启动、类加载、RPC/JDBC 兼容性、业务延迟及回退均未验证。当前不含 JFR 事前留痕、苍穹语义插件、确定性 RCA 或 AI 诊断。
