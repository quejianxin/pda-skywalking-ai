from time import time

from m0_smoke import WEB, audit, correlated_spans, graphql, trace_by_id, wait_for

PROFILE_DURATION_MINUTES = 1
PROFILE_THRESHOLD_MS = 500
PROFILE_INTERVAL_MS = 50
PROFILE_MAX_SAMPLES = 2
PROFILE_DELAY_MS = 3_000


def create_profile_task(endpoint):
    service = graphql("""
        query Service($code: String!) { searchService(serviceCode: $code) { id name } }
        """, code=WEB)["searchService"]
    if not service or service["name"] != WEB:
        raise RuntimeError(f"OAP 尚无模拟服务：{WEB}")
    result = graphql("""
        mutation Profile($request: ProfileTaskCreationRequest!) {
          createProfileTask(creationRequest: $request) { id errorReason }
        }
        """, request={"serviceId": service["id"], "endpointName": endpoint,
                      "startTime": int(time() * 1000), "duration": PROFILE_DURATION_MINUTES,
                      "minDurationThreshold": PROFILE_THRESHOLD_MS, "dumpPeriod": PROFILE_INTERVAL_MS,
                      "maxSamplingCount": PROFILE_MAX_SAMPLES})["createProfileTask"]
    if not result["id"] or result["errorReason"]:
        raise RuntimeError(f"创建原生剖析任务失败：{result['errorReason']}")
    return result["id"]


def task_notified(task_id):
    logs = graphql("""
        query Logs($id: String!) { getProfileTaskLogs(taskID: $id) { operationType } }
        """, id=task_id)["getProfileTaskLogs"]
    return any(item["operationType"] == "NOTIFIED" for item in logs)


def profiled_span(task_id, trace_id):
    records = graphql("""
        query Segments($id: ID!) {
          getProfileTaskSegments(taskID: $id) { traceId spans { segmentId profiled startTime endTime } }
        }
        """, id=task_id)["getProfileTaskSegments"]
    return next((span for trace in records if trace["traceId"] == trace_id
                 for span in trace["spans"] if span["profiled"]), None)


def analyze(span):
    return graphql("""
        query Analyze($queries: [SegmentProfileAnalyzeQuery!]!) {
          getSegmentsProfileAnalyze(queries: $queries) {
            tip trees { elements { codeSignature duration count } }
          }
        }
        """, queries=[{"segmentId": span["segmentId"], "timeRange": {
            "start": span["startTime"], "end": span["endTime"]}}])["getSegmentsProfileAnalyze"]


def sample_stack(span):
    result = analyze(span)
    return next((element for tree in result["trees"] or [] for element in tree["elements"]
                 if "pda.m0.AuditServlet" in element["codeSignature"] and element["count"] > 0), None)


def verify_profile():
    trace_id = audit()
    root, *_ = wait_for("预热 Trace", lambda: correlated_spans(trace_by_id(trace_id), trace_id), 65)
    task_id = create_profile_task(root["endpointName"])
    wait_for("Agent 收到原生剖析任务", lambda: task_notified(task_id), 45)
    traced_request = audit(delay=PROFILE_DELAY_MS)
    span = wait_for("慢请求关联到已采样的 Trace 分段", lambda: profiled_span(task_id, traced_request), 45)
    element = wait_for("采样堆栈包含模拟审核方法", lambda: sample_stack(span), 30)
    print(f"PASS 原生 Profiling：任务 {task_id}，Trace {traced_request}，"
          f"{element['codeSignature']} 采样 {element['count']} 次")


if __name__ == "__main__":
    verify_profile()
