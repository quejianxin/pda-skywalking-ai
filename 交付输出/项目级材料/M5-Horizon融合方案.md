# M5 方案：诊断能力融入 Horizon，补齐模板、告警、日志与授权

日期：2026-11-25。状态：P0 已完成；P1 已按「SkyWalking 优先」收敛并完成；P2 核心功能已实现并完成本地联调；P3、P4 尚未完成。
范围：本地 Docker 演示栈（SkyWalking OAP 11.1.0 + BanyanDB 0.11.2 + Horizon fork）。真实苍穹 7.0、真实模型供应商与生产环境仍不纳入本方案验收。

### 实施状态（2026-11-25）

| 阶段 | 状态 | 实况 |
| --- | --- | --- |
| P0 模板默认 live、AI 设置修复 | 已完成 | `compose.yaml` 默认 `live` 并放行 DeepSeek 端点；AI 保存 400 已修复：错误响应列出已批准地址并说明加入名单的方法，本机名单默认含 `https://api.deepseek.com` |
| P1 诊断融入 Horizon | 已完成（范围收敛） | 按「SkyWalking 已有能力为主」的定调，不迁移 13 页管理台；诊断只补 OAP 未计算的部分，做成原生 Trace 详情与 Trace 浮层内的只读「Diagnosis」面板（规则结论、SQL 聚合、锁、异步、线程），经 Horizon BFF 代理，受 `diagnosis:read` 控制。已用隔离容器对真实 OAP + 真实诊断服务实测：面板数据来自真实接口，缺权限角色既无按钮、直调接口 403 |
| P2 日志数据源、正则检索、日志串联链路 | 核心功能已实现，本地联调通过 | 在 Horizon 管理 Elasticsearch 数据源，按受限 SLS 子集检索，按当前页 Trace ID 关联 OAP。10 条合成日志中，6 条已关联、3 条无 Trace ID、1 个 ID 未找到；可打开原生 Trace 瀑布。生产 Elasticsearch 未验收 |
| P3 告警规则前端新增 | 未开始 | 原生告警查看不变；规则编辑与热生效尚未实现 |
| P4 授权细化、审计、租户 | 部分落地 | `diagnosis:read`、`log-source:read`、`log-source:write` 已接入角色管理；逐次检索与配置变更审计、租户映射和完整权限回归尚未完成 |

下文 §2 记录方案编制时的现状；§5.2 的 13 页迁移已被上述 P1 收敛取代。§5.3–§5.4 和 §6 保留原方案草案，P2 实际部署与权限以 [本地部署与运维手册](../../docs/m0-runbook.md) 为准。当前通过 Trace ID 打开整条原生 Trace，不做日志到单个 Span 的猜测匹配，也不另建一套瀑布；逐次检索审计、实体筛选和精确 Span 定位未交付。

## 1. 问题与目标

当前实现把诊断能力做成了独立服务与独立 13 页管理台（`http://127.0.0.1:18084/`），与 Horizon 的入口、视觉、登录和权限体系分离。用户要求：

1. 所有功能不是一个独立站点，而是融入 SkyWalking / Horizon，统一入口、统一风格、统一授权。
2. AI 助手保存不应报错（当前 `PUT /api/admin/ai-settings` 返回 400）。
3. 仪表板模板的配置界面默认可用（layer / overview / alert / 3D 模板读写）。
4. 告警规则支持前端手工新增、修改、删除。
5. 日志查询增加 Elasticsearch 数据源配置，并支持正则检索（参考阿里云 SLS）。
6. 能按日志关键字把整条链路串起来：日志涉及 MQ 就关联 MQ Span，涉及数据就关联数据库 Span。
7. 新增能力要能前端添加条件，并按角色在前端授权。

目标状态：浏览器只访问 `http://127.0.0.1:18081`；所有页面在 Horizon 侧边栏内，使用同一套设计令牌与 i18n；新增页面和写操作受 Horizon 角色/verb 控制；诊断服务退居内部后端，不再对外提供独立 UI。

## 2. 现状盘点

