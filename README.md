# 金蝶云苍穹 7.0 性能诊断平台 · 本地监控与诊断

本工程用 Docker 运行 SkyWalking 原生监控底座，验证 JDK 17 模拟业务的跨服务链路、JDBC 耗时及慢请求线程采样。工程包含 M1 采集 Agent（`src/probe-extension`，SkyWalking 插件，随模拟业务镜像加载）、M1 证据接入服务（`src/ingest-service`，端口 18083）与 M2-M4 诊断服务（`src/diagnosis-service`，端口 18084）。**日常入口是 Horizon**：链路瀑布、日志、拓扑、告警和服务指标都走 SkyWalking 原生能力；诊断服务只在 Trace 详情里补充 OAP 协议没有的跨 Span 推断（规则判定、SQL 聚合、锁等待、异步时段、线程归因）。诊断服务自带的 13 页管理台保留为调试与运维入口。不包含苍穹应用，不接入服务器或真实数据库。

完整的克隆、启动、验证、升级、备份与排障流程见[本地部署与运维手册](docs/m0-runbook.md)。

## 组件与数据流

| 组件 | 版本与用途 |
| --- | --- |
| SkyWalking Java Agent | 9.8.0，采集 Tomcat、HTTP Client 和 PostgreSQL JDBC Span |
| SkyWalking OAP | 11.1.0，接收并查询链路、指标和原生 Profiling |
| BanyanDB | 0.11.2，保存观测数据 |
| Horizon | 固定提交的 Horizon fork，主要入口：服务指标、拓扑、链路、日志与 Trace 诊断 |
| 采集 Agent（PDA-PROBE） | SkyWalking 插件，采集业务语义、SQL 模板与耗时证据，上报证据接入服务 |
| 证据接入服务 | Spring Boot，校验、幂等接收与查询证据批次（端口 18083） |
| 诊断服务 | Spring Boot，只读 OAP 的关系图、确定性规则诊断、异步分析与治理内核（端口 18084） |
| 模拟业务 | 两个 JDK 17/Tomcat 服务和一个临时 PostgreSQL 数据库 |

[Compose 编排](compose.yaml)和[模拟镜像](tests/m0-fixture/Dockerfile)均固定基础镜像版本及摘要。外部请求先进入 `pda-m0-webservice` 的 `/orders/audit`，再用 HTTP 调用 `pda-m0-mservice`，最后执行参数化的 `SELECT 1 FROM pg_sleep(?)`。`delayMs` 只用于制造合成耗时（0–12,000 毫秒），不代表数据库锁等待。服务间 HTTP 模拟 RPC 跳转，不等同于苍穹实际 RPC。

## 本地启动

需要本机 Docker（Unix socket）、支持 `up --wait` 的 Docker Compose 和 Node.js 24.7 或更新版本。启动器等待九个容器健康；每个 Docker 环境只运行一套 `pda-m0`。端口 `12800`、`18080`、`18081`、`18083`、`18084` 必须空闲。验收脚本另需 Python 3.10 或更新版本。

**方式一：已有下载的镜像归档。** 在与镜像同版本的工程目录执行，不联网拉取或构建镜像：

```bash
node deploy/local.mjs --images "$HOME/Downloads/pda-m0-images"
```

**方式二：从 Git 拉取并构建。** 克隆 `baseline/m0` 分支后，在工程目录先构建 Horizon，再构建其余本地镜像并启动：

```bash
node deploy/horizon-source.mjs
```

```bash
node deploy/local.mjs
```

