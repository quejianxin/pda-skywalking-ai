# 本地部署与运维手册（M0 监控 + 证据接入）

本手册覆盖从 Git 克隆到启动、验证、升级、备份和故障处理的完整流程，面向本机隔离环境的运维人员。整套栈包含两个功能：

1. **M0 本地监控**：SkyWalking Agent + OAP + BanyanDB + Horizon，验证模拟业务的跨服务链路、JDBC 耗时与慢请求线程采样，并提供 AI 助手配置管理页。
2. **证据接入服务（PDA-INGEST）**：接收 JFR 证据包与证据事件，提供事件查询、对象下载审计与接入计数。

真实苍穹 7.0 应用、真实模型供应商和多实例部署不在本手册范围，相关项均为 `NOT_RUN`。

## 1. 前置条件

- 本地 Docker，且当前 context 指向本机 Unix socket；脚本会拒绝远程或共享 Docker。
- Docker Compose v2 和 Git。
- Node.js 24.7 或更新版本（启动脚本依赖 `crypto.argon2Sync`）。
- Python 3.10 或更新版本（用于验收脚本）。
- 端口 `18080`、`18081`、`18082`（配置台）、`18083`（证据接入）、`18084`（诊断服务）、`12800`（OAP）空闲。并行运行第二套时须改用其他项目名，但端口固定为上述值，不能与第一套并行。

```bash
docker version
docker compose version
node --version
python3 --version
```

## 2. 获取代码并构建镜像

### 2.1 克隆主仓库

```bash
git clone https://github.com/quejianxin/pda-skywalking-ai.git pda-m0
```

```bash
cd pda-m0 && git checkout baseline/m0
```

### 2.2 构建 Horizon 镜像

Horizon 来自公开 fork，需要先构建本地镜像：

```bash
node deploy/horizon-source.mjs
```

脚本行为：

- 把 `https://github.com/quejianxin/skywalking-horizon-ui.git` 克隆到 `.m0/horizon-source`（已检出且无未提交改动时只拉取更新）。
- 用 `PDA_HORIZON_REF`（默认 `feature/pda-ai-settings`）检出目标提交并构建镜像 `pda-horizon-ui:local`。
- 打印实际使用的提交号。

生产或复现必须固定 `PDA_HORIZON_REF` 为经过验证的完整提交号，而不是移动分支。当前已验证提交：

```
59a515519220d854a1ca1f6bec1961040c1b7758
```

```bash
PDA_HORIZON_REF=59a515519220d854a1ca1f6bec1961040c1b7758 node deploy/horizon-source.mjs
```

### 2.3 启动整套栈

首次启动提供管理员口令（至少 12 个字符；不提供时使用默认 `admin`，仅限本机调试）：

```bash
PDA_M0_ADMIN_PASSWORD='<独立口令>' node deploy/local.mjs
```

本机演示栈默认已放行 DeepSeek 官方 API 端点 `https://api.deepseek.com`，一般无需额外设置。需要改名单时在启动前提供部署方批准的出站目标；设 `PDA_M0_AI_ALLOWED_BASE_URLS=none` 可清空名单，此时 AI 管理页只读：

```bash
PDA_M0_ADMIN_PASSWORD='<独立口令>' \
PDA_M0_AI_ALLOWED_BASE_URLS='https://api.deepseek.com,https://models.example.com/v1' \
PDA_M0_AI_ALLOWED_BEDROCK_REGIONS='us-east-1,us-west-2' \
node deploy/local.mjs
```

名单写入 `.m0/horizon.env`，后续启动沿用；名单只在 Horizon 启动时读取。

脚本会：

1. 检查同名 Docker 项目是否已在其他目录运行；是则拒绝启动，不覆盖已有容器。
2. 生成或沿用管理员 Argon2id 哈希（写入 `.m0/horizon.env`，权限 `0600`）。
3. 首次启动时自动生成证据接入的上报令牌、查询令牌和数据库口令（写入 `.m0/ingest.env`，权限 `0600`），已有值保持不变。
4. 构建模拟业务镜像和证据接入镜像，执行 `docker compose up -d --build --wait`，等待全部容器健康。

