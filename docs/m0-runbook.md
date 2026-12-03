# SkyWalking Horizon 融合版：本地部署与运维手册

本手册适用于本机合成业务环境。从零安装、镜像包生成和接收端步骤见[安装手册](install.md)；只安装不运维时优先阅读该手册。两条部署路径使用同一份 Compose 和同一对部署仓、Horizon 源码版本。运维只登录 Horizon；无需独立配置台或诊断台。Compose 启动八个服务，使用六个镜像。Elasticsearch 和模型均为可选的外部依赖，不随栈启动。

## 1. 准备环境

- 启动本机 Docker。当前 context 必须指向本机 Unix socket；只在受控的本地 Docker 环境运行。
- 安装 Node.js 24.7 或更新的 24.x 版本、支持 `image inspect --platform` 的 Docker 客户端及服务端（API 1.49 或更新），以及支持 `config --images`、`up --wait`、`--pull never` 和命名构建上下文的 Docker Compose。仅源码构建需要 Git 及网络，目标离线机不需要 Git。
- Docker 平台必须与离线包一致：如 Apple Silicon 的 `linux/arm64`、多数 Intel/AMD 主机的 `linux/amd64`。按 `docker version` 显示的**服务端**平台选择，不按宿主机名称猜测。

```bash
docker version --format '{{.Server.Os}}/{{.Server.Arch}}'
```

```bash
docker compose version
```

```bash
node --version
```

Horizon、OAP 查询、模拟业务与证据接入只发布到 `127.0.0.1`。默认端口分别为 `18081`、`12800`、`18080`、`18083`；冲突时可分别设置 `PDA_HORIZON_HORIZON_PORT`、`PDA_HORIZON_OAP_PORT`、`PDA_HORIZON_FIXTURE_PORT` 和 `PDA_HORIZON_INGEST_PORT`。同一 Docker 服务端不能从两个目录启动同名 `pda-horizon-fusion` 项目。需要并存时，为新增部署设置 `PDA_HORIZON_INSTANCE`（例如 `qa`，最多 20 个小写字母、数字或连字符，首字符不能为连字符），并为四个端口设置不同值。它会将项目名和状态目录分别改为 `pda-horizon-fusion-qa`、`.m0/fusion-qa`；构建、启动、打包和停止时须使用同一实例名。源码构建使用实例专用镜像标签，离线镜像使用发布专用标签；不要手工改写这些标签。

## 2. 从离线归档部署

1. 在下载目录找到配对的 `pda-horizon-fusion-<架构>.tar.gz` 与 `.tar.gz.sha256`。从可信渠道确认包、配套 SHA-256、Docker 平台及两仓提交号。SHA-256 能发现传输损坏，不能证明提供者身份。
2. 进入这两个文件所在的目录。以下以 `arm64` 为例，其他架构将文件名和目录名一起替换。校验通过后，在新建的空目录中解压：

```bash
shasum -a 256 -c pda-horizon-fusion-arm64.tar.gz.sha256
```

```bash
mkdir horizon-install
```

```bash
tar -xzf pda-horizon-fusion-arm64.tar.gz -C horizon-install
```

```bash
cd horizon-install/pda-horizon-fusion-arm64
```

3. 运行一键安装脚本。它先核对 `images.json`、`compose.yaml`、Docker 平台与 `images.tar`，执行 `docker load`，再核对六个镜像的架构、内容指纹和自有镜像的提交标签。同一发布已完整导入并通过校验时直接复用；同名镜像内容冲突或只导入了部分镜像时停止，不覆盖现有标签。最后使用 `--no-build --pull never` 启动并等待健康检查。**不要另执行 `docker load`，也不要把外层 `.tar.gz` 直接交给 Docker。**

```bash
./install.sh --images .
```

生产端从同一提交生成镜像包：

```bash
./build-images.sh --build --output "$HOME/Downloads"
```

归档包含镜像、运行所需的 Compose、启动脚本、镜像清单和本手册。不包含模型设置或已批准的模型地址、管理员哈希、接入令牌、数据库口令、ES 账户、私有名单、现场数据或持久卷。Horizon 的可选出站功能默认不配置。

## 3. 从 Git 构建并部署

