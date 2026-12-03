import { performance } from 'node:perf_hooks';
import { posix } from 'node:path';
import { setTimeout as delay } from 'node:timers/promises';
import { canonicalPath, CONTAINER_ID, matches, overlaps } from './agent-delivery-files.mjs';

export const MOUNT_DESTINATION = '/skywalking/agent';
const JAVA_AGENT = `-javaagent:${MOUNT_DESTINATION}/current/skywalking-agent.jar`;
const INSPECT_TIMEOUT = 1_500;
const RESTART_TIMEOUT = 30_000;
const RESTART_GRACE_SECONDS = '10';
const HEALTH_TIMEOUT = 60_000;
const HEALTH_POLL = 1_000;
// 避免请求涉及容器环境中的其他值，或读取命令、标签和健康检查日志。
const INSPECT_FORMAT = [
  '{{json .Id}}', '{{json .Name}}', '{{json .State.Status}}', '{{json .State.StartedAt}}',
  '{{if .State.Health}}{{json .State.Health.Status}}{{else}}null{{end}}',
  '{{with .Config.Healthcheck}}{{if and .Test (ne (index .Test 0) "NONE")}}true{{else}}false{{end}}{{else}}false{{end}}',
  '[{{range $i, $m := .Mounts}}{{if $i}},{{end}}[{{json $m.Type}},{{json $m.Source}},{{json $m.Destination}},{{json $m.RW}}]{{end}}]',
  '[{{range .Config.Env}}{{if eq (index (split . "=") 0) "JAVA_TOOL_OPTIONS"}}{{json .}},{{end}}{{end}}null]',
].join('\n');
const CONTAINER_NAME = /^\/[a-zA-Z0-9][a-zA-Z0-9_.-]*$/u;
const MAX_CONTAINERS = 128;
const SOURCE_FORMAT = '[{{json .Id}},[{{range $i, $m := .Mounts}}{{if $i}},{{end}}{{json $m.Source}}{{end}}]]';

function assertId(id) {
  if (!matches(CONTAINER_ID, id)) throw new TypeError('仅允许完整 Docker 容器 ID');
}

function hasExclusiveBind(mounts, mountDir) {
  const related = mounts.filter(([, source, destination]) =>
    isPathOverlap(destination, MOUNT_DESTINATION) || isPathOverlap(source, mountDir));
  return related.length === 1 && related.some(([type, source, destination, isWritable]) =>
    type === 'bind' && source === mountDir && destination === MOUNT_DESTINATION && isWritable === false);
}

function isPathOverlap(path, reference) {
  return typeof path === 'string' && posix.isAbsolute(path) && overlaps(posix.normalize(path), reference);
}

function hasJavaAgent(env) {
  return env.length === 2 && env[0] === `JAVA_TOOL_OPTIONS=${JAVA_AGENT}` && env[1] === null;
}

async function mountSources(run) {
  const { stdout: idsText } = await run(['container', 'ls', '--all', '--quiet', '--no-trunc'], INSPECT_TIMEOUT);
  if (!idsText.trim()) return new Map();
  const ids = idsText.trimEnd().split('\n');
  const expected = new Set(ids);
  if (expected.size !== ids.length || ids.length > MAX_CONTAINERS || ids.some((id) => !matches(CONTAINER_ID, id))) {
    throw new Error('无法完整验证容器 bind 源的独占性');
  }
  const { stdout } = await run(['container', 'inspect', '--format', SOURCE_FORMAT, '--', ...ids], INSPECT_TIMEOUT);
  return decodeSources(stdout, expected);
}

async function decodeSources(stdout, expected) {
  const rows = stdout.trimEnd().split('\n').map(JSON.parse);
  const sources = new Map(rows);
  if (rows.length !== expected.size || sources.size !== expected.size || [...expected].some((id) => !sources.has(id))) {
    throw new Error('容器列表已变化，无法验证 bind 源的独占性');
  }
  const unique = new Set([...sources.values()].flat());
  const resolved = new Map(await Promise.all([...unique].map(async (path) => [path, await canonicalSource(path)])));
  return new Map([...sources].map(([id, paths]) => [id, paths.map((path) => ({ path, canonical: resolved.get(path) }))]));
}

async function canonicalSource(path) {
  if (typeof path !== 'string') throw new Error('无法检查缺失的 Docker 挂载源');
  if (!posix.isAbsolute(path)) return path;
  return canonicalPath(path).catch((error) => {
    if (error.code === 'ENOENT' || error.code === 'EACCES' || error.code === 'ENOTDIR') return path;
    throw error;
  });
}

export function hasUniqueSource(snapshot, target) {
  const { containerId, mountDir } = target;
  const overlapsMount = ({ path, canonical }) => isPathOverlap(path, mountDir) || isPathOverlap(canonical, mountDir);
  const own = snapshot.get(containerId)?.filter(overlapsMount);
  return own?.length === 1 && own[0].path === mountDir && own[0].canonical === mountDir
    && [...snapshot].every(([id, paths]) => id === containerId || !paths.some(overlapsMount));
}

export function deliveryDocker(run) {
  return {
    mountSources: () => mountSources(run),
    async inspect({ containerId, mountDir }) {
      assertId(containerId);
      const { stdout } = await run(['container', 'inspect', '--format', INSPECT_FORMAT, '--', containerId], INSPECT_TIMEOUT);
      const [id, name, status, startedAt, health, hasHealth, mounts, env, ...rest] = stdout.trimEnd().split('\n').map(JSON.parse);
      if (rest.length || id !== containerId || !matches(CONTAINER_NAME, name) || status !== 'running'
          || typeof startedAt !== 'string' || !Number.isFinite(Date.parse(startedAt))
          || !hasExclusiveBind(mounts, mountDir) || !hasJavaAgent(env)) return null;
      return { name: name.slice(1), startedAt, health, hasHealth: hasHealth === true };
    },
    async restart(id) {
      assertId(id);
      await run(['container', 'restart', '--timeout', RESTART_GRACE_SECONDS, '--', id], RESTART_TIMEOUT);
    },
  };
}

export async function waitForRunning(docker, target, startedAt, signal, limits = {}) {
  const timeout = limits.timeout ?? HEALTH_TIMEOUT;
  const poll = limits.poll ?? HEALTH_POLL;
  const deadline = performance.now() + timeout;
  while (!signal.aborted && performance.now() < deadline) {
    const state = await docker.inspect(target).catch(() => null);
    if (state && state.startedAt !== startedAt && (!state.hasHealth || state.health === 'healthy')) return true;
    await delay(Math.min(poll, Math.max(0, deadline - performance.now())), undefined, { signal }).catch((error) => {
      if (error.name !== 'AbortError') throw error;
    });
  }
  return false;
}