首次运行需要网络和数分钟；此后重启可省略 `PDA_M0_ADMIN_PASSWORD`。

### 2.4 可覆盖的环境变量

| 变量 | 默认值 | 说明 |
| --- | --- | --- |
| `PDA_M0_PROJECT` | `pda-m0` | Compose 项目名，也决定数据卷前缀 |
| `PDA_M0_ADMIN_USER` | `admin` | Horizon 管理员账号；改名须同时提供新口令 |
| `PDA_M0_ADMIN_PASSWORD` | `admin` | 首次启动口令；仅限本机调试默认值 |
| `PDA_M0_AI_ALLOWED_BASE_URLS` | `https://api.deepseek.com` | 允许保存的模型端点（OpenAI 兼容地址或 Anthropic 网关），逗号分隔；设 `none` 清空 |
| `PDA_M0_AI_ALLOWED_BEDROCK_REGIONS` | 空 | 允许保存的 Bedrock 区域，逗号分隔 |
| `PDA_M0_TEMPLATES_MODE` | `live` | 仪表板模板来源：`live` 由 OAP 存储读写；`readonly` 只用内置模板 |
| `PDA_M0_DIAG_URL` | `http://diagnosis:8080` | Horizon 读取诊断服务的地址；留空则隐藏 Trace 详情里的诊断入口 |
| `PDA_M0_DIAG_TOKEN` | 空 | 诊断服务 Bearer 令牌，只在 Horizon 服务端使用；诊断服务启用鉴权（`PDA_DIAG_TOKENS`）时必填 |
| `PDA_HORIZON_REF` | `feature/pda-ai-settings` | 构建 Horizon 镜像的分支或提交 |
| `PDA_HORIZON_IMAGE` | `pda-horizon-ui:local` | Compose 使用的 Horizon 镜像 |

证据接入的令牌与数据库口令由脚本自动生成到 `.m0/ingest.env`，一般不需要手动设置；如需固定值，在启动前创建 `.m0/ingest.env` 写入 `PDA_INGEST_COLLECTOR_TOKEN`、`PDA_INGEST_OPS_TOKEN`、`PDA_INGEST_DB_PASSWORD` 即可。

## 3. 访问入口

| 入口 | 地址 | 说明 |
| --- | --- | --- |
| Horizon 控制台 | `http://127.0.0.1:18081` | 主要入口：服务指标、拓扑、Trace 查询与 Trace 诊断、AI 助手管理页 |
| 配置台 | `node deploy/console.mjs` 后 `http://127.0.0.1:18082` | 只读查看本机容器状态，不保存任何密钥 |
| 模拟业务 | `http://127.0.0.1:18080/orders/audit?delayMs=1237` | 响应头 `X-Trace-Id` 为链路 ID |
| OAP 健康检查 | `http://127.0.0.1:12800/healthcheck` | HTTP 200 表示查询服务健康 |
| 证据接入健康检查 | `http://127.0.0.1:18083/health` | HTTP 200 表示服务就绪 |
| 诊断服务 | `http://127.0.0.1:18084/diagnosis/health` | 诊断服务健康检查 |
| 诊断管理台 | `http://127.0.0.1:18084/` | 诊断服务的调试与运维台（13 页）；日常诊断在 Horizon 内完成 |

## 4. M0 监控功能使用

### 4.1 链路验证

生成一条链路：

```bash
curl -s -o /dev/null -D - "http://127.0.0.1:18080/orders/audit?delayMs=1237" | grep -i '^x-trace-id'
```

在 Horizon 打开 **Trace inspect → Trace ID**，填写该 ID 后点 **Run query**，应看到 `GET:/orders/audit` 与 `GET:/internal/audit` 两段调用及 JDBC Span。SQL 以 `SELECT 1 FROM pg_sleep(?)` 占位符保存，不采集绑定参数。

