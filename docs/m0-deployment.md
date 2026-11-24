# M0 本地监控部署与运维

本文覆盖从 Git 克隆到启动、升级、备份和故障处理的完整流程，面向本机隔离环境的运维人员。真实苍穹应用、真实模型供应商和多实例部署不在本版范围。

## 1. 前置条件

- 本地 Docker，且当前 context 指向本机 Unix socket；远程或共享 Docker 会被脚本拒绝。
- Docker Compose v2（脚本使用 `docker compose` 子命令）和 Git。
- Node.js 24.7 或更新版本。
- 端口 `18080`、`18081`、`12800` 空闲。并行运行第二套时改用其他端口和项目名。

```bash
docker version
docker compose version
node --version
```

## 2. 获取代码与构建镜像

```bash
git clone <本仓库地址> pda-m0
cd pda-m0
node deploy/horizon-source.mjs
```

`deploy/horizon-source.mjs` 的行为：

- 未检出时，把 `https://github.com/quejianxin/skywalking-horizon-ui.git` 克隆到 `.m0/horizon-source`。
- 已检出且没有未提交改动时，拉取 `PDA_HORIZON_REF`（默认 `feature/pda-ai-settings`）并切换到该提交；有未提交改动会拒绝覆盖。
- 用 Docker 构建镜像 `pda-horizon-ui:local`，并打印实际使用的提交号。

可覆盖的变量：`PDA_HORIZON_REPO`、`PDA_HORIZON_REF`、`PDA_HORIZON_IMAGE`。生产与复现必须固定 `PDA_HORIZON_REF` 为经过验证的完整提交号，而不是移动分支；当前已验证提交为 `59a515519220d854a1ca1f6bec1961040c1b7758`。

## 3. 首次启动

首次启动提供管理员口令（至少 12 个字符）。脚本只保存 Argon2id 哈希，口令本身不落盘：

```bash
PDA_M0_ADMIN_PASSWORD='<独立口令>' node deploy/local.mjs
```

需要从管理页配置 AI 助手时，同时提供部署方批准的出站目标：

```bash
PDA_M0_ADMIN_PASSWORD='<独立口令>' \
PDA_M0_AI_ALLOWED_BASE_URLS='https://models.example.com/v1' \
PDA_M0_AI_ALLOWED_BEDROCK_REGIONS='us-east-1,us-west-2' \
node deploy/local.mjs
```

脚本会：

1. 检查同名 Docker 项目是否已在其他目录运行；是则拒绝启动，不覆盖已有容器。
2. 生成或沿用管理员哈希，并把管理员哈希与出站名单写入 `.m0/deployment.env`（权限 `0600`）。
3. 执行 `docker compose up -d --build`，等待全部容器健康。

首次运行会下载 OAP、BanyanDB 等镜像并构建模拟业务镜像，需要网络和数分钟时间。此后重启可省略 `PDA_M0_ADMIN_PASSWORD`，脚本沿用已保存的哈希。

| 变量 | 默认值 | 说明 |
| --- | --- | --- |
| `PDA_M0_PROJECT` | `pda-m0` | Compose 项目名，也决定数据卷前缀 |
| `PDA_M0_ADMIN_USER` | `admin` | 管理员账号；改名须同时提供新口令 |
| `PDA_M0_ADMIN_PASSWORD` | 无 | 首次启动必填；之后仅更换时提供 |
| `PDA_M0_HORIZON_PORT` | `18081` | Horizon 宿主机端口 |
| `PDA_M0_WEB_PORT` | `18080` | 模拟业务入口端口 |
| `PDA_M0_OAP_PORT` | `12800` | OAP 查询端口 |
| `PDA_M0_AI_ALLOWED_BASE_URLS` | 空 | 允许保存的模型端点（OpenAI 兼容地址或 Anthropic 网关），逗号分隔 |
| `PDA_M0_AI_ALLOWED_BEDROCK_REGIONS` | 空 | 允许保存的 Bedrock 区域，逗号分隔 |
| `PDA_HORIZON_IMAGE` | `pda-horizon-ui:local` | Compose 使用的 Horizon 镜像 |

## 4. 访问与验证

- Horizon：`http://127.0.0.1:18081`，用管理员账号登录。
- 模拟业务：`http://127.0.0.1:18080/orders/audit?delayMs=1237`，响应头 `X-Trace-Id` 为链路 ID。
- OAP 健康：`http://127.0.0.1:12800/healthcheck`。

生成一条链路后，在 Horizon 的 **Trace inspect → Trace ID** 查询该 ID，应看到 `GET:/orders/audit` 与 `GET:/internal/audit` 两段调用。接口级验收见 `tests/m0_smoke.py`，浏览器验收见 `tests/m0_horizon.cjs`。

