---
schemaVersion: "5.0"
specSetId: "SPECSET-PDA-COSMIC7"
documentId: "CTX-PROJECT"
version: "0.1.0"
status: "CURRENT"
title: "金蝶云苍穹 7.0 性能诊断平台"
owner: "监控工程维护方"
---

# 项目公共信息

## 1. 输入来源
<!-- specset:context.sources -->
| 来源ID | 类型 | 位置 | SHA256 | 提取范围 | 置信度 | 用户确认 | 状态 |
|---|---|---|---|---|---|---|---|
| `SRC-PDA-A10` | 客户说明 | 《金蝶云苍穹 7.0 性能诊断平台》方案 A，A-1.0，2026-11-23 | `8ebddc99f68d001bde95e77ff92fb30fabff1b528d1922a1b30f8367a3e75cb8` | 产品目标；交付范围见[实施方案](../项目级材料/交付实施方案.md) | high | P0 方案；不代表适配需求已冻结 | CONFIRMED |
| `EVD-M0-PREWRITE` | 代码 | [写入前清单](../项目级材料/执行证据/基线/写入前代码清单.md) | `07819331bf7e82f366d6df1c38c6bb235d9815d279f6d64f1e5e0bc23f2c1eb1` | 本地 M0 文件；固定标签中的 17 项与清单逐字节匹配 | high | M0 现状及单元边界 | CONFIRMED |
| `EVD-M0-G0-CONFIRM` | 客户说明 | [现状基线候选](../项目级材料/执行证据/基线/现状基线候选.md) | `afe4773f4972642155be5e084277d91f5539db3dd128a7e09829790f97affc96` | 本地单元边界、事实和未覆盖范围 | high | 2026-11-24，“确认 M0 基线” | CONFIRMED |

