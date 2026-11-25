# 本地部署与运维手册（M0 监控 + 证据接入）

本手册说明如何从本地镜像归档或 Git 源码部署、验证和维护本机测试环境。两种方式启动的是同一套九容器 Compose 栈：

1. **M0 本地监控**：SkyWalking Agent、OAP、BanyanDB 和 Horizon。验证模拟业务的跨服务链路、JDBC 耗时和慢请求采样；可在 Horizon 配置 AI 助手及 Elasticsearch 日志数据源。
2. **证据接入服务（PDA-INGEST）**：接收 JFR 证据包与证据事件，提供事件查询、对象下载审计与接入计数。
3. **诊断服务**：在 Horizon 的 Trace 详情中补充规则判定、SQL 聚合等分析；Horizon 仍是日常入口。

真实苍穹 7.0 应用、真实模型供应商和多实例部署不在本手册范围，相关项均为 `NOT_RUN`。

## 1. 前置条件

- 本地 Docker，且当前 context 指向本机 Unix socket；脚本会拒绝远程 context；仅在专用本机测试 Docker 中运行。
- Docker Compose v2 或更新版本，需支持 `config --images`、`up --wait --pull never` 和 `start --wait`。源码构建另需 Git 与网络。离线启动不需要 Git，但须提前拿到与镜像同版本的部署目录。
- Node.js 24.7 或更新版本（启动脚本依赖 `crypto.argon2Sync`）。
- Python 3.10 或更新版本（仅验收脚本需要）。
- 端口 `18080`、`18081`、`18083`、`18084`、`12800` 空闲；配置台另用 `18082`。每个 Docker 环境只支持一套 `pda-m0`，不要用第二个目录覆盖正在运行的实例。

```bash
docker version
docker compose version
node --version
python3 --version
```

## 2. 部署：选择一种方式

### 方式一：从本地下载目录加载镜像

将可信来源提供的 `.tar` 或 `.tar.gz` 镜像归档放到 `~/Downloads/pda-m0-images/`（也可用其他目录）。同时解压与镜像同版本的工程部署包，进入包含 `compose.yaml` 和 `deploy/` 的工程根目录。只有镜像文件还不能启动整套服务。镜像平台须和目标 Docker 一致，例如 Apple Silicon 通常为 `linux/arm64`，Intel/AMD 主机通常为 `linux/amd64`。

```bash
node deploy/local.mjs --images "$HOME/Downloads/pda-m0-images"
```

启动器逐份执行 `docker load`，核对 Compose 所需镜像是否齐全，再以 `--no-build --pull never` 启动并等待健康检查。核对的是本机 Docker 已有的镜像引用；部署前应从提供方确认归档校验和、版本及平台。缺镜像时会列出名字，不启动容器。官方镜像归档必须保留版本标签；仅按仓库摘要保存不保证 `docker load` 后能恢复对应引用。不要把其他项目镜像放入该目录，也不要将 `.m0`、凭据或运行数据随部署包分发。

#### 在有网构建机上制作镜像归档

先在与部署目标相同的镜像平台上完成方式二。下列命令将已校验摘要的官方镜像标记为离线所需的版本标签，再把七个镜像合并导出；使用默认 `PDA_HORIZON_IMAGE`，若替换过 Horizon 标签，导出和离线部署都须使用相同的标签。

```bash
mkdir -p "$HOME/Downloads/pda-m0-images"
```

```bash
(
  set -eu
  for image in \
    'apache/skywalking-banyandb:0.11.2@sha256:d49b8e1671ea987ffff58b23ffc0e527a12e3b2a0406e17eb5038fe7cb111cd7' \
    'apache/skywalking-oap-server:11.1.0-java17@sha256:517b99b7db9649c3df9812137804820d159d88a6b6e6e9c12d086e8ee340b543' \
    'postgres:17.10-alpine@sha256:742f40ea20b9ff2ff31db5458d127452988a2164df9e17441e191f3b72252193'
  do
    docker image inspect "$image" >/dev/null 2>&1 || docker pull "$image"
    docker tag "$image" "${image%@*}"
  done
  docker save -o "$HOME/Downloads/pda-m0-images/pda-m0.tar" \
    pda-m0-fixture:local pda-horizon-ui:local pda-m1-ingest:local pda-m2-diagnosis:local \
    apache/skywalking-banyandb:0.11.2 apache/skywalking-oap-server:11.1.0-java17 postgres:17.10-alpine
)
```

### 方式二：从 Git 拉取并在本机构建镜像

首次获取工程（需要仓库读取权限）；已有检出的，在 `baseline/m0` 分支上用 `git pull --ff-only origin baseline/m0` 更新即可。

```bash
git clone --branch baseline/m0 --single-branch https://github.com/quejianxin/pda-skywalking-ai.git
```