这条路径从两个 Git 提交构建全部自有镜像，不需要离线包。执行构建的机器需要 Git、Node.js 24.7 或更新的 24.x、可用的 Docker 服务端，以及访问两个 Git 仓库、npm 和 Maven 的网络。

### 3.1 确定并导出提交号

从交付记录或同版 `images.json` 取得 `projectRevision` 和 `horizonRevision`。两者必须是完整的 40 位提交号；不要用分支名、短提交或带用户名、令牌的 URL。下面的命令只在当前终端生效，换终端后需要重新导出。

```bash
export PROJECT_REPO='https://<部署仓地址>.git'
export PROJECT_REF='<40 位部署仓提交>'
export PDA_HORIZON_REPO='https://<Horizon fork 地址>.git'
export PDA_HORIZON_REF='<40 位 Horizon 提交>'
```

### 3.2 检出部署仓

```bash
git clone "$PROJECT_REPO" pda-horizon-fusion
```

```bash
cd pda-horizon-fusion
```

```bash
git checkout --detach "$PROJECT_REF"
```

构建脚本只接受该提交的 Git 树。部署配置或构建源码有未提交改动时，`node deploy/local.mjs` 会拒绝构建，先提交或还原再继续。

### 3.3 一键构建并启动

```bash
./install.sh --source
```

脚本先检查部署仓提交，再运行 `node deploy/horizon-source.mjs` 构建 Horizon，随后运行 `node deploy/local.mjs` 构建其余镜像、启动八个服务并等待健康检查。成功时输出登录地址。只需要一条命令时，3.4 和 3.5 的分步说明可以跳过。

### 3.4 分步构建（可选）

先构建 Horizon 镜像：

```bash
node deploy/horizon-source.mjs
```

脚本以只读方式抓取 `PDA_HORIZON_REF` 对应提交，确认提交号，然后把该提交的源码交给 Docker 构建；未跟踪文件、本机设置和运行数据不会进入镜像。已有可信的 Horizon 本地 Git 检出时，先清除仓库地址，再改用绝对路径：

```bash
unset PDA_HORIZON_REPO
export PDA_HORIZON_CHECKOUT='/绝对路径/skywalking-horizon-ui'
```

此时仍必须设置 `PDA_HORIZON_REF`。`PDA_HORIZON_REPO` 与 `PDA_HORIZON_CHECKOUT` 只能二选一。

再构建并启动整套服务：

```bash
node deploy/local.mjs
```

首次执行会构建模拟业务与接入服务镜像，拉取固定摘要的 OAP、BanyanDB 和 PostgreSQL，创建本地状态目录 `.m0/fusion`，然后启动八个服务并等待健康检查。全新安装会在启动前生成管理员 `admin`，初始口令为 `admin`，不需要手工建号；账号哈希保存在 `.m0/fusion/horizon.env`（权限 `0600`），正常重启沿用，不会重置口令。该状态目录和凭据不得提交或打包。

默认配置：

| 项目 | 默认值 | 说明 |
| --- | --- | --- |
| 仪表板模板 | `live` | 从 OAP 的 `/ui-management/templates` 读取并发布；OAP 10 没有该接口，才显式设置 `HORIZON_TEMPLATES_MODE=readonly`。 |
| 诊断与日志状态 | `/data/diagnosis` | Compose 内持久卷；保存诊断任务、审批、日志规则和留证记录。 |
| 日志数据源 | `/data/log-sources.json` | 首次为空，可在 **管理 → 日志源** 添加；需要显式批准基础地址。 |
| 账号 | `admin / admin` | 只绑定 `127.0.0.1`，仅用于本机演示，不得用于共享或生产环境。 |

端口默认是 Horizon `18081`、OAP 查询 `12800`、模拟业务 `18080`、接入服务 `18083`；用 `PDA_HORIZON_HORIZON_PORT`、`PDA_HORIZON_OAP_PORT`、`PDA_HORIZON_FIXTURE_PORT`、`PDA_HORIZON_INGEST_PORT` 改端口。需要并存第二套实例时再设置 `PDA_HORIZON_INSTANCE` 并同步改四个端口。

### 3.5 验证安装

```bash
curl -fsS http://127.0.0.1:18081/api/health
```