Trace 详情右上角的 **Diagnosis** 打开同一 Trace 的诊断结论：入口/数据库/推断计数、规则判定（critical/warning）、SQL 模板聚合（含样本语句）、锁等待（已验证/未验证）、异步分段与线程归因。入口只在诊断服务已配置且当前角色持有 `diagnosis:read` 时显示；诊断服务不可达时面板给出错误并可重试。链路瀑布、日志、拓扑与告警仍由 Horizon 原生页面负责。

### 4.2 原生 Profiling

```bash
python3 tests/m0_profile.py
```

创建一分钟、最多采样两个慢请求的 Profiling 任务，按该次请求的 Trace ID 核验 `AuditServlet` 堆栈。

### 4.3 容错验证

以下验收会临时停止本地 OAP 并重建两个模拟服务，不要与其他验收并行执行：

```bash
python3 tests/m0_resilience.py
```

验证 OAP 断链时业务正常、恢复后新 Trace 可查，以及不加载 Agent 时业务不再返回 Trace ID。若进程被强制杀死，重新执行 `node deploy/local.mjs` 可恢复本地栈。

### 4.4 仪表板模板配置

Horizon 的 layer / overview / alert / 3D 模板默认使用 `live` 模式：启动时把内置模板播种到 OAP 的 `ui_template` 存储，之后以 OAP 存储为准。在 **管理 → 仪表板模板**（英文 **Admin → Dashboard templates**）编辑并推送后，刷新页面与重启容器仍然保留。

- 模板存储不可达（OAP 未就绪）时，配置界面按设计进入阻断态并显示连接横幅，不会用内置模板冒充已保存配置；OAP 恢复后自动可写。
- 需要完全使用内置模板、不调用存储时，设 `PDA_M0_TEMPLATES_MODE=readonly` 后重新执行 `node deploy/local.mjs`。
- 模板数据保存在 `pda-m0_observability` 卷（BanyanDB），随该卷备份与恢复。

## 5. AI 助手配置（管理页）

入口：Horizon → **管理 → AI 助手**（英文界面为 **Admin → AI assistant**）。页面需要 `ai-settings:read` 查看、`ai-settings:write` 修改；仅拥有其他管理权限不会自动获得这两项。

- 提供方支持 `openai-compatible`（OpenAI、DeepSeek、本地模型或网关）、`bedrock` 和 `anthropic`。选择 `anthropic` 时基础地址可留空，留空即调用 Anthropic 官方端点；填写地址则表示自建网关。
- 接口地址必须是无用户信息、查询参数和片段的 http(s) 完整端点，且必须已列入 `PDA_M0_AI_ALLOWED_BASE_URLS`；Bedrock 区域必须已列入 `PDA_M0_AI_ALLOWED_BEDROCK_REGIONS`。页面会直接列出已批准的地址；保存被拒时错误信息也会给出名单和下一步。名单为空（`none`）时可以查看页面但无法保存。
- 填写的是 API 基础地址，例如 DeepSeek 为 `https://api.deepseek.com`；`https://platform.deepseek.com` 是控制台页面，不是模型端点。模型标识按供应商实际值填写（如 `deepseek-chat`）。
- 本机演示栈默认放行 `https://api.deepseek.com`；名单只在该列表范围内生效，不会因页面填写而扩大。
- 名单只在 Horizon 进程启动时读取，修改后执行 `docker compose restart horizon` 或重新运行 `node deploy/local.mjs`。
- 保存立即生效，无需重启容器；设置写入 `pda-m0_horizon-data` 卷中的 `/data/ai-settings.json`（权限 `0600`）。
- 密钥保存后不再回显；目标未变时留空表示沿用，勾选“保存时删除已存密钥”才会清除。
- 设置文件损坏、权限过宽或字段不合法时 Horizon 拒绝启动，以免恢复旧密钥；此时不要删除卷，先从备份恢复合法文件，或确认放弃旧密钥后删除卷内 `/data/ai-settings.json` 再启动。

