# 证据接入服务（PDA-INGEST）

M1 证据接入服务单体应用，接收 JFR 证据包与证据事件，提供事件查询、对象下载审计与接入计数。规格见 `交付输出/业务单元/证据接入服务/spec.md`（PDA-INGEST@0.2.3）。

## 技术栈

- Java 17、Spring Boot 3.3.5、Maven
- Spring MVC + JdbcTemplate，PostgreSQL（测试使用 H2 PostgreSQL 模式）
- 本地目录对象存储，流式读写，不整文件载入内存

## 构建与测试

在 `src/ingest-service` 目录执行：

```bash
docker run --rm -v "$PWD/src/ingest-service:/w" -w /w -v ingest-m2:/root/.m2 \
  maven:3.9.12-eclipse-temurin-17 \
  mvn --batch-mode --no-transfer-progress verify
```

测试使用 `src/test/resources/application.yml` 中的 H2 内存库，不依赖外部 PostgreSQL。

## 本地启动

1. 准备 PostgreSQL 数据库 `pda_ingest`。
2. 设置必要环境变量（至少两个令牌）。
3. 运行：

```bash
PDA_INGEST_DB_URL=jdbc:postgresql://localhost:5432/pda_ingest \
PDA_INGEST_DB_USERNAME=pda_ingest \
PDA_INGEST_DB_PASSWORD=change-me \
PDA_INGEST_COLLECTOR_TOKEN=change-me-collector \
PDA_INGEST_OPS_TOKEN=change-me-ops \
mvn spring-boot:run
```

启动时按 `src/main/resources/schema.sql` 幂等建表（`CREATE TABLE IF NOT EXISTS`）。

## 环境变量

| 变量 | 默认值 | 说明 |
|------|--------|------|
| `PDA_INGEST_DB_URL` | `jdbc:postgresql://localhost:5432/pda_ingest` | 元数据库连接 |
| `PDA_INGEST_DB_USERNAME` | `pda_ingest` | 数据库用户名 |
| `PDA_INGEST_DB_PASSWORD` | 空 | 数据库口令 |
| `PDA_INGEST_COLLECTOR_TOKEN` | 空 | 上报角色令牌（M1 占位） |
| `PDA_INGEST_OPS_TOKEN` | 空 | 运维查询令牌（M1 占位） |
| `PDA_INGEST_OBJECT_DIR` | `./data/objects` | 证据包本地目录 |
| `PDA_INGEST_RETENTION_MS` | `604800000` | 留存期，默认 7 天 |
| `PDA_INGEST_CLEANUP_INTERVAL_MS` | `3600000` | 清理任务周期，默认 1 小时 |
| `PDA_INGEST_STUCK_SCAN_INTERVAL_MS` | `60000` | 滞留扫描周期，默认 1 分钟 |
| `PDA_INGEST_RECEIVED_TIMEOUT_MS` | `300000` | RECEIVED 超时置失败阈值 |
| `PDA_INGEST_IDEMPOTENT_WAIT_MS` | `5000` | 同 `batchId` 重发等待上限 |
| `PDA_INGEST_MAX_BATCH_BYTES` | `5242880` | 单批次体积上限 |
| `PDA_INGEST_MAX_OBJECT_BYTES` | `209715200` | 单对象体积上限，默认 200 MB |
| `PDA_INGEST_MAX_CONCURRENT_BATCHES` | `4` | 并发处理批次数 |
| `PDA_INGEST_QUERY_TIMEOUT_MS` | `10000` | 查询硬超时 |

令牌只从环境变量读取，不写日志、不落盘、不进代码。

## 接口

| 方法 | 路径 | 角色 | 说明 |
|------|------|------|------|
| POST | `/evidence/batches` | collector | 接收证据批次；超过 5 秒未完成返回 202 + RECEIVED |
| GET | `/evidence` | ops | `view=EVENT`（默认）或 `view=DOWNLOAD_AUDIT`，支持游标分页 |
| PUT | `/evidence/objects/{objectKey}` | collector | 上传证据包，`objectKey` 整体 RFC 3986 编码为单个路径段，需 `checksum` 查询参数 |
| GET | `/evidence/objects/{objectKey}` | ops | 下载证据包并写入下载审计 |
| GET | `/evidence/stats` | ops | 接收批次、接收事件、失败事件、拒收批次、清理对象五项累计计数 |

鉴权使用 `Authorization: Bearer <token>`。缺失或未知令牌返回 401 `UNAUTHENTICATED`，角色不符返回 403 `FORBIDDEN`。错误响应统一为：

```json
{"code": "BAD_BATCH", "message": "中文说明", "details": {}}
```

## 容器运行

```bash
docker build -t pda-ingest:local src/ingest-service
docker run --rm -p 8080:8080 \
  -e PDA_INGEST_DB_URL=jdbc:postgresql://host.docker.internal:5432/pda_ingest \
  -e PDA_INGEST_DB_USERNAME=pda_ingest \
  -e PDA_INGEST_DB_PASSWORD=change-me \
  -e PDA_INGEST_COLLECTOR_TOKEN=change-me-collector \
  -e PDA_INGEST_OPS_TOKEN=change-me-ops \
  -v pda-ingest-objects:/data/objects \
  pda-ingest:local
```

镜像使用非 root 用户（UID 10001）运行。

## 后台任务

- 留存清理：到期批次置 `EXPIRED`，删除不再被未过期批次引用的对象，并清理超过留存期的孤儿对象，计入 `cleanedObjectCount`。
- 滞留补偿：`RECEIVED` 超过阈值的批次置 `REJECTED`，累计拒收计数。
- 单条对象删除失败只记日志，下一周期重试。
