# 安装手册：源码与镜像交付

本手册说明从零一键安装、镜像安装包交付和源码构建三种方式。日常运维、日志规则、诊断和 Agent 接入见[部署与运维手册](m0-runbook.md)。

## 0. 从零一键安装

目标机只有操作系统也可以。脚本不能替你安装系统级依赖，先完成：

- Docker Desktop（macOS / Windows）或 Docker Engine 与 Compose 插件（Linux），确认 `docker info` 成功。
- Node.js 24.7 或更新的 24.x，确认 `node --version`。
- Git，脚本用它克隆仓库；没有 Git 时会在检查阶段停止。

在任意空目录执行：

```bash
curl -fsSL https://raw.githubusercontent.com/quejianxin/pda-skywalking-ai/main/install.sh | bash
```

脚本按顺序执行：

1. 检查 Docker、Compose、Node 和 Git，读取 Docker 服务端平台。
2. 把部署仓克隆到 `./pda-horizon-fusion`。
3. 把 Horizon 源码克隆到 `./pda-horizon-fusion/.m0/horizon-bootstrap`。
4. 解析两个仓库实际检出的提交号，确保构建内容与说明一致。
5. 构建 Horizon、模拟业务和接入服务镜像，拉取固定摘要的 OAP、BanyanDB 和 PostgreSQL，启动八个服务。
6. 轮询 `http://127.0.0.1:18081/api/health`；通过后输出登录地址和 `admin / admin`。

预期最后输出：

```text
安装完成。
Horizon：http://127.0.0.1:18081/login
首次安装账号：admin / admin（仅本机演示；已有状态时沿用原账号）
```

生产环境应固定版本，不要跟随 `main` 漂移：

```bash
curl -fsSL https://raw.githubusercontent.com/quejianxin/pda-skywalking-ai/main/install.sh \
  | bash -s -- --ref '<40 位部署提交>' --horizon-ref '<40 位 Horizon 提交>' --dir "$HOME/horizon"
```

只想先看会执行什么，不下载、不构建、不启动：

```bash
curl -fsSL https://raw.githubusercontent.com/quejianxin/pda-skywalking-ai/main/install.sh | bash -s -- --dry-run
```

也可以先下载再运行：

```bash
curl -fsSLO https://raw.githubusercontent.com/quejianxin/pda-skywalking-ai/main/install.sh
```

```bash
chmod +x install.sh
```

```bash
./install.sh --dir "$HOME/horizon"
```

脚本也可以从 GitHub 页面直接下载：

| 脚本 | 用途 | 地址 |
| --- | --- | --- |
| `install.sh` | 从零安装，或镜像包解压后安装 | <https://github.com/quejianxin/pda-skywalking-ai/blob/main/install.sh> |
| `build-images.sh` | 生产端生成镜像安装包 | <https://github.com/quejianxin/pda-skywalking-ai/blob/main/build-images.sh> |

两个仓库默认是公开地址。如果改为私有仓库，用 `--repo` 和 `--horizon-repo` 指定地址，并先在目标机配置 Git 凭据；脚本不会把凭据写进文件或 URL。

## 1. 选择安装方式

| 方式 | 适用场景 | 目标机需要 | 产物 |
| --- | --- | --- | --- |
| 从零安装 | 目标机只有 Docker 和 Node.js | Docker、Node.js 24.7+、Git、网络 | 自动克隆两个仓并构建启动 |
| 镜像安装包 | 目标机不能访问 Git、npm、Maven 或镜像仓库 | Node.js 24.7+、Docker、Compose | `pda-horizon-fusion-<平台>.tar.gz` 和 `.sha256` |
| Git 源码 | 构建机能访问两个 Git 仓库和依赖源 | Git、Node.js 24.7+、Docker、Compose、网络 | 由本机构建的镜像 |
| 已有镜像 | 镜像已导入目标机，只想启动 | Node.js 24.7+、Docker、Compose | 直接运行 `install.sh --images <目录>` |

镜像安装包和源码安装使用同一份 `compose.yaml`、同一对提交号和同一套启动器。不要混用不同版本的部署仓与 Horizon 源码。

## 2. 生产端：生成镜像安装包

### 2.1 准备构建机

1. Docker 服务端平台必须与目标机一致。按服务端输出选择，不按主机名猜测：

```bash
docker version --format '{{.Server.Os}}/{{.Server.Arch}}'
```