| 对象 | 现状 | 与本方案的关系 |
| --- | --- | --- |
| Horizon | 本地分支 `quejianxin/skywalking-horizon-ui`，提交 `59a5155`，镜像 `pda-horizon-ui:local`，端口 18081；自带登录、RBAC、审计、菜单、13 个管理页 | 作为唯一前端入口，新增页面与 verb |
| OAP | 11.1.0 官方镜像，BanyanDB 存储；提供 `/ui-management/templates*` 与 `/status/alarm/*` 管理接口 | 模板 live 模式与告警规则改造的落点 |
| diagnosis-service | Spring Boot 3.3.5，端口 18084，13 页静态管理台，56 个单元测试；只读 OAP/证据接入，内存态 | 保留为内部诊断引擎，由 Horizon BFF 代理 |
| 模板模式 | `compose.yaml` 固定 `HORIZON_TEMPLATES_MODE: readonly`；Horizon 默认值为 `live` | 改为 `live` 即可启用配置界面 |
| AI 设置 | Horizon 自带管理页；保存地址必须在 `HORIZON_AI_ALLOWED_BASE_URLS` 名单内；本机默认名单为空 | 当前 400 的直接原因 |
| 告警规则 | Horizon 仅只读展示 OAP `/status/alarm/*`；verb `alarm-rule:write` 已存在但无写接口 | 需要补 OAP 侧写接口 |
| 日志 | Horizon `layer/logs` 走 OAP `queryLogs`，支持内容关键字 AND 过滤，不支持正则；无 ES 直查 | 新增日志数据源与检索页 |
| 授权 | Horizon roles/verbs + 管理页；诊断服务另有 `PDA_DIAG_TOKENS` | 新功能统一走 Horizon verb |

### 2.1 AI 设置 400 的直接原因

截图中的错误是部署方白名单校验，不是表单或密钥问题：

- Horizon 只允许保存 `HORIZON_AI_ALLOWED_BASE_URLS` 名单内的地址；本机 `compose.yaml` 将该变量映射为 `PDA_M0_AI_ALLOWED_BASE_URLS`，默认空。
- 截图填写的 `https://platform.deepseek.com` 是 DeepSeek 控制台域名，不是 OpenAI 兼容 API 地址；官方 API 基础地址是 `https://api.deepseek.com`（也可带 `/v1`）。
- 模型名 `deepseek-flash` 不是 DeepSeek 官方 API 的常用模型标识，需按供应商实际模型填写。

立即解除（不改代码，名单会写入 `.m0/horizon.env` 并在下次启动沿用）：

```bash
PDA_M0_AI_ALLOWED_BASE_URLS='https://api.deepseek.com' node deploy/local.mjs
```

然后在页面填写：提供方 `openai-compatible`，基础地址 `https://api.deepseek.com`，模型按供应商实际值，API 密钥填有效密钥。

产品侧仍需修复两点：错误提示应直接列出已批准名单与「如何加入名单」；本机演示栈是否默认放行 DeepSeek 端点需在 P0 决策（见 §9）。

## 3. 总体架构

```mermaid
flowchart LR
    U[浏览器] -->|18081| H[Horizon UI]
    H -->|/api/*| B[Horizon BFF]
    B -->|GraphQL / admin REST| O[OAP 11.1]
    B -->|/api/diag/* 内部令牌| D[diagnosis-service]
    B -->|_search 只读| E[(Elasticsearch 可选)]
    O --> S[(BanyanDB)]
    D -->|查询| O
    D -->|证据查询| I[证据接入服务]
    B -->|模板/告警规则写| O
```

原则：

- 浏览器只认 Horizon 一个源，不再提供 18084 页面；诊断服务端口改为仅容器网络可达（过渡期可保留回环绑定）。
- Horizon BFF 是唯一 HTTP 边界：鉴权、verb 校验、审计、限流都在 BFF 完成；诊断服务与 ES 凭据都不下发浏览器。
- OAP 仍是链路与指标的唯一事实源；ES 只作为日志的附加只读数据源，不替代 OAP 存储。

## 4. 关键决策

| 编号 | 决策 | 推荐 | 备选与代价 |
| --- | --- | --- | --- |
| D1 | 诊断功能如何融入 Horizon | Horizon 页面 + BFF 代理现有 Java 诊断服务 | 重写成 TypeScript BFF：成本高、丢失 56 个测试与成熟规则引擎，不推荐；iframe 嵌入：风格/导航/鉴权割裂，不采用 |
| D2 | 模板模式 | 默认 `live` | `readonly` 作为无模板管理能力环境的降级；live 下存储不可达时页面按 Horizon 契约阻断并显示连接横幅，不用内置模板冒充 |
| D3 | 告警规则写入口 | 扩展 OAP admin REST + Horizon 编辑器 | BFF 自研规则引擎：无需改 OAP，但告警语义/静默/钩子与 SkyWalking 分叉，只作为备选 |
| D4 | 日志数据源 | OAP 日志为主，ES 作为可选附加只读源 | 整套存储切 ES：改动大、影响现有 BanyanDB 验收，不推荐 |
| D5 | 授权 | 复用 Horizon roles/verbs，新增 `diag:*` 等 verb | 继续用诊断服务自有令牌：双套权限，与「前端授权」目标冲突 |
| D6 | 租户 | P1 单租户，P4 再引入可选 tenant 声明 | 立即做多租户：需要 Horizon 用户模型、LDAP 映射与现有 diagnosis 租户对齐，延后 |