真实模型供应商的出站连通性和回答质量未验证（`NOT_RUN`）；未获批准的地址由服务端拒绝，页面隐藏或禁用控件只是体验层。

## 6. 证据接入服务使用

### 6.1 令牌与角色

令牌在 `.m0/ingest.env`（权限 `0600`），分两个角色：

| 令牌 | 角色 | 允许操作 |
| --- | --- | --- |
| `PDA_INGEST_COLLECTOR_TOKEN` | collector | 上传证据包、上报批次 |
| `PDA_INGEST_OPS_TOKEN` | ops | 查询事件、下载对象、查看审计与统计 |

鉴权使用 `Authorization: Bearer <token>`；缺失或未知令牌返回 401 `UNAUTHENTICATED`，角色不符返回 403 `FORBIDDEN`。

### 6.2 接口

| 方法 | 路径 | 角色 | 说明 |
| --- | --- | --- | --- |
| POST | `/evidence/batches` | collector | 接收证据批次；超过 30 秒未完成返回 202 + RECEIVED |
| GET | `/evidence` | ops | `view=EVENT`（默认）或 `view=DOWNLOAD_AUDIT`，支持游标分页 |
| PUT | `/evidence/objects/{objectKey}` | collector | 上传证据包，`objectKey` 整体 RFC 3986 编码为单个路径段，需 `checksum` 查询参数 |
| GET | `/evidence/objects/{objectKey}` | ops | 下载证据包并写入下载审计 |
| GET | `/evidence/stats` | ops | 接收批次、接收事件、失败事件、拒收批次、清理对象五项累计计数 |

错误响应统一为 `{"code": "...", "message": "中文说明", "details": {}}`。

上报示例（从 `.m0/ingest.env` 取令牌，objectKey 整体编码为单个路径段）：

```bash
COLLECTOR=$(grep '^PDA_INGEST_COLLECTOR_TOKEN=' .m0/ingest.env | cut -d= -f2-)
curl -s -X POST -H "Authorization: Bearer $COLLECTOR" -H 'Content-Type: application/json' \
  -d '{"batchId":"<uuid>","instanceId":"local-1","exportId":"e1","lostCount":0,"events":[]}' \
  http://127.0.0.1:18083/evidence/batches
```

### 6.3 行为约束

- 单批次体积上限 5 MB，单对象上限 200 MB（`PDA_INGEST_MAX_BATCH_BYTES` / `PDA_INGEST_MAX_OBJECT_BYTES` 可调）。
- 同 `batchId` 重发幂等，返回首次处理结果（默认等待 5 秒）。
- 批次处理超过 30 秒返回 202 且批次保持 `RECEIVED`；`RECEIVED` 超过 5 分钟未完成由滞留扫描置 `REJECTED`。
- 留存期默认 7 天：到期批次置 `EXPIRED`，删除不再被引用的证据包，并清理孤儿对象。
- 对象上传校验 SHA-256 校验和，不一致返回 400 `CHECKSUM_MISMATCH`。
- 证据事件引用的对象必须先上传，否则事件被拒收并计入统计。

### 6.4 服务端可调参数

均通过 `PDA_INGEST_*` 环境变量覆盖（见 [src/ingest-service/README.md](../src/ingest-service/README.md)），默认值为规格初值；令牌与数据库口令只从环境变量读取，不写日志、不落盘、不进代码。

## 7. 可重复验收

```bash
python3 tests/m0_smoke.py
```

```bash
python3 tests/m1_ingest_smoke.py
```

M0 冒烟验证非法输入、跨进程 `CROSS_PROCESS` 引用、JDBC 父子关系与占位符 SQL。证据接入冒烟覆盖健康检查、401/403、校验和校验、批次接收与幂等、EVENT 与 DOWNLOAD_AUDIT 查询、下载审计、统计与参数越界，令牌从 `.m0/ingest.env` 读取，不打印明文。

Java 单元测试（33 个用例，H2 内存库，不依赖外部 PostgreSQL）：