克隆命令、七个镜像的归档导出方式和排障步骤见[部署手册](docs/m0-runbook.md#2-部署选择一种方式)。

- [Horizon](http://127.0.0.1:18081)：默认管理员 `admin`，口令 `admin`，仅绑定本机回环地址。可用 `PDA_M0_ADMIN_USER`、`PDA_M0_ADMIN_PASSWORD` 覆盖；默认口令只用于本地调试，不得用于共享或对外环境。
- [日志检索](http://127.0.0.1:18081/logs)：先[批准 Elasticsearch 地址](docs/m0-runbook.md#42-elasticsearch-日志检索)，再在 **管理 → Log sources** 配置数据源；未配置时页面说明没有可选数据源。指标、Trace、告警和拓扑仍由 OAP 提供。
- [模拟审核](http://127.0.0.1:18080/orders/audit?delayMs=1237)：成功时在响应头返回 `X-Trace-Id`。
- [OAP 健康接口](http://127.0.0.1:12800/healthcheck)：HTTP 200 表示查询服务健康，不代表业务链路已完整上报。
- [诊断管理台](http://127.0.0.1:18084/)：诊断服务的调试与运维入口（总览、关系图、灰度、采集策略、数据接入、模型路由、工具、评测、告警、审计、系统管理与证据校验）；日常诊断在 Horizon 内完成。

在 Horizon 打开 **Trace inspect → Trace ID**，填写刚获得的 ID 后点 **Run query**。展开结果可查看两个模拟服务、HTTP 调用和 JDBC Span。Trace 详情右上角的 **Diagnosis** 调用诊断服务，展开同一 Trace 的规则判定、SQL 模板聚合、锁等待、异步分段与线程归因；服务未部署时按钮不显示，不可达时面板如实报错并可重试。

## AI 助手设置

本工程使用的 Horizon 镜像自带设置页。用管理员账号登录 [Horizon](http://127.0.0.1:18081)，打开 **管理 → AI 助手**（英文界面为 **Admin → AI assistant**），选择提供方、填写模型与接口地址（Bedrock 填区域）和 API 密钥后保存：

- 保存立即生效，无需重建容器；配置写入 `pda-m0_horizon-data` 卷中的 `/data/ai-settings.json`（权限 `0600`）。
- 密钥保存后不再回显；目标未变时留空表示沿用，勾选“保存时删除已存密钥”才会清除。
- 接口地址和 Bedrock 区域必须落在部署方批准的名单内：启动时设置 `PDA_M0_AI_ALLOWED_BASE_URLS`、`PDA_M0_AI_ALLOWED_BEDROCK_REGIONS`。本机演示栈默认只放行 `https://api.deepseek.com`；设 `PDA_M0_AI_ALLOWED_BASE_URLS=none` 可清空名单（页面只读）。填写的是 API 基础地址（OpenAI 兼容端点），不是 `platform.deepseek.com` 这类控制台页面；保存成功与否以服务端校验为准，被拒时页面会列出已批准地址。
- 仪表板模板默认使用 `live` 模式：layer / overview / alert / 3D 模板由 OAP 的 `/ui-management/templates` 读写并随观测卷持久化。需要改用内置模板时设 `PDA_M0_TEMPLATES_MODE=readonly`。
- 旧 `.m0/ai.env` 中的密钥不会被自动迁移；需要时在设置页重新填写一次。

配置台仍可用，但只查看容器状态，不再保存密钥：

```bash
node deploy/console.mjs
```

打开 [配置台](http://127.0.0.1:18082)，用 Horizon 管理员账号登录。

## 诊断服务

诊断服务只读 OAP 与证据接入，不保存业务数据。**诊断以 SkyWalking 为主**：入口/耗时瀑布、日志、拓扑和告警看 Horizon 原生页面；只有 OAP 协议做不了的跨 Span 推断才由诊断服务补充。

- Horizon Trace 详情里的 **Diagnosis** 面板：代码瀑布、SQL 模板聚合、入口/数据库/推断计数；OAP 无数据时明确提示该 Trace 不在诊断服务记录内。
- 确定性规则诊断（慢 SQL、慢 RPC、CPU self time、连接池等待、重复 SQL）、锁等待（T04）、异步时段（T05）与线程关联（T15）。
- 异步诊断任务（`QUEUED/RUNNING/SUCCEEDED/FAILED`）、critical 告警、人工反馈；模型不可用时仍产出规则报告。
- 治理：RBAC、审计、按租户配额与熔断、密钥引用、配置审批、灰度发布与冻结运行。

Horizon 通过 `HORIZON_DIAG_URL`（compose 默认 `http://diagnosis:8080`）读取诊断服务，令牌 `HORIZON_DIAG_TOKEN` 只在服务端使用；只有持有 `diagnosis:read` 的角色（内置 `operator`、`admin`）能看到并调用面板。需要完整管理页与治理操作时仍可打开 [诊断管理台](http://127.0.0.1:18084/)。默认启动未配置 `PDA_DIAG_TOKENS` 与模型端点：鉴权为 `disabled`（本机开发模式），模型调查跳过；接入真实模型前须配置令牌、端点与配额。完整接口、页面与配置变量见[运维手册](docs/m0-runbook.md)第 13–17 节。

## 可重复验收

```bash
python3 tests/m0_smoke.py
```

```bash
python3 tests/m1_ingest_smoke.py
```

M0 冒烟验证非法输入、同一 Trace 的 `CROSS_PROCESS` 引用及本段 JDBC 父子关系，检查 SQL 以占位符保存且没有绑定参数标签。脚本打印 Trace ID 和 JDBC 耗时。证据接入冒烟使用 `.m0/ingest.env` 中的令牌验证健康检查、鉴权、对象上传校验、批次幂等、查询、审计与统计。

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

验证 OAP 断链时业务正常、恢复后新 Trace 可查，以及不加载 Agent 时业务正常且不再返回 Trace ID。脚本尝试恢复原配置；若进程被强制杀死，检查[遗留锁](docs/m0-runbook.md#8-停止重启与升级)后按原部署方式恢复。两种模式分别预热 30 次后测量 100 次串行请求的延迟 P50、P95。该测量包含 HTTP、JDBC 与 Docker 转发开销，不是生产容量或性能预算验证。实测数据见[本地验收记录](docs/m0-validation.md)。

停止服务（保留 BanyanDB 观测卷）：

```bash
node deploy/local.mjs stop
```

## 使用边界

宿主机端口仅绑定回环地址；PostgreSQL 只接入内部测试网络并使用临时数据。OAP 直连查询端口无登录校验，Horizon 禁用 MCP，模拟库仅为隔离测试使用 `trust` 认证。不要将这套配置暴露到共享或生产网络，也不要输入真实业务数据。JDBC 绑定参数不采集；原生 Profiling 可能附带请求参数，因此只允许使用合成请求。

真实苍穹 7.0 上的 Agent 启动、类加载、RPC/JDBC 兼容性、业务延迟及回退均未验证；真实模型供应商的连通性、回答质量与计费也未验证。确定性 RCA、锁等待/异步时段识别、治理与 13 页管理台已在本地合成链路上跑通，但不替代真实苍穹环境的 `NOT_RUN` 验收。