```bash
cd pda-skywalking-ai
```

先拉取 Horizon fork 并构建 `pda-horizon-ui:local`；Compose 不会单独构建 Horizon。启动器默认固定本部署版本对应的 Horizon 提交，并打印实际所用提交号。需要选择其他版本时，可用 `PDA_HORIZON_REF` 指定完整提交号。

```bash
node deploy/horizon-source.mjs
```

再构建模拟业务、证据接入和诊断镜像，拉取缺失的摘要固定官方镜像并启动整套栈：

```bash
node deploy/local.mjs
```

首次构建需要访问 GitHub、容器镜像仓库、Maven 和 npm 依赖源，可能耗时数分钟。

### 两种方式共用的首次启动设置

启动、停止、Horizon 源码构建和容错验收不会同时执行，并会拒绝修改由其他目录启动的同名项目。首次启动生成 Horizon 管理员 Argon2id 哈希和证据接入凭据，分别保存在 `.m0/horizon.env` 和 `.m0/ingest.env`（权限 `0600`），后续启动沿用。默认管理员为 `admin` / `admin`，仅限本机调试；需要自定义时，在执行所选启动命令前设置 `PDA_M0_ADMIN_USER` 和 `PDA_M0_ADMIN_PASSWORD`。不要把实际口令写进可提交文件或命令历史。

本机演示栈默认放行 `https://api.deepseek.com`。如需改名单，在启动前设置 `PDA_M0_AI_ALLOWED_BASE_URLS` 和 `PDA_M0_AI_ALLOWED_BEDROCK_REGIONS`；将前者设为 `none` 可清空地址名单。

### 可覆盖的环境变量

| 变量 | 默认值 | 说明 |
| --- | --- | --- |
| `PDA_M0_ADMIN_USER` | `admin` | Horizon 管理员账号；改名须同时提供新口令 |
| `PDA_M0_ADMIN_PASSWORD` | `admin` | 首次启动口令；仅限本机调试默认值 |
| `PDA_M0_AI_ALLOWED_BASE_URLS` | `https://api.deepseek.com` | 允许保存的模型端点（OpenAI 兼容地址或 Anthropic 网关），逗号分隔；设 `none` 清空 |
| `PDA_M0_AI_ALLOWED_BEDROCK_REGIONS` | 空 | 允许保存的 Bedrock 区域，逗号分隔 |
| `HORIZON_LOG_SOURCES_ALLOWED_BASE_URLS` | 空 | 允许的 Elasticsearch 基础地址，逗号分隔，精确匹配；显式设空可撤销全部地址 |
| `PDA_M0_TEMPLATES_MODE` | `live` | 仪表板模板来源：`live` 由 OAP 存储读写；`readonly` 只用内置模板 |
| `PDA_M0_DIAG_URL` | `http://diagnosis:8080` | Horizon 读取诊断服务的地址；留空则隐藏 Trace 详情里的诊断入口 |
| `PDA_M0_DIAG_TOKEN` | 空 | 诊断服务 Bearer 令牌，只在 Horizon 服务端使用；诊断服务启用鉴权（`PDA_DIAG_TOKENS`）时必填 |
| `PDA_HORIZON_REF` | `1f87db0f97f88bb72d857bce40cde0e8a372dc83` | 构建 Horizon 镜像的提交或分支；默认固定本部署版本 |
| `PDA_HORIZON_IMAGE` | `pda-horizon-ui:local` | Compose 使用的 Horizon 镜像 |

证据接入的令牌与数据库口令由脚本自动生成到 `.m0/ingest.env`，一般不需要手动设置；如需固定值，在启动前创建 `.m0/ingest.env` 写入 `PDA_INGEST_COLLECTOR_TOKEN`、`PDA_INGEST_OPS_TOKEN`、`PDA_INGEST_DB_PASSWORD` 即可。

## 3. 访问入口

| 入口 | 地址 | 说明 |
| --- | --- | --- |
| Horizon 控制台 | `http://127.0.0.1:18081` | 主要入口：服务指标、拓扑、Trace、日志检索与 AI 助手管理页 |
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

### 4.2 Elasticsearch 日志检索

先按完整基础地址配置出站名单，并重新执行**原本选择的部署命令**。需要凭据的 Elasticsearch 必须使用启用证书校验的 HTTPS。下面的 HTTP 地址只适用于 Elasticsearch 在 Docker Desktop 宿主机、无认证且已隔离的本机测试；地址要从 Horizon 容器可达，容器内的 `127.0.0.1` 指向容器自身。两条命令选一条：

```bash
HORIZON_LOG_SOURCES_ALLOWED_BASE_URLS=http://host.docker.internal:9200 node deploy/local.mjs --images "$HOME/Downloads/pda-m0-images"
```