## 5. 详细设计

### 5.1 P0：模板默认开启与 AI 设置修复

**模板**

- `compose.yaml`：`HORIZON_TEMPLATES_MODE: ${PDA_M0_TEMPLATES_MODE:-live}`，默认 `live`，保留环境变量切回 `readonly`。
- OAP 11.1 已具备 `/ui-management/templates*` 与 BanyanDB `UITemplateManagementDAO`，live 模式可读写；Horizon 启动时把内置模板播种进 OAP，之后以 OAP 存储为准。
- 验收：在 Horizon 管理页修改 layer 模板并保存，刷新与重启后仍生效；临时停 OAP 后管理页进入阻断态并显示连接横幅，恢复后自动可写。
- 文档同步：运维手册第 5、17 节与 README 的模板说明改为 live 优先。

**AI 设置**

- P0 增加两处体验修复：BFF 400 响应体附带 `approvedBaseUrls` 列表；管理页在名单为空时显示「本机演示栈如何放行」的操作提示，而不是只显示错误码。
- 本机默认是否放行 `https://api.deepseek.com` 见 §9 决策项；无论默认值如何，都保留空名单即拒绝的安全语义。
- 验收：保存成功返回 200；`GET /api/admin/ai-settings` 不回显密钥；重启后配置保留；名单外地址仍返回 400。

### 5.2 P1：Horizon 内的诊断页面

**BFF**

- 新增 `apps/bff/src/client/diag.ts`：唯一访问诊断服务的客户端，带超时、错误封装、内部服务令牌。
- 新增 `apps/bff/src/http/query/diag.ts`、`apps/bff/src/http/admin/diag.ts`，路由前缀 `/api/diag/*`，逐条映射现有诊断接口。
- 配置项：`HORIZON_DIAG_URL`（默认 `http://diagnosis:8080`）、`HORIZON_DIAG_TOKEN`（仅环境变量）、超时与响应体上限。
- 鉴权：所有路由经 `requireAuth`；读用 `diag:read`，写用 `diag:write`，治理与令牌操作用 `diag:admin`。

**UI**

- 新增 `apps/ui/src/features/diagnosis/`，按现有 feature 结构组织；页面迁入 Horizon 侧边栏 Operate 分组，不新开浏览器地址。
- 页面清单（对应现有 13 页）：诊断总览、故障分析、关系图（瀑布/SQL/锁/异步/线程）、Agent 灰度、采集策略、数据接入、模型与路由、Prompt/工具、知识库与评测、告警、审计、系统管理、证据校验。
- 使用 Horizon 设计令牌、`components/primitives`、图表包装组件；中文文案进 `zh-CN` 目录，英文为源。
- 原 `src/diagnosis-service/src/main/resources/static/` 在页面验收通过后删除；`18084` 端口不再发布，调用方只走 BFF。
- 验收：13 页全部可从 18081 打开；无控制台错误；同一操作在诊断服务与 Horizon 页面结果一致；旧地址按「不做自动跳转」约定返回 404 并在变更日志中说明。

### 5.3 P2：日志数据源与正则检索

**数据源配置**

- 新增 Horizon 管理页「日志数据源」，verb：`log-source:read` / `log-source:write`。
- 字段：名称、地址（http/https，禁止 userinfo/query/fragment）、索引模式、时间字段、认证方式（无 / Basic / API Key）、TLS 校验开关、默认时间窗、最大返回行数。
- 存储：`/data/log-datasources.json`（0600，与 AI 设置同一卷），密钥只写不读；接口返回 `hasCredential`，不回显明文。
- 连接测试：`GET /_cluster/health` 与一次最小 `_search`，失败返回可操作原因。
- 只允许读操作：客户端仅实现 `_search` / `_msearch` / `_cluster/health`，拒绝写入、脚本、删除。

**查询语法（SLS 子集）**

| 语法 | 示例 | 语义 |
| --- | --- | --- |
| 全文 | `timeout` | 在默认内容字段做 match |
| 字段等值 | `level:ERROR` | term/match |
| 通配 | `service:order*` | wildcard，禁止前导 `*` |
| 正则 | `message:/timeout\|reset/` | ES `regexp`，仅对单字段 |
| 布尔 | `level:ERROR AND NOT service:health` | bool must/must_not，支持括号 |

