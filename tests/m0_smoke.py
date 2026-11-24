import json
from datetime import datetime, timedelta, timezone
from time import monotonic, sleep
from urllib.error import HTTPError, URLError
from urllib.request import Request, urlopen

OAP = "http://127.0.0.1:12800"
HORIZON = "http://127.0.0.1:18081"
FIXTURE = "http://127.0.0.1:18080"
WEB = "pda-m0-webservice"
MSERVICE = "pda-m0-mservice"
AUDIT = "/orders/audit"


def request(url, data=None, timeout=5):
    headers = {"Content-Type": "application/json"} if data is not None else {}
    payload = json.dumps(data).encode() if data is not None else None
    with urlopen(Request(url, data=payload, headers=headers), timeout=timeout) as response:
        return response.status, response.headers, response.read()


def graphql(query, **variables):
    _, _, body = request(OAP + "/graphql", {"query": query, "variables": variables})
    payload = json.loads(body)
    if payload.get("errors"):
        raise RuntimeError(f"OAP 查询失败：{payload['errors']}")
    return payload["data"]


def is_transient_query_error(error):
    if isinstance(error, HTTPError):
        return error.code in (502, 503, 504)
    if isinstance(error, URLError):
        return isinstance(error.reason, (TimeoutError, ConnectionError))
    return isinstance(error, (TimeoutError, ConnectionError))


def wait_for(description, callback, seconds):
    deadline = monotonic() + seconds
    last_error = None
    while monotonic() < deadline:
        try:
            value = callback()
        except (TimeoutError, ConnectionError, URLError) as error:
            if not is_transient_query_error(error):
                raise
            last_error = error
        else:
            if value:
                return value
        sleep(max(0, min(2, deadline - monotonic())))
    raise RuntimeError(f"等待超时：{description}（{seconds} 秒）") from last_error


def audit(delay=0, traced=True):
    status, headers, body = request(f"{FIXTURE}{AUDIT}?delayMs={delay}", timeout=22)
    if status != 200 or json.loads(body) != {"audited": True}:
        raise RuntimeError("模拟审核没有成功")
    trace_id = headers.get("X-Trace-Id")
    if traced and not trace_id:
        raise RuntimeError("模拟审核没有返回 Trace ID")
    return trace_id


def trace_by_id(trace_id):
    now = datetime.now(timezone.utc)
    fmt = "%Y-%m-%d %H%M"
    duration = {"start": (now - timedelta(minutes=5)).strftime(fmt),
                "end": (now + timedelta(minutes=1)).strftime(fmt), "step": "MINUTE"}
    return graphql("""
        query Trace($id: ID!, $duration: Duration!) {
          queryTrace(traceId: $id, duration: $duration) {
            spans {
              traceId segmentId spanId parentSpanId serviceCode endpointName
              type layer component peer startTime endTime isError
              tags { key value }
              refs { traceId parentSegmentId parentSpanId type }
            }
          }
        }
        """, id=trace_id, duration=duration)["queryTrace"]["spans"]


def verify_health():
    for url in (OAP + "/healthcheck", HORIZON + "/api/health", FIXTURE + "/health"):
        if request(url)[0] != 200:
            raise RuntimeError(f"健康检查失败：{url}")
    print("PASS OAP、Horizon 与模拟服务健康检查")


def verify_input():
    for suffix in ("-1", "12001", "1&delayMs=2"):
        try:
            request(f"{FIXTURE}{AUDIT}?delayMs={suffix}")
        except HTTPError as error:
            if error.code == 400:
                continue
            raise
        raise RuntimeError("非法延时未被拒绝")
    print("PASS 非法、越界、重复延时参数返回 400")


def jdbc_span(spans, entry):
    return next((span for span in spans
                 if span["serviceCode"] == MSERVICE and span["layer"].lower() == "database"
                 and span["segmentId"] == entry["segmentId"]
                 and span["parentSpanId"] == entry["spanId"]
                 and "postgresql" in (span["component"] or "").lower()
                 and any(tag["key"] == "db.statement" and "pg_sleep" in tag["value"]
                         for tag in span["tags"])), None)


def correlated_spans(spans, trace_id):
    by_id = {(span["segmentId"], span["spanId"]): span for span in spans}
    for entry in spans:
        if entry["serviceCode"] != MSERVICE or entry["type"].lower() != "entry":
            continue
        for ref in entry["refs"]:
            if ref["type"] != "CROSS_PROCESS" or ref["traceId"] != trace_id:
                continue
            sender = by_id.get((ref["parentSegmentId"], ref["parentSpanId"]))
            if not sender or sender["serviceCode"] != WEB:
                continue
            root = by_id.get((sender["segmentId"], sender["parentSpanId"]))
            db = jdbc_span(spans, entry)
            if root and db and sender["type"].lower() == "exit" and root["type"].lower() == "entry":
                return root, sender, entry, db
    return None


def has_captured_sql_parameter(spans):
    parameter_tags = {"db.sql.parameters", "db.bind_vars"}
    return any(tag["key"] in parameter_tags for span in spans for tag in span["tags"])


def verify_trace():
    synthetic_delay_ms = 1_237
    trace_id = audit(delay=synthetic_delay_ms)
    root, caller, receiver, db = wait_for(
        "同一 Trace 的 HTTP 入口、跨进程引用和 PostgreSQL JDBC Span",
        lambda: correlated_spans(trace_by_id(trace_id), trace_id), 65)
    duration_ms = db["endTime"] - db["startTime"]
    if duration_ms < synthetic_delay_ms or any(span.get("isError") for span in (root, caller, receiver, db)):
        raise RuntimeError("模拟 SQL 延时不符合预期，或链路记录了错误")
    statements = [tag['value'] for tag in db['tags'] if tag['key'] == 'db.statement']
    if statements != ['SELECT 1 FROM pg_sleep(?)'] or has_captured_sql_parameter(spans=(root, caller, receiver, db)):
        raise RuntimeError("JDBC 标签没有保留预编译语句，或绑定参数被采集")
    print(f"PASS 跨进程 Trace {trace_id}：{root['endpointName']} → {receiver['endpointName']} → "
          f"{db['component']}（JDBC {duration_ms} ms，未发现绑定值）")
    return root["endpointName"]


if __name__ == "__main__":
    verify_health()
    verify_input()
    verify_trace()