打开 [Horizon](http://127.0.0.1:18081/login)，用 `admin / admin` 登录，然后核对：

- **管理 → 层级仪表板** 能读到 OAP 模板并显示同步状态；若被阻断，先检查 OAP 管理端 `/ui-management/templates` 是否可达，不要假设会自动回退内置模板。
- **运维 → 日志规则** 显示评估引擎状态；配置日志源并设置 `HORIZON_LOG_RULE_ENGINE_ENABLED=1` 后才开始定时评估。
- **管理 → 诊断审计** 与 **运维 → 诊断任务** 可打开；若提示状态目录未配置，检查 `HORIZON_DIAGNOSIS_STATE_DIR` 和卷权限。

停止服务但保留容器与卷：

```bash
node deploy/local.mjs stop
```

### 3.6 安装后可选配置

- **接入日志**：在 **管理 → 日志源** 添加 Elasticsearch 地址、索引和只读账号；地址必须已列入 `HORIZON_LOG_SOURCES_ALLOWED_BASE_URLS`。在 **运维 → 日志检索** 预填草稿，再到 **运维 → 日志规则** 保存、回测和发布。
- **接入业务 Agent**：在 **管理 → 采集 → Agent 部署** 选择 VM 裸 JVM 或 Docker 首装，下载启动脚本或 Compose 覆盖片段，在目标机执行并核对新 Trace。已登记容器的换版还需要部署方启动宿主执行器并维护批准清单，Horizon 不通过 SSH 安装。
- **本地定时任务样例**：按 [Java 定时任务样例](../examples/java-scheduled-job/README.md) 编译并运行，确认可生成正常、慢执行和失败日志，再按样例映射接入测试索引。

### 制作同版离线归档

在与目标 Docker 同平台的构建机完成源码路径的构建和运行校验后，在同一部署提交目录执行：

```bash
node deploy/package.mjs "$HOME/Downloads"
```

脚本校验三份自有镜像的源码提交及三份第三方镜像的固定摘要，在 Downloads 下创建新目录，不覆盖已有包。每种平台分别构建、归档和验收。源码重建能核对源版本；不同时间重建的镜像 ID 不保证相同。需要完全相同的镜像字节时分发同一份离线归档。

## 4. 首次登录与本机配置

访问 [Horizon](http://127.0.0.1:18081/login)。源码与离线归档的全新本机安装都会在启动前自动预置管理员 `admin`，初始口令为 `admin`，不用手动配置账号。正常重启和升级沿用已经保存的账号与口令哈希，不恢复初始口令。该默认账号只用于绑定 `127.0.0.1` 的本机演示环境，不得用于对外或共享环境；本机栈也未提供生产网络隔离、TLS 及正式租户配置。

可在执行所选启动命令前，以安全输入方式提供 `PDA_M0_ADMIN_PASSWORD`（至少 12 字符）；首次自定义用户名或显式改名时同时提供 `PDA_M0_ADMIN_USER`。只更换口令时保留现有用户名。不要将实际口令写进命令历史或配置模板。下面是 Bash 下在离线模式修改口令的例子：

```bash
(
  read -rs -p '新口令：' PDA_M0_ADMIN_PASSWORD
  printf '\n'
  export PDA_M0_ADMIN_PASSWORD
  node deploy/local.mjs --images .
)
```

管理员哈希和本机名单保存在 `.m0/fusion/horizon.env`，接入令牌与接入数据库口令保存在 `.m0/fusion/ingest.env`（权限 `0600`）。两者都不要归档或提交。已有容器或保留卷时，启动文件缺失或缺少必填项会阻止启动，请恢复原文件。移动部署目录或复用没有归属标签的旧卷需要单独迁移；启动器不会接管它们，也不会生成新凭据连接已有的数据库卷。

| 可选环境变量 | 用途 |
| --- | --- |
| `HORIZON_LOG_SOURCES_ALLOWED_BASE_URLS` | Elasticsearch 基础地址名单，逗号分隔、精确匹配；默认空。显式设置空字符串可清空。 |
| `HORIZON_LOG_RULE_ENGINE_ENABLED` | 设为 `1` 启用外部日志规则定时评估与通知；默认 `0`。 |
| `HORIZON_LOG_RULE_CHANNELS`、`HORIZON_LOG_RULE_WEBHOOK_ALLOWED_HOSTS` | 默认无渠道。渠道每项包含 `id`、`url`，可选 `secretEnv`；主机名单逗号分隔。 |
| `HORIZON_LOG_RULE_WEBHOOK_SECRET` | 仅在渠道的 `secretEnv` 选择此名称时用于签名。密钥只由部署环境提供，不写进渠道 JSON 或离线包。 |
| `HORIZON_LOG_INCIDENT_CAPTURE_ENABLED` | 设为 `1` 启用故障前后日志摘要；默认 `0`。窗口与保留配置 `HORIZON_LOG_INCIDENT_CAPTURE_PRE_MINUTES`、`HORIZON_LOG_INCIDENT_CAPTURE_POST_MINUTES`、`HORIZON_LOG_INCIDENT_CAPTURE_RETENTION_DAYS` 默认分别为 5 分钟、10 分钟和 7 天。 |
| `PDA_M0_AI_ALLOWED_BASE_URLS`、`PDA_M0_AI_ALLOWED_BEDROCK_REGIONS` | 经批准的模型基础地址、Bedrock 区域；默认空。 |
| `PDA_HORIZON_BUSINESS_MAPPING` | 经审核的业务映射 JSON 数组，例如 `[{"service":"order-service","endpoint":"POST:/orders/audit","operation":"订单审核"}]`。按原服务与端点名称精确匹配。 |
| `PDA_HORIZON_COLLECTION_POLICY_VERSION` | 当前采集策略版本标识；登记和查看状态不等于向 Agent 自动下发。 |
| `HORIZON_TEMPLATES_MODE`、`PDA_M0_TEMPLATES_MODE` | 首选 `HORIZON_TEMPLATES_MODE`，仅未设置时才读取兼容名 `PDA_M0_TEMPLATES_MODE`；均未设置时默认 `live`，只使用 OAP 存储。显式 `readonly` 使用内置模板，不自动回退。 |

名单和业务映射修改后，要重新运行所选部署命令；只重启旧容器不能读取新的进程环境。ES/AI 凭据在 Horizon 界面保存，不写进部署包。旧 `.m0` 下的设置不自动迁移。

## 5. 发起诊断并核对证据

### 原生 Trace

用模拟服务生成一条合成 Trace。实际部署改过端口时，相应替换以下 URL。

```bash
curl -fsS -o /dev/null -D - 'http://127.0.0.1:18080/orders/audit?delayMs=1237' | grep -i '^x-trace-id:'
```

打开 **Trace inspect → Trace ID**，按返回的 ID 找到外层请求、内部服务和 JDBC Span。在**该监控层的 Trace 页**展开原生 Trace，再打开 **诊断**查看针对该记录的规则推断或提交任务。Zipkin、OTLP 继续使用各自的原生页面，不自动使用原生 Trace 的诊断规则。`cold` 只查冷数据，不与默认阶段合并；切换后下一次查询才生效，诊断按原结果的阶段和时间范围回查。未启用相应冷存储的环境可能没有记录。

### 原生日志与 Elasticsearch

在监控层打开 **日志**，默认使用 OAP。需查 ES 时，先批准基础地址，使之从 Horizon 容器可达；有认证的地址必须使用可校验证书的 HTTPS，不允许重定向。在 **管理 → 日志数据源** 配置只读索引账户并测试，在同一日志页改选 Elasticsearch。不要使用旧 `/logs` 顶层地址；它不会重定向。

示例：`level:ERROR AND message:/timeout|reset/`。正则匹配 ES 索引词项，不表示任意子串检索；结果取决于字段映射和分词。一个查询只读一个数据源。Horizon 的层和服务筛选不会限制 ES 的索引范围，索引字段也不是租户隔离。查询需要全局 `logs:read` 和显式 `external-logs:read`；按 Trace ID 关联还需全局 `traces:read`。

在 **运维 → 日志规则** 创建草稿、回测，再由具有发布权限的操作员发布。**告警** 同页显示启用的数据源；只有外部事件可确认、静默。现场保留仅存日志摘要与样本指纹，不存正文，不自动启动 Profiling。Webhook 接收端以 `x-horizon-idempotency-key` 去重。

### 任务、采集与审计

从日志行或原生 Trace 发起任务，在 **运维 → 诊断任务** 查询结果、核对事件及 SQL 投影、反馈或确认诊断告警。纯日志任务不读 Trace；联合模式只以确切 Trace ID 关联。原生告警保持只读，不受诊断告警确认影响。**管理 → 采集**查看接入状态与人工登记灰度；**管理 → 诊断审计**查看授权范围内的记录。诊断治理需要精确动词授权；通配权限不代替这些动词。初始本机管理员已有对应角色。普通账号只能查看仍在其权限范围内的本人任务。

报告区分观察事实、规则推断及证据缺口或冲突。慢 JDBC 说明这一段慢，不证明死锁、写失败或生产影响范围；只看到脱敏 SQL 投影也不能证明源端从未保存绑定参数。找不到事件、查询失败和证据不完整必须分别处理。只有经过审核的映射才能给出业务操作名。

### Agent 部署

在 **管理 → 采集 → Agent 部署** 选择接入方式。显式授予 `agent-delivery:read` 才可打开面板，提交容器换版还需 `agent-delivery:write`。首次接入的文件只在浏览器预览或下载，不包含密钥，不下载 Agent，也不执行命令。人工灰度登记记录与容器换版互不替代。

- **VM 首次接入（裸 JVM）**：在应用所在 VM 上使用事先校验且与 JDK、OAP 兼容的 Apache SkyWalking Java Agent，保留完整发行目录。下载 `start-with-skywalking.sh`。将 `SKYWALKING_AGENT_DIR` 设为 Agent 的绝对路径，将 `SW_AGENT_NAME` 设为服务名，将 `SW_AGENT_COLLECTOR_BACKEND_SERVICES` 设为 JVM 可达的 OAP gRPC 地址（`主机:端口`）。用现有 Java 参数执行 `sh ./start-with-skywalking.sh -jar /绝对路径/应用.jar`，有 JVM 选项时放在 `-jar` 之前；已有 Agent 参数时不要重复加载，脚本会拒绝 JVM 参数或常见 JVM 环境变量中已有的 `-javaagent:…skywalking-agent.jar`。由 systemd 等管理的应用应在原启停流程中更新参数，在维护窗口重启。
- **Docker 首次接入**：在 Docker 宿主机上为每个容器准备独占的规范绝对目录；将已校验的完整发行物放入 `releases/<版本>/`，首次接入时创建指向 `releases/<版本>` 的相对链接 `current`。下载 `skywalking-agent.compose.yaml`，将 `app` 改为已有服务的 Compose 键。设置 `SKYWALKING_AGENT_MOUNT` 为独占目录、`SW_AGENT_NAME` 为服务名、`SW_AGENT_COLLECTOR_BACKEND_SERVICES` 为容器可达的 OAP gRPC 地址。该片段只读挂载整个目录，不为缺失路径创建目录，并会替换 `JAVA_TOOL_OPTIONS`。服务已有 `JAVA_TOOL_OPTIONS` 时不要直接套用；通过应用受保护的配置保留必要选项，不要把秘密迁到命令行，也不能重复加载 Agent。使用 `docker compose -f compose.yaml -f skywalking-agent.compose.yaml config --quiet` 校验，确认无误后在维护窗口用相同 `-f` 参数执行 `up -d <服务>`，启动或重建该服务。后续更新该服务仍应保留这个覆盖片段（或并入正式 Compose 配置）。

默认 OAP gRPC 接收端口为 `11800`，与查询端口不同。此部署只在 Compose 网络内提供 `oap:11800`，不会发布 gRPC 到宿主机；从 VM 或其他 Docker 网络接入时，使用部署方已批准、且从 JVM 所在网络可达的 OAP 接收地址，不默认开放端口。若 OAP 要求认证或 TLS，请通过已有的应用配置及密钥管理方式提供，不放进下载文件。首次启动或换版后，发出测试请求并在 Horizon 核对该服务的新 Trace；仅运行或通过容器健康检查不代表 JVM 加载和上报成功。

**已登记宿主机容器换版**只处理单个本机宿主执行器的库存，不扫描其他宿主机，不走 SSH。先完成 Docker 初次接入，再由部署方在宿主机维护私有批准清单，登记完整容器 ID、独占挂载源和各批准版本的 SHA-256。运行 `node deploy/agent-delivery.mjs --help` 查看共享目录、签名密钥、发行目录和独占挂载的要求；密钥和清单不应进入 Agent 挂载或共享通信目录。用宿主机实际容器 ID 登记；重建服务导致容器 ID 改变后，需要重新登记。

换版时先选择库存中由执行器上报的宿主机名，再选择该机的容器及批准版本。若库存未上报主机名或容器启动时间，先更新 Horizon，再更新并重启宿主执行器后刷新；界面不会猜测宿主机或容器运行代际。核对确认框内的主机名、容器名称与完整 ID、当前版本和拟切换版本，在适合重启的窗口于 30 秒内确认；过期须重新核对。确认时再次读取库存；新签名请求必须绑定当时的容器启动时间，宿主执行前再检查。升级后可查看已有结果，但尚未执行且未绑定启动时间的旧请求不会切换版本，须重新人工确认。这不能替代维护窗口内避免同时手工变更 Docker。刷新只读库存；确认才提交请求，执行器收到后才切换链接并重启所选容器。失败或结果不明时先检查链接、容器及应用；不会自动回退或重试。需要回退时按执行器提示解除必要的隔离，再另行人工确认一个已有批准的旧版本。

## 6. AI 助手与诊断模型

普通助手保留原有的提供方设置，入口是 **管理 → AI 助手**。基础地址、区域须由部署方批准；保存后的密钥不回显。地址或模型目标变化后，应按新配置提供密钥。模型设置保存在 Horizon 的私有持久卷，离线包不包含它。

诊断默认走本地规则。启用模型辅助时，先保存已获准的 HTTPS OpenAI 兼容配置，再提交诊断审批，由另一位授权用户批准。审批绑定已保存配置的代际，修改配置须重新审批。模型只收到说明和候选规则编号，不收到日志、Trace、SQL 原值，也不执行工具。未审批或模型不可用不阻断本地规则。普通助手与诊断模型的支持范围不同。

## 7. 健康检查、停止和恢复

```bash
docker ps -a --filter label=com.docker.compose.project=pda-horizon-fusion --format '{{.Names}} {{.Status}}'
```

```bash
curl -fsS http://127.0.0.1:18081/api/health
```

```bash
curl -fsS http://127.0.0.1:12800/healthcheck
```

```bash
curl -fsS http://127.0.0.1:18083/health
```

- **登录页提示 BFF 不可达**：先确认 `/api/health` 与网页使用同一入口。健康检查不通，先处理 Horizon 容器、端口冲突或预览代理；健康检查通过但登录返回 `401`，检查当前部署的账号，不要清空卷。开发预览端口不等于 Docker 的部署端口。
- **仪表板空白或阻断**：OAP 查询健康不代表模板管理可达，检查 OAP 管理接口。`live` 不回退；无管理接口的旧 OAP 需要明确使用 `readonly`。
- **ES 无结果**：用数据源管理页测试连通和索引权限，再用一个确定存在的索引词项排除时间字段、分词和正则差异。没有匹配不等于没有发生故障。
- **归档校验失败**：重取同一份文件及校验和，核对平台和提交；不要修改清单来绕过校验。

停止服务并保留容器和卷：

```bash
node deploy/local.mjs stop
```

再次执行原启动命令恢复。已发布的诊断任务、AI 设置、日志源和接入数据存储在 `pda-horizon-fusion` 项目的命名卷；模拟业务的 PostgreSQL 是临时数据，不作为备份对象。升级前在维护窗口停机、一致备份 `observability`、`horizon-data`、`ingest-data`、`ingest-objects` 四个卷和私有启动文件，并保留上一版已验证部署归档。不同版本的状态格式不保证向后兼容；降级应恢复上一版对应备份，不能用删卷代替回退。旧 `pda-m0` 和新版项目不是原地升级；不要把旧卷直接指向新服务。备份可能包含敏感信息，须加密并限制访问。

真实苍穹 7.0、真实业务映射、真实模型出站、生产负载及旧卷迁移，应在获准环境按实际版本单独验收。合成链路、健康检查和单元测试不替代这些验收。
