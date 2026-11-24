# 金蝶云苍穹 7.0 性能诊断平台 · M0 本地监控

本工程用 Docker 运行 SkyWalking 原生监控底座，验证 JDK 17 模拟业务的跨服务链路、JDBC 耗时及慢请求线程采样。不包含苍穹应用，不接入服务器或真实数据库。

## 组件与数据流

| 组件 | 版本与用途 |
| --- | --- |
| SkyWalking Java Agent | 9.8.0，采集 Tomcat、HTTP Client 和 PostgreSQL JDBC Span |
| SkyWalking OAP | 11.1.0，接收并查询链路、指标和原生 Profiling |
| BanyanDB | 0.11.2，保存观测数据 |
| Horizon | 本分支构建的 PDA Horizon UI，查看服务指标、拓扑、链路，并在管理页配置 AI 助手 |
| 模拟业务 | 两个 JDK 17/Tomcat 服务和一个临时 PostgreSQL 数据库 |

[Compose 编排](compose.yaml)和[模拟镜像](tests/m0-fixture/Dockerfile)均固定基础镜像版本及摘要。外部请求先进入 `pda-m0-webservice` 的 `/orders/audit`，再用 HTTP 调用 `pda-m0-mservice`，最后执行参数化的 `SELECT 1 FROM pg_sleep(?)`。`delayMs` 只用于制造合成耗时（0–12,000 毫秒），不代表数据库锁等待。服务间 HTTP 模拟 RPC 跳转，不等同于苍穹实际 RPC。

## 准备

需要已启动的本地 Docker（Unix socket）、Docker Compose v2、Node.js 24.7 或更新版本、Git，以及 Python 3.10 或更新版本（仅验收脚本使用）。

Horizon 来自独立仓库，先构建镜像：

```bash
node deploy/horizon-source.mjs
```

该脚本把公开仓库克隆到 `.m0/horizon-source` 并构建 `pda-horizon-ui:local`，默认跟随带 AI 设置页的 `feature/pda-ai-settings` 分支；生产或复现时用 `PDA_HORIZON_REF=<提交号>` 固定版本（已验证提交 `59a515519220d854a1ca1f6bec1961040c1b7758`），脚本会打印实际提交号。也可以手动完成同样的步骤：

```bash
git clone https://github.com/quejianxin/skywalking-horizon-ui.git .m0/horizon-source
git -C .m0/horizon-source checkout 59a515519220d854a1ca1f6bec1961040c1b7758
docker build -t pda-horizon-ui:local .m0/horizon-source
```

## 本地启动

首次启动必须提供独立管理员口令（至少 12 个字符），本地只保存 Argon2id 哈希：

```bash
PDA_M0_ADMIN_PASSWORD='<至少 12 个字符的独立口令>' node deploy/local.mjs
```

如需在 AI 管理页保存模型地址，同时提供部署方批准的完整端点；Bedrock 还需批准区域：

```bash
PDA_M0_ADMIN_PASSWORD='<口令>' \
PDA_M0_AI_ALLOWED_BASE_URLS='https://models.example.com/v1' \
PDA_M0_AI_ALLOWED_BEDROCK_REGIONS='us-east-1,us-west-2' \
node deploy/local.mjs
```

脚本构建模拟镜像并等待所有容器健康。首次启动需要下载镜像和 Maven 依赖。每个 Docker 环境只运行一套 `pda-m0`；端口 `18080`、`18081`、`12800` 必须空闲。需要并行运行另一套时，设置 `PDA_M0_PROJECT`、`PDA_M0_HORIZON_PORT`、`PDA_M0_WEB_PORT`、`PDA_M0_OAP_PORT`。

- [Horizon](http://127.0.0.1:18081)：账号 `admin`（可用 `PDA_M0_ADMIN_USER` 改名）。登录后 **Admin → AI assistant**（中文界面为 **管理 → AI 助手**）配置 AI 助手。
- [模拟审核](http://127.0.0.1:18080/orders/audit?delayMs=1237)：成功时在响应头返回 `X-Trace-Id`。
- [OAP 健康接口](http://127.0.0.1:12800/healthcheck)：HTTP 200 表示查询服务健康，不代表业务链路已完整上报。

在 Horizon 打开 **Trace inspect → Trace ID**，填写刚获得的 ID 后点 **Run query**。展开结果可查看两个模拟服务、HTTP 调用和 JDBC Span。

AI 助手默认关闭。管理页保存后立即生效；密钥不回显，也不会写入日志。提供方可选 `openai-compatible`（OpenAI、DeepSeek、本地模型或网关）、`bedrock` 和 `anthropic`；选择 `anthropic` 时基础地址留空即调用 Anthropic 官方端点。填写地址时必须落在 `PDA_M0_AI_ALLOWED_BASE_URLS` 内的完整端点（Bedrock 为获批区域），否则保存会被拒绝；该名单只在进程启动时读取，修改后需重启。详细约束见[部署运维手册](docs/m0-deployment.md)和 Horizon 的 AI 助手文档。

## 可重复验收

```bash
python3 tests/m0_smoke.py
```

验证非法输入、同一 Trace 的 `CROSS_PROCESS` 引用及本段 JDBC 父子关系，检查 SQL 以占位符保存且没有绑定参数标签。脚本打印 Trace ID 和 JDBC 耗时。

```bash
python3 tests/m0_profile.py
```

创建一分钟、最多采样两个慢请求的原生 Profiling 任务。等待 Agent 确认任务后发起慢审核，并按该次请求的 Trace ID 核验 `AuditServlet` 堆栈。

可选的浏览器验收使用 Chrome 和 Playwright：

```bash
npm install --prefix .m0/browser-test --no-save playwright
```

```bash
PDA_M0_ADMIN_PASSWORD='<口令>' NODE_PATH="$PWD/.m0/browser-test/node_modules" node tests/m0_horizon.cjs "$TRACE_ID"
```

将 `TRACE_ID` 设为最近一次冒烟打印的 ID。浏览器脚本检查匿名查询、错误口令被拒绝，随后以管理员身份查找同一条链路。

以下验收会临时停止**本地** OAP，并重建两个模拟服务。不要与其他验收并行执行：

```bash
python3 tests/m0_resilience.py
```

验证 OAP 断链时业务正常、恢复后新 Trace 可查，以及不加载 Agent 时业务正常且不再返回 Trace ID。脚本尝试恢复原配置；若进程被强制杀死，重新执行 `node deploy/local.mjs` 可恢复本地栈。两种模式分别预热 30 次后测量 100 次串行请求的延迟 P50、P95。该测量包含 HTTP、JDBC 与 Docker 转发开销，不是生产容量或性能预算验证。实测数据见[本地验收记录](docs/m0-validation.md)。

停止服务（保留 BanyanDB 观测卷、Horizon 配置卷和本地管理员哈希）：

```bash
docker compose stop
```

## 使用边界

宿主机端口仅绑定回环地址；PostgreSQL 只接入内部测试网络并使用临时数据。OAP 直连查询端口无登录校验，Horizon 禁用 MCP，模拟库仅为隔离测试使用 `trust` 认证。不要将这套配置暴露到共享或生产网络，也不要输入真实业务数据。JDBC 绑定参数不采集；原生 Profiling 可能附带请求参数，因此只允许使用合成请求。

AI 设置文件包含明文密钥，只支持单个 Horizon 实例，不支持多实例共享。真实模型供应商的出站连通性和真实苍穹 7.0 上的 Agent 启动、类加载、RPC/JDBC 兼容性、业务延迟及回退均未验证。当前不含 JFR 事前留痕、苍穹语义插件、确定性 RCA。
