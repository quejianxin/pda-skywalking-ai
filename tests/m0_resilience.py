import math
import os
import signal
import subprocess
from pathlib import Path
from statistics import median
from time import perf_counter
from urllib.error import HTTPError, URLError

from m0_smoke import OAP, audit, correlated_spans, request, trace_by_id, verify_health, verify_trace, wait_for

ROOT = Path(__file__).resolve().parents[1]
PROJECT = "pda-m0"
AGENT = "-javaagent:/skywalking/agent/skywalking-agent.jar"
FIXTURES = ("mservice", "webservice")
REPETITIONS = 100
WARMUP_REQUESTS = 30
OUTAGE_REQUESTS = 8
COMPOSE = ("compose", "--project-name", PROJECT, "--file", str(ROOT / "compose.yaml"),
           "--env-file", str(ROOT / ".m0" / "ingest.env"))
LOCK_DIR = Path(f"/tmp/{PROJECT}.deploy.lock")


def local_docker():
    host = subprocess.check_output(
        ("docker", "context", "inspect", "--format", "{{.Endpoints.docker.Host}}"),
        cwd=ROOT, text=True, timeout=10).strip()
    if not host.startswith("unix:///"):
        raise RuntimeError("断链及回退验收只允许本机 Docker Unix socket")
    env = {**os.environ, "DOCKER_HOST": host, "DOCKER_CONTEXT": ""}

    def run(*args, timeout=155, agent_options=AGENT, capture_output=False):
        return subprocess.run(("docker", "--host", host, *args), cwd=ROOT,
                              env={**env, "PDA_M0_AGENT_OPTIONS": agent_options},
                              check=True, timeout=timeout, capture_output=capture_output, text=True)

    return run


def verify_local_project(docker):
    result = docker("ps", "-a", "--filter", f"label=com.docker.compose.project={PROJECT}",
                    "--format", '{{.Label "com.docker.compose.project.working_dir"}}',
                    capture_output=True, timeout=10)
    if set(result.stdout.splitlines()) != {str(ROOT)}:
        raise RuntimeError("只允许验证由本目录启动的本地 M0 编排")
    verify_health()
    wait_for_reporting()


def recreate(docker, agent_options):
    docker(*COMPOSE, "up", "-d", "--no-deps", "--no-build", "--pull", "never", "--force-recreate", "--wait",
           "--wait-timeout", "60", *FIXTURES, agent_options=agent_options)


def measure(label, traced):
    for _ in range(WARMUP_REQUESTS):
        timed_audit(traced)
    durations = sorted(timed_audit(traced) for _ in range(REPETITIONS))
    p95 = durations[math.ceil(len(durations) * 0.95) - 1]
    print(f"MEASURE {label}: n={REPETITIONS}, p50={median(durations):.2f} ms, p95={p95:.2f} ms")


def timed_audit(traced):
    started = perf_counter()
    trace_id = audit(traced=traced is True)
    duration_ms = (perf_counter() - started) * 1000
    if traced is False and trace_id is not None:
        raise RuntimeError("关闭探针后仍出现 Trace ID")
    return duration_ms


def verify_oap_offline():
    try:
        request(OAP + "/healthcheck")
    except HTTPError as error:
        if error.code not in (502, 503, 504):
            raise
    except (URLError, ConnectionError, TimeoutError):
        return
    else:
        raise RuntimeError("OAP 健康接口仍可用，未形成断链")


def wait_for_reporting():
    pending = ()

    def sample():
        nonlocal pending
        pending = (*pending[-3:], audit())
        return any(correlated_spans(trace_by_id(trace_id), trace_id) for trace_id in pending)

    wait_for("探针上报新请求", sample, 75)


def verify_outage(docker):
    try:
        docker(*COMPOSE, "stop", "oap")
        verify_oap_offline()
        durations = [timed_audit(None) for _ in range(OUTAGE_REQUESTS)]
        print(f"PASS 本地 OAP 停止期间 {OUTAGE_REQUESTS} 次模拟审核均成功，最大 {max(durations):.2f} ms")
    finally:
        docker(*COMPOSE, "start", "--wait", "--wait-timeout", "120", "oap")
    wait_for_reporting()
    print("PASS OAP 恢复后，新 Trace 重新可查")


def verify_rollback(docker):
    try:
        recreate(docker, "")
        measure("未加载 Agent", traced=False)
        print("PASS 关闭 Agent 后模拟业务正常且无 Trace ID")
    finally:
        recreate(docker, AGENT)
    verify_trace()
    measure("加载 Agent", traced=True)
    print("PASS 恢复 Agent 后，跨服务和 JDBC Trace 重新可查")


def interrupt(signum, _frame):
    raise KeyboardInterrupt(f"收到 {signal.Signals(signum).name}，尝试恢复本地配置")


def main():
    signal.signal(signal.SIGTERM, interrupt)
    docker = local_docker()
    try:
        LOCK_DIR.mkdir(mode=0o700)
    except FileExistsError as error:
        raise RuntimeError(f"另一项 M0 操作正在执行，或存在遗留锁：{LOCK_DIR}") from error
    try:
        verify_local_project(docker)
        verify_outage(docker)
        verify_rollback(docker)
    finally:
        LOCK_DIR.rmdir()


if __name__ == "__main__":
    main()