## 2. 项目信息
<!-- specset:context.project -->
| 产品及版本 | 应用/模块 | 代码仓库 | 代码基线 | 构建方式 | 测试方式 |
|---|---|---|---|---|---|
| 目标：苍穹 7.0、需求版本 A-1.0；目标补丁/构建未知 | 当前只有 M0 原生监控与 JDK 17 模拟应用 | [GitHub 私库](https://github.com/quejianxin/pda-skywalking-ai) | `m0-local-v0.1.0` / `a58d1b95c4fb5a1fafc021ea2063912d911f0cbe` | Docker Compose 与容器内 Maven | [本地 M0 验收入口](../../README.md#可重复验收) |

## 3. 项目约束
<!-- specset:context.constitution -->
| 规则ID | 规则 | 适用范围 | 证据/来源 |
|---|---|---|---|
| `CONST-PDA-01` | SkyWalking 原生监控与 PDA 自研证据分轨；不维护 OAP 私有分支、不复制全部 Trace。 | 产品边界 | `SRC-PDA-A10` |
| `CONST-PDA-02` | 本地只使用合成数据；Git 不收录密码、访问令牌、私有 JAR、客户数据或原始现场证据。 | 本地验证、源码、文档 | `EVD-M0-PREWRITE`、交付实施方案 |
| `CONST-PDA-03` | 不把未核实的目标版本、厂商类、RPC、MQ 插点或生产性能描述为已知事实；真实变更单独授权。 | 目标环境及适配 | `SRC-PDA-A10`、`EVD-M0-G0-CONFIRM` |
| `CONST-PDA-04` | 诊断工具只读；不得用通用 Shell 工具替代专用 API，不允许 AI 改动生产。 | A-1.0 目标；M0 不含 AI | `SRC-PDA-A10` |

## 4. 角色与责任
<!-- specset:context.roles -->
| 角色ID | 角色 | 职责 | 审批责任 |
|---|---|---|---|
| `ROLE-PDA-LOCAL-OPERATOR` | 监控工程维护方 | 负责 M0 构建、运行和回退 | 仅负责本地范围，不代表生产负责人 |
| `ROLE-PDA-LOCAL-VIEWER` | Horizon 查看员 | 查看原生链路和服务信息 | 无配置审批 / 写权限 |
| `ROLE-PDA-ACCEPTANCE` | 项目验收方 | 确认交付范围和基线边界 | 本轮只确认 M0 本地基线 |

## 5. 环境与生产控制
<!-- specset:context.environments -->
| 环境ID | 等级 | 用途 | 数据级别 | 配置来源 | 允许动作 | 审批人 | 发布窗口 | Evidence ID |
|---|---|---|---|---|---|---|---|---|
| `ENV-PDA-M0` | local | M0 合成监控验收 | 合成、非客户数据 | [Compose](../../compose.yaml) | 本目录所属容器构建、启停及本地回退 | 项目方 | 本地按需 | `EVD-M0-COMPOSE` |
| `ENV-PDA-COSMIC` | test | 实际苍穹启动、链路、兼容与回退验收 | 由目标环境所有者确定 | 未提供 | 未授权访问或变更 | 未指定 | 未指定 | `EVD-M0-G0-CONFIRM` |

## 6. 服务器与连接信息
<!-- specset:context.servers -->
| 环境ID | 类型（本地调试/测试/UAT/生产） | baseUrl | 端口 | 租户/数据中心 | MC 地址 | 登录用户 | 凭据引用（不写明文） | 用途限定 | 状态 |
|---|---|---|---|---|---|---|---|---|---|
| `ENV-PDA-M0` | 本地调试 | `http://127.0.0.1` | OAP `12800`、Horizon `18081`、模拟 Web `18080` | 不适用：模拟应用 | 不适用 | `pda-local`（仅 Horizon） | 启动器创建本地私有口令文件 | 本机模拟；OAP 端口无登录校验，不外露 | 已验证 |
| `ENV-PDA-COSMIC` | 测试/UAT | 未提供 | 未提供 | 未提供 | 未提供 | 未提供 | 未提供 | 实际构建与环境授权待验证 | NOT_RUN |

## 7. 公共接口调用规范
<!-- specset:context.api-conventions -->
| 约定ID | 类别（认证/协议/响应/错误/幂等/超时/安全） | 公约内容 | 影响 Unit | 来源（EVD-/标品资料） | 用户确认 |
|---|---|---|---|---|---|
| `API-PDA-LOCAL-01` | 安全 | 发布到宿主的 HTTP 端口只绑定回环；模拟数据库不发布，不能用于真实数据。 | `API-PDA-MONITOR` | `EVD-M0-COMPOSE` | 作为 M0 现状确认 |

## 8. 运行与发布责任
<!-- specset:context.operations -->
| 规则ID | 适用环境 | 构建/部署入口 | 监控/告警 | 发布决策人 | 回滚决策人 | Evidence保留/脱敏 | 说明 |
|---|---|---|---|---|---|---|---|
| `OPS-PDA-M0` | `ENV-PDA-M0` | `node deploy/local.mjs` | Compose 健康检查、OAP/Horizon；无正式通知通道 | 项目方 | 项目方 | 本地观测卷；仓库只保存合成验收摘要 | [部署与运维](../项目级材料/M0本地部署与运维.md) |

## 9. 公共术语与数据分类
<!-- specset:context.glossary -->
| 术语/分类ID | 名称 | 定义 | 适用Unit | 来源 |
|---|---|---|---|---|
| `TERM-PDA-TRACE` | 原生 Trace | SkyWalking 记录的调用链；不等同于 PDA 的事前滚动证据。 | `API-PDA-MONITOR` | `SRC-PDA-A10`、`EVD-M0-TRACE` |
| `DATA-PDA-SYNTHETIC` | 合成数据 | 由本地模拟审核产生，不含客户业务资料、真实订单或真实数据库数据。 | `API-PDA-MONITOR` | `EVD-M0-COMPOSE` |
