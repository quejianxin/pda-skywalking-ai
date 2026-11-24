#!/usr/bin/env python3
"""证据接入服务端到端冒烟。

用法（本地栈已用 node deploy/local.mjs 启动）：
    python3 tests/m1_ingest_smoke.py

覆盖：健康检查、401/403、对象上传校验和、批次接收与幂等、事件与对象的
引用校验、EVENT 与 DOWNLOAD_AUDIT 查询、统计与查询参数错误。
令牌从 .m0/ingest.env 读取，不打印令牌明文。
"""

import hashlib
import json
import os
import sys
import urllib.error
import urllib.parse
import urllib.request
import uuid

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
BASE = os.environ.get("PDA_INGEST_URL", "http://127.0.0.1:18083")
ENV_PATH = os.path.join(ROOT, ".m0", "ingest.env")
INSTANCE = "smoke-instance"


def load_tokens():
    if not os.path.exists(ENV_PATH):
        sys.exit("缺少 .m0/ingest.env，请先执行 node deploy/local.mjs")
    env = {}
    with open(ENV_PATH, encoding="utf-8") as handle:
        for line in handle:
            line = line.strip()
            if line and not line.startswith("#") and "=" in line:
                key, _, value = line.partition("=")
                env[key] = unquote(value)
    try:
        return env["PDA_INGEST_COLLECTOR_TOKEN"], env["PDA_INGEST_OPS_TOKEN"]
    except KeyError:
        sys.exit(".m0/ingest.env 缺少令牌，请重新执行 node deploy/local.mjs")


def unquote(value):
    if len(value) >= 2 and value.startswith('"') and value.endswith('"'):
        return value[1:-1].replace('\\\\', '\\').replace('\\"', '"')
    return value


def call(method, path, token=None, payload=None, raw=None, headers=None):
    data = raw if raw is not None else (
        json.dumps(payload).encode("utf-8") if payload is not None else None
    )
    request = urllib.request.Request(BASE + path, data=data, method=method)
    if token:
        request.add_header("Authorization", "Bearer " + token)
    for key, value in (headers or {}).items():
        request.add_header(key, value)
    if raw is not None and not (headers or {}).get("Content-Type"):
        request.add_header("Content-Type", "application/octet-stream")
    elif payload is not None:
        request.add_header("Content-Type", "application/json")
    try:
        with urllib.request.urlopen(request, timeout=30) as response:
            return response.status, response.read()
    except urllib.error.HTTPError as error:
        return error.code, error.read()


def expect(name, actual, expected):
    if actual != expected:
        sys.exit(f"失败：{name} 期望 {expected}，实际 {actual}")
    print(f"通过：{name}")


def json_body(content):
    return json.loads(content.decode("utf-8"))


def main():
    collector, ops = load_tokens()
    status, _ = call("GET", "/health")
    expect("健康检查 200", status, 200)

    batch = {
        "batchId": str(uuid.uuid4()),
        "instanceId": INSTANCE,
        "exportId": "smoke-export",
        "lostCount": 0,
        "coverageRange": "2026-11-24T10:00:00Z/2026-11-24T10:10:00Z",
        "events": [],
    }
    status, _ = call("POST", "/evidence/batches", payload=batch)
    expect("无令牌上报 401", status, 401)
    status, _ = call("POST", "/evidence/batches", token=ops, payload=batch)
    expect("查询令牌上报 403", status, 403)

    object_key = f"{INSTANCE}/{uuid.uuid4()}/evidence.jfr"
    encoded = urllib.parse.quote(object_key, safe="")
    content = b"synthetic-jfr-payload-" + uuid.uuid4().bytes
    checksum = hashlib.sha256(content).hexdigest()
    status, body = call("PUT", f"/evidence/objects/{encoded}?checksum={'0' * 64}",
                        token=collector, raw=content)
    expect("错误校验和 400", status, 400)
    expect("错误校验和错误码", json_body(body).get("code"), "CHECKSUM_MISMATCH")

    status, body = call("PUT", f"/evidence/objects/{encoded}?checksum={checksum}",
                        token=collector, raw=content)
    expect("对象上传 200", status, 200)
    expect("对象校验和回显", json_body(body).get("checksum"), checksum)

    trace_id = uuid.uuid4().hex
    batch["events"] = [
        {
            "eventId": str(uuid.uuid4()),
            "nodeId": "smoke-node",
            "traceId": trace_id,
            "spanId": uuid.uuid4().hex[:16],
            "eventType": "导出",
            "occurredAt": 1_763_980_800_000,
            "status": "COMPLETED",
            "payloadRef": object_key,
            "checksum": checksum,
        },
        {
            "eventId": str(uuid.uuid4()),
            "nodeId": "smoke-node",
            "traceId": "TRACE_MISSING",
            "spanId": "TRACE_MISSING",
            "eventType": "状态收敛",
            "occurredAt": 1_763_980_800_500,
            "status": "RUNNING",
        },
    ]
    status, body = call("POST", "/evidence/batches", token=collector, payload=batch)
    expect("批次接收 200", status, 200)
    result = json_body(body)
    expect("批次状态 PERSISTED", result.get("batchStatus"), "PERSISTED")
    expect("批次接收事件数", result.get("acceptedCount"), 2)

    status, body = call("POST", "/evidence/batches", token=collector, payload=batch)
    expect("重复批次幂等 200", status, 200)
    expect("重复批次返回首次结果", json_body(body).get("acceptedCount"), 2)

    query = urllib.parse.urlencode({"view": "EVENT", "traceId": trace_id})
    status, body = call("GET", f"/evidence?{query}", token=ops)
    expect("EVENT 查询 200", status, 200)
    response = json_body(body)
    expect("EVENT 查询命中批次数", response.get("total"), 1)
    events = response["items"][0]["events"]
    if len(events) != 2:
        sys.exit(f"失败：EVENT 查询事件数期望 2，实际 {len(events)}")
    print("通过：EVENT 查询返回批次内两个事件")

    status, _ = call("GET", f"/evidence?{query}", token=collector)
    expect("上报令牌查询 403", status, 403)

    status, body = call("GET", f"/evidence/objects/{encoded}", token=ops)
    expect("对象下载 200", status, 200)
    if body != content:
        sys.exit("失败：下载内容与上传内容不一致")
    print("通过：下载内容与上传一致")

    status, _ = call("GET", f"/evidence/objects/{encoded}", token=collector)
    expect("上报令牌下载 403", status, 403)

    audit_query = urllib.parse.urlencode({"view": "DOWNLOAD_AUDIT", "objectKey": object_key})
    status, body = call("GET", f"/evidence?{audit_query}", token=ops)
    expect("下载审计查询 200", status, 200)
    audits = json_body(body)
    expect("下载审计计数", audits.get("total"), 1)
    expect("下载审计操作者", audits["items"][0]["downloaderId"], "ops")

    status, body = call("GET", "/evidence/stats", token=ops)
    expect("统计查询 200", status, 200)
    stats = json_body(body)
    if stats.get("receivedBatchCount", 0) < 1 or stats.get("receivedEventCount", 0) < 2:
        sys.exit(f"失败：统计未反映本次批次 {stats}")
    print("通过：统计反映本次批次")

    status, body = call("GET", "/evidence?view=EVENT&limit=501", token=ops)
    expect("limit 越界 400", status, 400)
    expect("limit 越界错误码", json_body(body).get("code"), "BAD_QUERY")

    print(f"全部通过：batchId={batch['batchId']}，objectKey={object_key}，traceId={trace_id}")


if __name__ == "__main__":
    main()