**安全上限**：正则长度 ≤ 256，禁止 `.*` 前导，`max_determinized_states` 10,000，查询超时 2 秒，`terminate_after` 与返回行数上限；解析失败返回 400 并指出位置；每次查询写审计（用户、数据源、耗时、命中数，不记录完整语句）。

**页面**：新增「日志检索」页，支持数据源选择、时间范围、查询框、字段侧栏、结果分页；无 ES 数据源时提示可回退到 OAP 关键字查询，并明确标注能力差异（OAP 不支持正则）。

### 5.4 P2：日志关键字串联链路

- 数据前提：日志记录带 `traceId`（SkyWalking 日志采集自动关联 Trace 上下文；ES 数据源可配置 traceId 字段名，默认 `traceId`、`trace_id`）。
- 新增 `POST /api/logs/trace-link`：入参为查询条件与数据源；流程为「检索日志 → 汇总 traceId → 按 traceId 查 OAP → 按 Span 分类 → 返回分组」。
- 分类规则：MQ（KAFKA/ROCKETMQ/RABBITMQ/PULSAR）、数据库（JDBC 及具体数据库组件）、RPC（HTTP/gRPC/Dubbo）、其他；同时保留 `peer` 目标用于展示「关联到哪个 MQ/数据库」。
- 响应结构：`logs[]`、`traces[]`（traceId、瀑布、耗时、错误标记）、`entities{ mq[], db[], rpc[], http[] }`、`linkedCount`、`unlinkedCount`、`reason`。
- UI：左侧日志列表，右侧链路瀑布；顶部实体芯片（MQ / 数据库 / RPC）可筛选；点击日志行定位对应 Span。
- 诚实边界：日志没有 traceId 时不做猜测关联；只显示「未关联 Trace」与原因。需要「时间窗 + 服务」近似关联时单独评估，不默认开启。

### 5.5 P3：告警规则前端新增

**OAP 侧（推荐）**

- 在 `oap-server/server-admin/status` 增加 Armeria REST：`GET/POST/PUT/DELETE /status/alarm/rules`；请求体为 SkyWalking 规则结构，复用 `RulesReader` 解析与校验，调用 `AlarmRulesWatcher.notify(Rules)` 热生效。
- 持久化：写入 `SW_ALARM_RULES_DIR`（默认 `/skywalking/alarm-rules/`）下的独立 YAML，原子替换；启动时合并加载。非法规则整单拒绝，不部分生效。
- 校验：规则名唯一、表达式可由 MQE 解析、指标存在、周期/阈值类型合法；返回逐字段错误。
- 安全：管理端口只在容器网络内；不把 webhook 密钥存进规则，密钥只允许引用已有环境变量（与诊断服务密钥引用一致）。

**Horizon 侧**

- 新增「告警规则」编辑页，使用现有 verb `alarm-rule:read` / `alarm-rule:write`；支持列表、创建、编辑、启停、删除、表达式校验与试算。
- 告警列表保持只读（Horizon 既有约定：恢复由后端自动完成，不做确认/关闭/静默）。
- 若 OAP 改造不被接受，备选为 BFF 自研 MQE 规则引擎；该方案需要单独评估告警语义一致性与维护成本，不作为首选。

### 5.6 P4：前端授权与审计

- 新增 verb：`diag:read`、`diag:write`、`diag:admin`、`log-source:read`、`log-source:write`；日志查询复用 `logs:read`，告警规则复用 `alarm-rule:*`。
- 在 `apps/bff/src/rbac/verbs.ts`、路由策略、内置角色中登记；角色管理页自动出现新 verb，可在前端给角色勾选授权。
- 每个写接口在 BFF 强制校验 verb，不能只靠前端隐藏按钮；未授权返回 403，未登录返回 401。
- 审计：写操作（模板、告警规则、日志数据源、诊断治理）记录主体、角色、路径、状态码、耗时；不记录密钥与完整日志内容。
- 租户：P1 固定本机租户；P4 评估在 Horizon 本地用户/LDAP 映射中加入可选 `tenant`，与诊断服务租户对齐。

## 6. 接口草案