```bash
HORIZON_LOG_SOURCES_ALLOWED_BASE_URLS=http://host.docker.internal:9200 node deploy/local.mjs
```

名单保存在本机 `.m0/horizon.env`，再次启动时沿用；显式设空可清空。只列出可信的 Elasticsearch 地址，不会跟随重定向。之后打开 **管理 → Log sources**，用只读索引账号添加并测试数据源。在 [Log search](http://127.0.0.1:18081/logs) 输入如 `level:ERROR AND timeout` 的查询；**Link traces** 用当前页的 ID 查 OAP 默认存储阶段，查不到、读取失败或超过上限会分别显示。日志检索需全局 `logs:read`，关联还需全局 `traces:read`；日志检索权限不按数据源隔离。OAP 原生日志、Trace、指标与告警不受影响。

Compose 将数据源配置写入持久卷中的 `/data/log-sources.json`，凭据只在服务端使用，不回显。单独运行 Horizon 若未设置 `HORIZON_LOG_SOURCES_FILE`，数据源管理页只读且检索页没有可选数据源。

### 4.3 原生 Profiling

```bash
python3 tests/m0_profile.py
```

创建一分钟、最多采样两个慢请求的 Profiling 任务，按该次请求的 Trace ID 核验 `AuditServlet` 堆栈。

### 4.4 容错验证

以下验收会临时停止本地 OAP 并重建两个模拟服务，仅在专用合成环境运行，不要与其他验收并行执行。脚本重用现有 OAP 容器和本机模拟镜像，不拉取或构建：

```bash
python3 tests/m0_resilience.py
```

验证 OAP 断链时业务正常、恢复后新 Trace 可查，以及不加载 Agent 时业务不再返回 Trace ID。若进程被强制杀死，先按[恢复说明](#8-停止重启与升级)检查遗留锁，再按原部署方式启动。

### 4.5 仪表板模板配置

Horizon 的 layer / overview / alert / 3D 模板默认使用 `live` 模式：启动时把内置模板播种到 OAP 的 `ui_template` 存储，之后以 OAP 存储为准。在 **管理 → 仪表板模板**（英文 **Admin → Dashboard templates**）编辑并推送后，刷新页面与重启容器仍然保留。

- 模板存储不可达（OAP 未就绪）时，配置界面按设计进入阻断态并显示连接横幅，不会用内置模板冒充已保存配置；OAP 恢复后自动可写。
- 需要完全使用内置模板、不调用存储时，设置 `PDA_M0_TEMPLATES_MODE=readonly` 后重新执行原部署命令，离线方式仍带 `--images`。
- 模板数据保存在 `pda-m0_observability` 卷（BanyanDB），随该卷备份与恢复。

## 5. AI 助手配置（管理页）

入口：Horizon → **管理 → AI 助手**（英文界面为 **Admin → AI assistant**）。页面需要 `ai-settings:read` 查看、`ai-settings:write` 修改；仅拥有其他管理权限不会自动获得这两项。

- 提供方支持 `openai-compatible`（OpenAI、DeepSeek、本地模型或网关）、`bedrock` 和 `anthropic`。选择 `anthropic` 时基础地址可留空，留空即调用 Anthropic 官方端点；填写地址则表示自建网关。
- 接口地址必须是无用户信息、查询参数和片段的 http(s) 完整端点，且必须已列入 `PDA_M0_AI_ALLOWED_BASE_URLS`；Bedrock 区域必须已列入 `PDA_M0_AI_ALLOWED_BEDROCK_REGIONS`。页面会直接列出已批准的地址；保存被拒时错误信息也会给出名单和下一步。名单为空（`none`）时可以查看页面但无法保存。
- 填写的是 API 基础地址，例如 DeepSeek 为 `https://api.deepseek.com`；`https://platform.deepseek.com` 是控制台页面，不是模型端点。模型标识按供应商实际值填写（如 `deepseek-chat`）。
- 本机演示栈默认放行 `https://api.deepseek.com`；名单只在该列表范围内生效，不会因页面填写而扩大。
- 名单在启动时读取。修改后重新运行此前所选的部署命令，让 Compose 应用新的环境变量；单纯重启容器不会更新环境变量。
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
node deploy/local.mjs stop
```

恢复运行：重新执行之前使用的启动命令；镜像归档方式仍带 `--images`，避免转走构建路径。若上次操作异常中断并提示有遗留锁，请确认没有其他启动、构建、停止或容错验收进程仍在运行，再用 `rmdir /tmp/pda-m0.deploy.lock` 清理空锁目录。

镜像归档方式升级：取得与新版部署目录对应的整套归档，放在新的目录中，不混用新旧归档。备份并停止原实例后，在**同一个工程目录**更新部署文件并保留 `.m0`，再执行 `node deploy/local.mjs --images <新版归档目录>`。

升级 Horizon（源码方式）：

1. 选定并验证新的 Horizon 提交。
2. `PDA_HORIZON_REF=<提交> node deploy/horizon-source.mjs`。
3. `node deploy/local.mjs`。

升级证据接入服务（源码方式）：直接重新执行 `node deploy/local.mjs`，Compose 会重新构建 `pda-m1-ingest:local`。数据卷保留，令牌、AI 设置和管理员哈希不受升级影响。更换 Horizon 管理员时，在原部署命令前提供 `PDA_M0_ADMIN_PASSWORD`（必要时同时提供 `PDA_M0_ADMIN_USER`）。下面以源码启动为例，离线启动仍需带 `--images`：

```bash
PDA_M0_ADMIN_PASSWORD='<新口令>' node deploy/local.mjs
```

## 9. 数据卷与备份

| 卷 | 内容 | 是否含敏感信息 |
| --- | --- | --- |
| `pda-m0_observability` | BanyanDB 观测数据 | 合成业务数据 |
| `pda-m0_horizon-data` | AI 设置与 Elasticsearch 日志数据源配置 | 是，含凭据 |
| `pda-m0_ingest-data` | 证据接入元数据 | 事件内容（合成样本） |
| `pda-m0_ingest-objects` | 证据包对象 | 证据包内容 |

以下辅助备份命令需要本机已有 `alpine` 镜像或可以在线获取。只在本地测试环境执行。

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
docker compose --env-file .m0/ingest.env ps
docker compose --env-file .m0/ingest.env logs --tail=200 horizon
docker compose --env-file .m0/ingest.env logs --tail=200 oap
docker compose --env-file .m0/ingest.env logs --tail=200 ingest
```

| 现象 | 处理 |
| --- | --- |
| AI 管理页可打开但保存提示地址未获批准 | 错误信息会列出已批准的地址：改用其中之一，或把完整 API 端点（不是控制台页面）加入 `PDA_M0_AI_ALLOWED_BASE_URLS` 后重启 Horizon；Bedrock 同理检查区域名单 |
| Horizon 启动失败并提示设置文件非法 | 不要删除卷，先从备份恢复合法文件；或确认放弃旧密钥后删除卷内 `/data/ai-settings.json` 再启动 |
| 证据接入 401 | 检查 `.m0/ingest.env` 中令牌与请求头是否一致；容器重建不会更换已有令牌 |
| 证据接入 `CHECKSUM_MISMATCH` | 重新计算文件 SHA-256，把十六进制值作为 `checksum` 查询参数 |
| 查询 Trace 为空且 OAP 日志出现 `RESOURCE_EXHAUSTED: query memory pool exhausted` | 多套 Docker 栈并行导致的内存压力：停掉不用的栈或重启 `pda-m0-banyandb-1`（保留卷） |
| 端口被占用 | 停止占用进程；本项目端口固定，不能通过变量改端口 |
| 离线启动提示缺少镜像 | 检查归档覆盖七个镜像、与部署包同版本，且保留了要求的标签；按方式一补齐归档 |
| 容器一直不健康 | 在线构建先确认镜像和依赖源可达；启动后用上面的日志命令定位未就绪服务 |

## 11. 安全边界

- 所有宿主机端口只绑定 `127.0.0.1`；不要改绑到共享或生产网络。
- OAP 查询端口没有登录校验；Horizon 是唯一带用户认证的入口，且默认禁用 MCP。
- 证据接入使用 Bearer 令牌双角色鉴权；令牌自动生成并保存在 `.m0/ingest.env`（0600），按凭据管理，不要提交到仓库。
- 模拟数据库和证据元数据库使用临时数据，仅用于本机验收，不要接入真实数据。
- 管理页保存的模型地址受部署名单约束；不要用通配或短前缀放行整个域，按需列出完整端点。本机默认只放行 DeepSeek 官方 API 端点，可用 `PDA_M0_AI_ALLOWED_BASE_URLS=none` 清空。
- JDBC 绑定参数不采集；原生 Profiling 可能附带请求参数，因此只允许使用合成请求。

## 12. 验证边界（NOT_RUN）

以下事项未在本机验证，不要用本地合成结果代替验收：

- 整套离线镜像包在全新 Docker 环境的冷启动。
- 真实苍穹 7.0 服务器部署、Agent 启动、类加载、RPC/JDBC 兼容性、业务延迟及回退。
- 真实模型供应商的连通性、回答质量、计费与限流（只验证了配置与保存链路）。
- 多实例部署与共享设置文件。
- 生产 TLS、反向代理、带认证的真实 Elasticsearch 集群与网络安全策略。
- 真实苍穹采集 Agent 上报证据；本地合成接入验证不能替代真实采集侧验收。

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
