# 金蝶云苍穹 7.0 性能诊断增强 · SkyWalking Horizon

Horizon 是唯一的运维控制台。原有的指标、拓扑、日志、Trace、剖析、告警、仪表板模板和 AI 助手继续使用 SkyWalking 的原生入口；新增的日志关联、业务证据诊断、任务、采集状态、审批和审计共用 Horizon 登录与权限。不需要启动另一套诊断台或配置台。

## 本机部署

需要本机 Docker、Docker Compose 和 Node.js 24.7 或更新的 24.x 版本。目标机为空时，安装 Docker 和 Node 后执行：

```bash
curl -fsSL https://raw.githubusercontent.com/quejianxin/pda-skywalking-ai/main/install.sh | bash
```

也可以直接下载脚本再执行：

| 脚本 | 用途 | 下载 |
| --- | --- | --- |
| `install.sh` | 从零安装，或解压镜像包后安装 | [GitHub](https://github.com/quejianxin/pda-skywalking-ai/blob/main/install.sh) · [raw](https://raw.githubusercontent.com/quejianxin/pda-skywalking-ai/main/install.sh) |
| `build-images.sh` | 生产端构建并导出镜像安装包 | [GitHub](https://github.com/quejianxin/pda-skywalking-ai/blob/main/build-images.sh) · [raw](https://raw.githubusercontent.com/quejianxin/pda-skywalking-ai/main/build-images.sh) |

```bash
curl -fsSLO https://raw.githubusercontent.com/quejianxin/pda-skywalking-ai/main/install.sh
chmod +x install.sh
./install.sh
```

完整安装步骤见[安装手册](docs/install.md)，日常运维见[部署与运维手册](docs/m0-runbook.md)。

| 方式 | 操作 |
| --- | --- |
| [离线归档](docs/m0-runbook.md#2-从离线归档部署) | 校验并解压部署包，在解压后的目录执行 `./install.sh --images .`。启动器导入镜像，不拉取、不构建。 |
| [Git 源码](docs/m0-runbook.md#3-从-git-构建并部署) | 检出部署仓和 Horizon fork 的配套提交，运行 `./install.sh --source`；默认 live 模板、持久诊断目录和 `admin / admin`。 |
| [一键安装](docs/install.md) | 镜像包解压后运行 `./install.sh --images .`；生产端用 `./build-images.sh --build` 生成带校验和的安装包。 |

打开 [Horizon](http://127.0.0.1:18081)。**源码与离线归档的全新本机安装都自动预置管理员 `admin`，初始口令为 `admin`**；无需另建用户。正常重启沿用已保存的账号和口令哈希。宿主机端口只绑定 `127.0.0.1`。这是合成数据验收环境，不可作为共享或生产部署使用。归档不带模型配置、已配置的凭据、名单和运行数据。

## 控制台操作

- 在监控层的 **日志** 页默认检索 OAP。配置获准的 Elasticsearch 数据源后，可在同页切换；正则匹配索引词项，不是界面日志正文的任意子串。
- 从日志或原生 Trace 发起诊断，在 **运维 → 诊断任务** 阅读报告和证据；无需 Trace ID 也可按时间、多个关键词或 Elasticsearch 表达式发起只读调查。Elasticsearch 需要全局 `logs:read` 和显式 `external-logs:read`。
- 在 **运维 → 日志规则** 保存、回测及发布 Elasticsearch 规则，在 **告警** 处理外部事件。原生 OAP 告警仍只读。评估、Webhook 和现场摘要配置见[运维手册](docs/m0-runbook.md)。
- 业务名称只来自部署方审核的服务、端点映射。单条 Trace 不能证明根因或全量影响；日志关键词不能证明死锁、回滚或写入失败。报告须与采集窗口和证据限制一起阅读。

## 服务与验收范围

本机栈包含 Horizon、OAP 11.1.0、BanyanDB 0.11.2、两个带 SkyWalking Java Agent 的 Tomcat 模拟业务服务、它们的临时 PostgreSQL，以及证据接入服务与专用 PostgreSQL。触发 [模拟审核](http://127.0.0.1:18080/orders/audit?delayMs=1237) 可生成跨服务调用和带参数占位符的 PostgreSQL 耗时；其人为延时不是数据库锁等待。

真实苍穹 7.0 应用的探针兼容、业务映射、生产容量、真实模型联通和旧实例迁移不由模拟测试替代。历史诊断服务源码不属于当前 Compose 栈。
