---
configVersion: "5.0"
skillProtocolVersion: "5.3"
projectRoot: "."
outputRoot: "交付输出"
specDir: "."
requirementDir: "需求文档"
designDir: "技术设计"
contractDir: "接口契约"
scenarioDir: "验收场景"
taskDir: "开发任务"
developmentDir: "tests/m0-fixture/src"
prewriteInventory: "执行证据/基线/写入前代码清单.md"
testingDir: "测试文档"
documentDir: "客户交付文档"
qualityDir: "质量检查"
evidenceDir: "执行证据"
changeDir: "变更记录"
planStatus: "PLAN_ACCEPTED"
---

# 统一交付配置

| 对象 | 路径或约束 |
|---|---|
| 交付目录 | [交付输出](交付输出/)；项目级材料放在其 `项目级材料/` 下 |
| 当前 Java 源码 | [测试夹具源码](tests/m0-fixture/src/)；只有本地 M0 模拟应用，不是生产探针或诊断平台的写入目录 |
| 写入前清单 | [M0 写入前代码清单](交付输出/项目级材料/执行证据/基线/写入前代码清单.md) |
| 目标远程 | `quejianxin/pda-skywalking-ai`，GitHub 私有仓库 |
| 验证环境 | 默认本地 Docker；服务器与实际苍穹环境不得沿用本地授权 |
| 凭据与证据 | 不提交登录凭据、运行数据、厂商私有二进制或未脱敏客户材料 |

2026-11-24，用户回复“确认默认方案”，确认使用当前工程、默认交付目录和指定私有 Git 目标。该确认仅覆盖 P0 及所列初始化，不是现状冻结、开发准入或生产发布批准。未来平台源码根要在对应模块准入前按实际工程重新核验。