```bash
docker run --rm -v "$PWD/src/ingest-service:/w" -w /w -v ingest-m2:/root/.m2 \
  maven:3.9.12-eclipse-temurin-17 \
  mvn --batch-mode --no-transfer-progress verify
```

## 8. 停止、重启与升级

停止服务（保留所有数据卷）：

```bash
docker compose -p pda-m0 stop
```

恢复运行：

```bash
node deploy/local.mjs
```

升级 Horizon：

1. 选定并验证新的 Horizon 提交。
2. `PDA_HORIZON_REF=<提交> node deploy/horizon-source.mjs`。
3. `node deploy/local.mjs`。

升级证据接入服务：直接重新执行 `node deploy/local.mjs`，Compose 会重新构建 `pda-m1-ingest:local`。数据卷保留，令牌、AI 设置和管理员哈希不受升级影响。更换 Horizon 管理员：

```bash
PDA_M0_ADMIN_PASSWORD='<新口令>' node deploy/local.mjs
```

## 9. 数据卷与备份

| 卷 | 内容 | 是否含敏感信息 |
| --- | --- | --- |
| `pda-m0_observability` | BanyanDB 观测数据 | 合成业务数据 |
| `pda-m0_horizon-data` | AI 设置文件（含明文密钥） | 是 |
| `pda-m0_ingest-data` | 证据接入元数据 | 事件内容（合成样本） |
| `pda-m0_ingest-objects` | 证据包对象 | 证据包内容 |

备份 AI 设置：

```bash
docker run --rm -v pda-m0_horizon-data:/data -v "$PWD/.m0/backup:/backup" alpine cp /data/ai-settings.json /backup/
```

备份证据包：

```bash
docker run --rm -v pda-m0_ingest-objects:/data -v "$PWD/.m0/backup:/backup" alpine cp -r /data /backup/ingest-objects
```

AI 设置备份含明文密钥，须按凭据管理。丢失 `horizon-data` 后管理页从空配置开始，需重新填写密钥；丢失 `ingest-objects` 后对应事件仍可查但对象下载会失败，重新上传即可恢复引用。

## 10. 日志与排障

```bash
docker compose -p pda-m0 ps
docker compose -p pda-m0 logs --tail=200 horizon
docker compose -p pda-m0 logs --tail=200 oap
docker compose -p pda-m0 logs --tail=200 ingest
```

| 现象 | 处理 |
| --- | --- |
| AI 管理页可打开但保存提示地址未获批准 | 错误信息会列出已批准的地址：改用其中之一，或把完整 API 端点（不是控制台页面）加入 `PDA_M0_AI_ALLOWED_BASE_URLS` 后重启 Horizon；Bedrock 同理检查区域名单 |
| Horizon 启动失败并提示设置文件非法 | 不要删除卷，先从备份恢复合法文件；或确认放弃旧密钥后删除卷内 `/data/ai-settings.json` 再启动 |
| 证据接入 401 | 检查 `.m0/ingest.env` 中令牌与请求头是否一致；容器重建不会更换已有令牌 |
| 证据接入 `CHECKSUM_MISMATCH` | 重新计算文件 SHA-256，把十六进制值作为 `checksum` 查询参数 |
| 查询 Trace 为空且 OAP 日志出现 `RESOURCE_EXHAUSTED: query memory pool exhausted` | 多套 Docker 栈并行导致的内存压力：停掉不用的栈或重启 `pda-m0-banyandb-1`（保留卷） |
| 端口被占用 | 停止占用进程；本项目端口固定，不能通过变量改端口 |
| 容器一直不健康 | 首次启动需要下载镜像与 Maven 依赖，确认本机网络后重试；`docker compose logs` 会给出具体服务 |

## 11. 安全边界