2. 安装 Node.js 24.7 或更新的 24.x，并确认 `docker compose version` 可用。
3. 克隆部署仓并检出交付提交。确认工作区对以下路径没有未提交改动：`compose.yaml`、`docs/`、`install.sh`、`deploy/`、`src/ingest-service/`、`src/probe-extension/`、`tests/m0-fixture/`；脚本会在有改动时停止。

```bash
git clone https://github.com/quejianxin/pda-skywalking-ai.git pda-horizon-fusion
```

```bash
cd pda-horizon-fusion
```

```bash
git checkout --detach '<40 位部署提交>'
```

4. 设置 Horizon 源码提交号。必须是完整的 40 位提交；Horizon 仓库默认使用公开的 `skywalking-horizon-ui-pda`，也可以设置 `PDA_HORIZON_REPO` 或 `PDA_HORIZON_CHECKOUT` 覆盖：

```bash
export PDA_HORIZON_REF='<40 位 Horizon 提交>'
```

### 2.2 构建并导出安装包

在部署仓根目录执行：

```bash
./build-images.sh --build --output "$HOME/Downloads"
```

脚本按顺序做四件事：

1. 调用 `projectRevision()` 检查部署仓是否处于可交付的干净提交，并打印 Docker 平台。
2. 运行 `node deploy/horizon-source.mjs`，只从 `PDA_HORIZON_REF` 对应的 Git 树构建 Horizon 镜像；未跟踪文件和本机设置不会进入镜像。
3. 运行 `node deploy/local.mjs`，构建模拟业务与接入服务，拉取固定摘要的 OAP、BanyanDB 和 PostgreSQL，启动八个服务并等待健康检查。这一步同时验证镜像可启动；结束前请确认端口未被占用。
4. 运行 `node deploy/package.mjs`，把六个镜像导出为 `images.tar`，写入 `images.json`、Compose、手册和 `install.sh`，生成压缩包与 SHA-256。

预期最后几行类似：

```text
离线部署包：/Users/<用户>/Downloads/pda-horizon-fusion-arm64-<随机后缀>/pda-horizon-fusion-arm64.tar.gz
校验文件：.../pda-horizon-fusion-arm64.tar.gz.sha256
完成。请把以下两个文件一起交付给接收方：
```

### 2.3 交付内容

只交付以下两个文件：

- `pda-horizon-fusion-<平台>.tar.gz`
- `pda-horizon-fusion-<平台>.tar.gz.sha256`

不要交付 `.m0/fusion/`、`ingest.env`、模型密钥、Elasticsearch 账号或任何运行数据。SHA-256 只能发现传输损坏，不能证明提供方身份；应通过可信渠道核对包来源和提交号。

## 3. 接收端：镜像一键安装

### 3.1 校验并解压

把两个文件放在同一目录，进入该目录：

```bash
shasum -a 256 -c pda-horizon-fusion-arm64.tar.gz.sha256
```

```bash
mkdir -p horizon-install
```

```bash
tar -xzf pda-horizon-fusion-arm64.tar.gz -C horizon-install
```

```bash
cd horizon-install/pda-horizon-fusion-arm64
```

解压后的目录应包含 `compose.yaml`、`deploy/`、`docs/`、`install.sh`、`images.tar` 和 `images.json`。如果 `images.json` 或 `images.tar` 缺失，不要继续启动。

### 3.2 一键启动

```bash
./install.sh --images .
```

也可以在包含 `images.json` 的目录直接运行 `./install.sh`，脚本会自动识别镜像模式。

脚本会检查 Node、Docker 和 Compose，核对 `images.json` 与 `images.tar`，导入镜像，执行 `node deploy/local.mjs --images .`，然后轮询 `/api/health`。成功时输出：

```text
安装完成。
Horizon：http://127.0.0.1:18081/login
首次安装账号：admin / admin（仅本机演示；已有状态时沿用原账号）
```

全新安装会在 `.m0/fusion/` 生成管理员账号哈希和接入凭据，权限为 `0600`；正常重启和升级沿用，不会重置。首次登录后请按第 5 节验收。

### 3.3 修改端口或并存实例

```bash
./install.sh --images . --port 18082
```

需要第二套实例时：

```bash
PDA_HORIZON_INSTANCE=qa \
PDA_HORIZON_HORIZON_PORT=18082 \
PDA_HORIZON_OAP_PORT=12802 \
PDA_HORIZON_FIXTURE_PORT=18082 \
PDA_HORIZON_INGEST_PORT=18085 \
./install.sh --images .
```

实例名只能包含小写字母、数字和连字符，最多 20 字符。不同实例必须使用不同端口，不要共用 `.m0/fusion-<实例>` 状态目录。