| 方法 | 路径 | 权限 | 说明 |
| --- | --- | --- | --- |
| GET | `/api/diag/health` | `diag:read` | 诊断引擎健康 |
| GET | `/api/diag/traces/:traceId/waterfall` | `diag:read` | 瀑布与关系图 |
| POST | `/api/diag/analysis/runs` | `diag:write` | 异步诊断任务 |
| GET | `/api/diag/gov/audit` | `diag:admin` | 诊断审计 |
| GET/POST/PUT/DELETE | `/api/admin/log-sources` | `log-source:read/write` | 日志数据源 |
| POST | `/api/logs/search` | `logs:read` | ES 正则检索 |
| POST | `/api/logs/trace-link` | `logs:read` | 日志串联链路 |
| GET/POST/PUT/DELETE | `/api/admin/alarm-rules` | `alarm-rule:*` | 告警规则管理 |
| POST | `/api/admin/alarm-rules/validate` | `alarm-rule:read` | 表达式校验/试算 |

## 7. 分阶段实施

| 阶段 | 内容 | 完成标准 | 预估 |
| --- | --- | --- | --- |
| P0 | AI 设置 400 修复与提示；模板默认 live；文档同步 | 保存 200、模板编辑重启后保留 | 1–2 天 |
| P1 | BFF 代理 + 13 页迁入 Horizon + 新 verb + 下线独立台 | 18081 内完成全部现有操作，RBAC 通过 | 1–2 周 |
| P2 | ES 数据源、正则检索、日志串联链路 | 合成日志可检索、可关联 MQ/DB Span | 1–2 周 |
| P3 | OAP 告警规则 CRUD + Horizon 编辑页 | 前端新增规则热生效并触发告警 | 2–3 周 |
| P4 | 授权细化、审计、租户评估、回归与文档 | 全量回归 + 权限矩阵验收 | 1 周 |

P0 与 P1 可并行准备；P2 依赖 P1 的 BFF 与菜单；P3 依赖自建 OAP 镜像与镜像发布流程。

## 8. 验证计划

- 模板：编辑 layer/overview/alert/3D 模板，重启后仍生效；停 OAP 时阻断态与横幅；恢复后继续可写。
- AI：名单内保存 200、名单外 400；密钥不回显；重启保留。
- 诊断：13 页逐页对照现有接口结果；viewer 只读、operator 可写、未登录 401、越权 403。
- 日志：构造含 `ERROR`、`timeout`、MQ、SQL 的日志与 Trace；正则命中子集；非法正则 400；ES 不可达显示数据源错误而不影响 OAP 页面。
- 串联：日志→Trace→MQ/DB 分组与合成链路一致；无 traceId 日志显示未关联。
- 告警：前端创建规则→`/status/alarm/rules` 可见→合成指标触发→告警列表出现；非法表达式被拒绝。
- 全部验证使用合成数据与本地容器；真实苍穹、真实 ES 集群、真实模型供应商仍标 `NOT_RUN`。

## 9. 待确认决策

| 编号 | 问题 | 推荐默认 |
| --- | --- | --- |
| Q1 | 诊断服务保留为内部 Java 后端，还是重写进 Horizon BFF？ | 保留内部后端，BFF 代理 |
| Q2 | 告警规则是否允许改造 OAP（需要自建 OAP 镜像，首次构建较慢）？ | 改造 OAP；不接受则退到 BFF 自研引擎 |
| Q3 | 本机演示栈是否默认放行 `https://api.deepseek.com`？ | 默认放行该单一地址，仍可通过环境变量清空 |
| Q4 | ES 作为新增只读数据源，还是把整套存储切到 ES？ | 新增只读数据源，保留 BanyanDB |
| Q5 | 是否需要在 Horizon 用户模型中加入租户字段？ | P4 再评估，P1 单租户 |

未确认项按推荐默认继续；涉及安全默认值的 Q3 与涉及 OAP 镜像构建的 Q2 需要在实施前明确。

## 10. 风险与限制

- Horizon 与 OAP 都是 fork：上游合并、许可证头、版本来回漂移会持续产生维护成本；每次改动需跑 `license-eye` 与现有测试。
- 自建 OAP 镜像体积大、构建慢；需要固定提交号并纳入发布清单。
- ES 直查绕开 OAP 治理，日志留存与字段映射由部署方负责；正则查询有资源消耗风险，必须保留上限。
- live 模板模式写入 OAP 存储，验收需使用独立 Docker 项目名，避免污染现有数据卷。
- 诊断服务仍为独立进程，「一个镜像」不等于「一个进程」；若要求单二进制，需要另立重写项目。
- 真实苍穹 7.0、真实 ES 集群、真实模型供应商连通性与告警钩子未验证，均标 `NOT_RUN`。