- 所有宿主机端口只绑定 `127.0.0.1`；不要改绑到共享或生产网络。
- OAP 查询端口没有登录校验；Horizon 是唯一带用户认证的入口，且默认禁用 MCP。
- 证据接入使用 Bearer 令牌双角色鉴权；令牌自动生成并保存在 `.m0/ingest.env`（0600），按凭据管理，不要提交到仓库。
- 模拟数据库和证据元数据库使用临时数据，仅用于本机验收，不要接入真实数据。
- 管理页保存的模型地址受部署名单约束；不要用通配或短前缀放行整个域，按需列出完整端点。本机默认只放行 DeepSeek 官方 API 端点，可用 `PDA_M0_AI_ALLOWED_BASE_URLS=none` 清空。
- JDBC 绑定参数不采集；原生 Profiling 可能附带请求参数，因此只允许使用合成请求。

## 12. 验证边界（NOT_RUN）

以下事项未在本机验证，不要用本地合成结果代替验收：

- 真实苍穹 7.0 服务器部署、Agent 启动、类加载、RPC/JDBC 兼容性、业务延迟及回退。
- 真实模型供应商的连通性、回答质量、计费与限流（只验证了配置与保存链路）。
- 多实例部署与共享设置文件。
- 生产 TLS、反向代理与网络安全策略。
- 证据接入的真实采集侧（采集 Agent 尚未接入）；本阶段验证的是接入服务本身的接收、存储与查询。

本地已用合成链路验证（2026-11-25）：诊断服务 56 个单元测试通过；管理台 13 页无控制台错误；关系图、异步诊断任务、评测、审计、配额（含超额 429）与 RBAC（401/403、跨租户隔离）均在临时容器上跑通。这些结果不替代上述真实环境的 NOT_RUN 验收。

## 13. 诊断服务（M2 关系图）

只读 OAP 的 Trace 关系图查询服务（`src/diagnosis-service`），无本地存储；默认未配置 `PDA_DIAG_TOKENS` 时为鉴权关闭的本机开发模式，配置后按 Bearer 令牌执行 RBAC：

| 接口 | 说明 |
| --- | --- |
| `GET /diagnosis/health` | 存活探针 |
| `GET /diagnosis/traces/{traceId}/waterfall` | 代码瀑布树：节点类型（ENTRY/LOCAL/REMOTE/DATABASE/POOL_WAIT/LOCK_WAIT）、self time、关键路径标记、父子置信度 |
| `GET /diagnosis/traces/{traceId}/sql?samples=5` | 按 `db.statement` 聚合 SQL 模板，含次数/总耗时/抽样 |
| `GET /diagnosis/traces/{traceId}/summary` | 入口数、数据库 Span 数、推断挂载数、锁等待数、异步时段数 |
| `GET /diagnosis/traces/{traceId}/locks` | 锁等待识别（T04）：同时具备锁信号与数据库会话证据才 `verified=true` |
| `GET /diagnosis/traces/{traceId}/async` | 异步时段拆分（T05）：submit→enqueue、enqueue→dequeue、dequeue→end；仅出队证据才 `verified=true` |
| `GET /diagnosis/traces/{traceId}/threads` | 线程关联（T15）：按“服务实例 + 线程标识”分组；Pod 重启复用线程 ID 不合并 |

语义要点：OAP 不可用或无该 Trace 时返回 `traceMissing=true`，不虚构数据（T08）；同段内无显式父的 Span 按时间包含关系推断挂载（`confidence=inferred`），不虚构跨段父子（T06）；连接池等待（HikariCP 等组件）与 SQL 服务端执行分类区分（T03）；self time 按子节点区间并集扣减，关键路径沿每层时长最大子节点传递（T14）。

## 14. 诊断服务 M3 能力

在 M2 关系图之上叠加：