## 4. 源码一键安装（已检出部署仓）

如果还没有任何代码，用第 0 节的从零安装。本节适用于已经检出部署仓、只想重新构建或指定本地 Horizon 检出的情况。

### 4.1 准备部署仓

```bash
git clone '<部署仓地址>' pda-horizon-fusion
```

```bash
cd pda-horizon-fusion
```

```bash
git checkout --detach '<40 位部署仓提交>'
```

### 4.2 设置 Horizon 来源

使用 Git 地址：

```bash
export PDA_HORIZON_REPO='https://github.com/<账号>/skywalking-horizon-ui-pda.git'
export PDA_HORIZON_REF='<40 位 Horizon 提交>'
```

或使用已有的可信本地检出；两者只能设置一个：

```bash
unset PDA_HORIZON_REPO
export PDA_HORIZON_CHECKOUT='/绝对路径/skywalking-horizon-ui-pda'
export PDA_HORIZON_REF='<40 位 Horizon 提交>'
```

### 4.3 一键构建并启动

```bash
./install.sh --source
```

脚本先检查部署仓提交，再构建 Horizon 镜像，最后构建其余镜像并启动，健康检查通过后输出登录地址。构建需要访问 Git、npm、Maven 和镜像仓库，首次执行时间取决于网络和机器性能。

## 5. 首次登录与验收

1. 打开 `http://127.0.0.1:18081/login`，使用 `admin / admin` 登录。
2. 打开 **管理 → 层级仪表板**，确认显示“已从 OAP 同步”并能进入编辑模式。若被阻断，检查 OAP 管理端 `/ui-management/templates` 是否可达；`live` 模式不会自动回退内置模板。
3. 打开 **运维 → 日志规则**，确认评估引擎状态。添加 Elasticsearch 数据源后，可在 **日志检索** 预填规则草稿，再到 **日志规则** 保存、回测和发布。
4. 打开 **运维 → 诊断任务** 和 **管理 → 诊断审计**，确认状态目录可用。编译并运行 [Java 定时任务样例](../examples/java-scheduled-job/README.md)，可按样例说明验证日志检索和纯日志诊断。
5. 需要接入业务 Agent 时，打开 **管理 → 采集 → Agent 部署**，选择 VM 或 Docker 首装；已登记容器换版还需要部署方启动宿主执行器并维护批准清单。

## 6. 日常操作

```bash
node deploy/local.mjs stop
```

停止服务但保留容器和数据卷；再次运行相同的 `./install.sh --images .` 或 `./install.sh --source` 即可恢复。升级时先停止，再用新版本安装包执行同一命令；已有 `.m0/fusion` 和管理员账号会保留。

需要回到上一版本时，保留上一版安装包，停止当前服务后重新解压并启动；不要手工删除数据卷或 `.m0/fusion`，否则会丢失账号、规则和诊断历史。

## 7. 故障排查

| 现象 | 先检查 |
| --- | --- |
| `install.sh` 提示 Node 版本不满足 | `node --version`，必须为 24.7 或更新的 24.x。 |
| 提示 Docker 服务端不可用 | Docker 是否启动、当前 context 是否指向本机 Unix socket。 |
| 提示镜像目录缺少 `images.json` 或 `images.tar` | 解压是否完整；不要在压缩包内部直接运行脚本。 |
| 提示部署仓有未提交改动 | 构建机必须使用干净提交；先提交或还原 `compose.yaml`、`deploy/`、`docs/`、`install.sh` 和构建源码。 |
| 健康检查超时 | `docker ps -a --filter label=com.docker.compose.project` 查看容器；确认端口未被占用，查看 `docker compose logs horizon`。 |
| 登录失败 | 确认使用 `127.0.0.1:18081` 访问；已有状态时沿用原账号，不会恢复 `admin / admin`。不要清空 `.m0/fusion`。 |
| 仪表板被阻断 | OAP 管理端模板接口不可达；`live` 模式按设计不回退，OAP 10 才使用 `HORIZON_TEMPLATES_MODE=readonly`。 |

## 8. 安全边界

- 所有服务默认只绑定 `127.0.0.1`；这是本机合成数据验收环境，不应直接暴露到共享网络或生产环境。
- `admin / admin` 只用于首次本机登录；对外部署必须替换账号、启用 TLS 并配置正式认证。
- 安装包不包含模型密钥、Elasticsearch 账号、接入令牌、管理员哈希、私有名单或运行数据。
- SHA-256 只用于完整性校验；交付前应通过可信渠道核对包、平台和两个 Git 提交号。