## 5. AI 助手配置

入口：**Admin → AI assistant**（中文界面为 **管理 → AI 助手**）。页面需要 `ai-settings:read` 查看，`ai-settings:write` 修改；仅拥有其他管理权限不会自动获得这两项。

保存规则：

- 开关、提供方、模型、地址或区域、密钥保存在 Horizon 数据卷中的 `/data/ai-settings.json`，权限 `0600`。
- 提供方支持 `openai-compatible`（OpenAI、DeepSeek、本地模型或网关）、`bedrock` 和 `anthropic`。选择 `anthropic` 时基础地址可留空，留空即调用 Anthropic 官方端点；填写地址则表示自建网关，同样受出站名单约束。
- 保存后当前进程立即生效，无需重启容器；单实例生效，多实例共享同一文件不在本版范围。
- 地址必须是无用户信息、查询参数和片段的 http(s) 完整端点，且必须已列入 `PDA_M0_AI_ALLOWED_BASE_URLS`；Bedrock 区域必须已列入 `PDA_M0_AI_ALLOWED_BEDROCK_REGIONS`。名单为空时无法保存。
- 名单只在进程启动时读取，修改后执行 `docker compose restart horizon`（或重新运行 `node deploy/local.mjs`）。
- 页面永远不回显密钥；目标未变时密钥留空表示保留，目标变更后留空会清除旧密钥。清除密钥是显式操作。
- 设置文件不存在时，助理从关闭且无密钥的状态开始，不继承环境变量中的旧密钥。设置文件损坏、权限过宽或字段不合法时 Horizon 拒绝启动，以免恢复旧密钥。

真实模型供应商的出站连通性和回答质量未验证；未获批准的地址会被服务端拒绝，页面隐藏或禁用控件只是体验层，服务端权限才是边界。

## 6. 停止、重启与升级

```bash
docker compose stop
```

```bash
node deploy/local.mjs
```

升级 Horizon：

1. 选定并验证新的 Horizon 提交。
2. `PDA_HORIZON_REF=<提交> node deploy/horizon-source.mjs`。
3. `node deploy/local.mjs`。

数据卷保留，AI 设置和管理员哈希不受升级影响。更换管理员：

```bash
PDA_M0_ADMIN_PASSWORD='<新口令>' node deploy/local.mjs
```

## 7. 数据卷与备份

| 卷 | 内容 | 是否含敏感信息 |
| --- | --- | --- |
| `<项目名>_observability` | BanyanDB 观测数据 | 合成业务数据 |
| `<项目名>_horizon-data` | AI 设置文件（含明文密钥） | 是 |

备份 AI 设置：

```bash
docker run --rm -v pda-m0_horizon-data:/data -v "$PWD/.m0/backup:/backup" alpine cp /data/ai-settings.json /backup/
```

恢复时把文件放回卷内，所有者设为 Horizon 服务账户、权限设为 `0600` 后再启动。备份文件含明文密钥，须按凭据管理。丢失 `horizon-data` 后管理页从空配置开始，需要重新填写密钥；旧 `.m0/ai.env` 不会被自动迁移。

## 8. 日志与排障

```bash
docker compose ps
docker compose logs --tail=200 horizon
docker compose logs --tail=200 oap
```

- 页面可登录但 AI 管理页提示只读：检查容器环境是否设置了 `HORIZON_AI_SETTINGS_FILE`。
- 保存提示地址未获批准：把完整端点加入 `PDA_M0_AI_ALLOWED_BASE_URLS` 后重启 Horizon；Bedrock 同理检查区域名单。
- Horizon 启动失败并提示设置文件非法：不要删除卷，先从备份恢复合法文件；或确认放弃旧密钥后，删除 `/data/ai-settings.json` 再启动。
- 端口被占用：停止占用进程，或换用其他 `PDA_M0_*_PORT` 与 `PDA_M0_PROJECT`。
- 容器一直不健康：首次启动需要下载镜像与依赖，确认本机网络后重试；`docker compose logs` 会给出具体服务。

## 9. 安全边界

- 所有宿主机端口只绑定 `127.0.0.1`；不要改绑到共享或生产网络。
- OAP 查询端口没有登录校验；Horizon 是唯一带认证的入口，且默认禁用 MCP。
- 模拟数据库使用临时存储和 `trust` 认证，仅用于本机验收，不要接入真实数据。
- 管理页保存的模型地址受部署名单约束；不要用通配或短前缀放行整个域，按需列出完整端点。
- 无法验证的项（真实苍穹、真实模型供应商、多实例、生产性能）保持 `NOT_RUN`，不要用本地合成结果代替验收。