| 接口 | 说明 | 验收项 |
| --- | --- | --- |
| `GET /diagnosis/traces/{traceId}/rule-report` | 确定性规则诊断：慢 SQL（critical）、慢 RPC、CPU self time、连接池等待占比、重复 SQL；不依赖模型可用性 | T09 |
| `GET /diagnosis/evidence/{eventId}/check` | 证据校验：拒绝非法形态（>64 位/非十六进制）与不存在的事件 ID；命中返回 eventType/payloadRef/checksum | T10 |
| `GET /diagnosis/tools` / `POST /diagnosis/tools/invoke` | 只读工具网关：白名单工具（evidence.check/list、trace.waterfall/sql），显式必填参数，证据文本不参与工具路由 | T11 |
| `POST /diagnosis/analysis/runs` / `GET /diagnosis/analysis/runs` | 提交/列出异步诊断任务；状态 `QUEUED→RUNNING→SUCCEEDED/FAILED`，模型不可用时仍产出规则报告 | T09 |
| `GET /diagnosis/analysis/runs/{jobId}` | 任务详情：规则结论、异步时段、锁等待、受限模型调查说明 | T09 |
| `POST /diagnosis/analysis/runs/{jobId}/feedback` / `GET /diagnosis/analysis/feedback` | 人工反馈（`useful`/`not_useful` + 可选备注） | — |
| `GET /diagnosis/alerts` / `POST /diagnosis/alerts/{alertId}/ack` | critical 结论自动登记告警，可确认 | — |
| `GET /diagnosis/ingest/stats` / `GET /diagnosis/ingest/events?limit=50` | 证据接入计数与最近事件只读代理；令牌只在服务端使用，不返回浏览器 | — |

规则诊断的模型说明：本地验证以规则引擎为准（`modelAvailable=false`，`modelNote=规则诊断（模型未参与）`）；受限模型调查已实现（只送规则 ID/级别/标题与脱敏 SQL 模板，不送 finding 细节，运行创建时冻结 T17 路由），真实模型供应商链路未在本地验证（NOT_RUN）。异步任务、人工反馈与告警均按租户隔离，`admin` 可跨租户查看；跨租户访问按资源不存在处理。

## 15. 诊断服务 M4 治理能力

| 接口 | 说明 | 验收项 |
| --- | --- | --- |
| `POST /diagnosis/gov/runs` / `GET .../runs` / `GET .../runs/{runId}` | 诊断运行：创建即冻结当前路由/模型/采集策略版本；运行中切换路由不改冻结快照，新运行采用新路由 | T17 |
| `POST /diagnosis/gov/route` | 直接切换路由/模型（仅 `admin`；常规变更建议走配置审批） | T17 |
| `POST /diagnosis/gov/rollouts` / `GET .../rollouts` / `GET .../rollouts/{rolloutId}` / `confirm/{agentId}` / `failure/{agentId}` | 灰度发布：逐 Agent 确认；健康检查连续失败 2 次自动回滚（`ROLLED_BACK` + 回滚原因 + 逐 Agent 状态） | T12 |
| `GET /diagnosis/gov/build-info` | 构建 SHA 映射：CI 注入 `PDA_BUILD_SHA`/`PDA_BUILD_COMMIT` 后可对齐；未注入时明确标"未注入"不虚构 | T18 |
| `GET /diagnosis/gov/sql-sanitize/{traceId}` | SQL 脱敏样本验证：对 Trace 中 `db.statement` 的字面量（字符串/数字）替换为 `?` 占位符；绑定参数在采集 Agent 侧本就不上报 | T16 |
| `GET /diagnosis/gov/config` | 生效配置：路由、模型、采集策略、租户、环境、鉴权模式 |
| `GET/POST /diagnosis/gov/keys` | 密钥引用：只登记引用名、供应方与环境变量名，返回“是否已注入”，不读取/回显明文 |
| `GET/POST /diagnosis/gov/config-requests` / `POST .../{requestId}/approve\|reject` | 配置审批：`PENDING→APPROVED/REJECTED`；批准后仅影响后续新运行 |
| `GET /diagnosis/gov/audit?limit=100` | 审计环形缓冲：主体、角色、租户、环境、路径、状态码、耗时（仅 admin） |
| `GET /diagnosis/gov/quota` / `GET /diagnosis/gov/quota/all` | 本租户/全部租户每日运行与模型调用配额、熔断状态（全部租户仅 admin） |
| `POST /diagnosis/eval/run` | 内置 5 个黄金样本回归规则引擎（慢 SQL、连接池等待、重复 SQL、异步排队、锁等待） | — |

T16 的采集侧（M1）已实现：probe-extension 的 SQL 事件只上报 `sqlTemplate`（占位符语句），不采集绑定参数；本接口提供语句文本字面量的二次脱敏验证。真实生产数据的敏感参数验证标 `NOT_RUN`。

## 16. 诊断管理台（调试与运维入口）

日常诊断以 Horizon 为主：Trace 详情里的 **Diagnosis** 面板已经覆盖规则判定、SQL 聚合、锁等待、异步与线程。管理台用于完整治理操作、批量查询和排障，浏览器打开 `http://127.0.0.1:18084/`；页面由诊断服务自带静态资源提供，不依赖外网或 CDN。

- 左侧 13 页：总览、故障、关系图、Agent、采集策略、数据接入、Provider/模型/路由、Prompt/工作流/工具、知识库/评测、告警、审计、系统管理、证据校验。
- 顶栏“访问令牌”：启用鉴权时填写 Bearer 令牌，只存 `sessionStorage`，关闭标签页即清除；未启用鉴权可留空。
- 页面只调用同源 `/diagnosis/**`，不直接访问 OAP 或证据接入；证据接入令牌只驻留服务端。
- 常驻操作：故障页提交异步任务并查看规则结论/反馈；关系图页查询代码瀑布、SQL、锁等待、异步时段与线程；Agent 页创建灰度并逐 Agent 确认；路由页提交配置申请、批准/驳回与登记密钥引用；工具页调用只读工具；知识库页运行评测；告警页确认告警；审计与系统管理页查看审计、配额、配置与冻结运行。

## 17. 诊断服务配置变量

| 变量 | 默认值 | 说明 |
| --- | --- | --- |
| `PDA_DIAG_OAP_URL` | `http://oap:12800` | OAP GraphQL 地址（compose 网络内） |
| `PDA_DIAG_INGEST_URL` | `http://ingest:8080` | 证据接入服务地址 |
| `PDA_DIAG_INGEST_OPS_TOKEN` | 无（compose 注入） | 证据接入查询令牌，由 `.m0/ingest.env` 注入，不打印、不返回页面 |
| `PDA_DIAG_TOKENS` | 空 | 空表示本机开发模式（全部请求视为本机 admin），只应在端口仅绑定回环地址时使用；格式 `token:role:tenant:env`，逗号分隔，角色 `viewer`/`operator`/`admin`；非空但无法解析时启动失败，不静默降级 |
| `PDA_DIAG_MODEL_URL` | 空 | 配置后启用受限模型调查；只发送规则结论与脱敏 SQL 模板，不发送原始证据包 |
| `PDA_DIAG_MODEL_TOKEN` | 空 | 模型令牌，只从环境变量读取，不落盘、不回显 |
| `PDA_DIAG_QUOTA_RUNS_PER_DAY` | `100` | 每租户每日诊断运行配额 |
| `PDA_DIAG_QUOTA_MODEL_CALLS_PER_DAY` | `50` | 每租户每日模型调用配额 |
| `PDA_BUILD_SHA` / `PDA_BUILD_COMMIT` | 空 | CI 构建信息；未注入时接口明确标“未注入”，不虚构 |

模型连续失败 3 次进入 60 秒熔断，冷却后半开允许试探一次；配额与熔断按自然日、按租户独立计数。诊断运行配额用尽或分析队列已满时 `POST /diagnosis/analysis/runs` 返回 429；内存任务保留最近 500 个，超出淘汰最旧任务及其反馈。默认 compose 不设置 `PDA_DIAG_TOKENS` 与模型端点，保持本机开发模式；接入真实模型时同时配置令牌、模型地址与配额，且不要把模型令牌写进 compose 文件或仓库。
