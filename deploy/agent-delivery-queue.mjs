import { createHmac, timingSafeEqual } from 'node:crypto';
import { lstat, opendir, unlink } from 'node:fs/promises';
import { join } from 'node:path';
import { CONTAINER_ID, exactKeys, getSharedPaths, matches, readSmallJson, REQUEST_FILENAME, REQUEST_ID,
  SIGNATURE, syncDirectory, VERSION, writeJson } from './agent-delivery-files.mjs';
import { hasUniqueSource, waitForRunning } from './agent-delivery-docker.mjs';
import { activateRelease, currentVersion, hasApprovedRelease, installedVersions } from './agent-delivery-releases.mjs';

const REQUEST_TTL = 120_000;
const MAX_REQUEST_BYTES = 4096;
const MAX_RECORD_BYTES = 16 * 1024;
const EXECUTOR_ID = /^[a-f0-9]{8}-[a-f0-9]{4}-4[a-f0-9]{3}-[89ab][a-f0-9]{3}-[a-f0-9]{12}$/u;
const HOST_NAME = /^[A-Za-z0-9][A-Za-z0-9._-]{0,254}$/u;
const STARTED_AT = /^\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2}(?:\.\d{1,9})?Z$/u;
const REQUEST_KEYS = ['id', 'containerId', 'version', 'expectedVersion', 'actor', 'submittedAt', 'executorId', 'signature'];
const GENERATION_REQUEST_KEYS = [...REQUEST_KEYS, 'expectedStartedAt'];
const OUTCOME_CODES = new Map([
  ['running', [undefined]], ['succeeded', [undefined]],
  ['failed', ['target-changed', 'version-unavailable', 'activation-failed', 'restart-failed', 'health-failed']],
  ['expired', ['expired']], ['interrupted', ['interrupted']],
]);

function isValidTimestamp(value) {
  return Number.isSafeInteger(value) && value >= 0;
}

function isRequestTarget(value, filename) {
  return matches(REQUEST_ID, value.id) && filename === `${value.id}.json`
    && matches(CONTAINER_ID, value.containerId) && matches(VERSION, value.version) && matches(VERSION, value.expectedVersion);
}

function parseRequest(value, filename) {
  const hasGeneration = exactKeys(value, GENERATION_REQUEST_KEYS);
  if (!hasGeneration && !exactKeys(value, REQUEST_KEYS)) return null;
  if (hasGeneration && !matches(STARTED_AT, value.expectedStartedAt)) return null;
  if (!isRequestTarget(value, filename) || !matches(EXECUTOR_ID, value.executorId)
      || !matches(SIGNATURE, value.signature) || !isValidActor(value.actor) || !isValidTimestamp(value.submittedAt)) return null;
  return value;
}

function isValidActor(actor) {
  return typeof actor === 'string' && actor.length <= 128 && Boolean(actor.trim()) && !/[\u0000-\u001f\u007f]/u.test(actor);
}

function isSigned(request, key) {
  const { id, containerId, expectedVersion, version, actor, submittedAt, executorId, signature, expectedStartedAt } = request;
  const payload = JSON.stringify([id, containerId, expectedVersion, version, actor, submittedAt, executorId,
    ...(expectedStartedAt === undefined ? [] : [expectedStartedAt])]);
  const digest = createHmac('sha256', key).update(payload, 'utf8').digest();
  return timingSafeEqual(digest, Buffer.from(signature, 'hex'));
}

function isIgnoredRead(error) {
  return error instanceof SyntaxError || error instanceof TypeError || ['ENOENT', 'ELOOP'].includes(error.code);
}

async function readRequest(path, filename) {
  try {
    return parseRequest(await readSmallJson(path, MAX_REQUEST_BYTES), filename);
  } catch (error) {
    if (!isIgnoredRead(error)) throw error;
    return null;
  }
}

function isResult(record, filename) {
  const keys = ['id', 'containerId', 'version', 'state', 'updatedAt'];
  if (record && Object.hasOwn(record, 'code')) keys.push('code');
  return exactKeys(record, keys) && `${record.id}.json` === filename
    && matches(CONTAINER_ID, record.containerId) && matches(VERSION, record.version)
    && isValidTimestamp(record.updatedAt) && OUTCOME_CODES.get(record.state)?.includes(record.code);
}

function result(request, state, now, code) {
  const { id, containerId, version } = request;
  return { id, containerId, version, state, updatedAt: now(), ...(code ? { code } : {}) };
}

function isExpired(request, now) {
  const age = now() - request.submittedAt;
  return age < 0 || age >= REQUEST_TTL;
}

function finishedOutcome(code, signal) {
  if (signal.aborted || code === 'interrupted') return { state: 'interrupted', code: 'interrupted' };
  if (code === 'expired') return { state: 'expired', code: 'expired' };
  return code ? { state: 'failed', code } : { state: 'succeeded' };
}

function isolationPath(stateDir, containerId) {
  if (!matches(CONTAINER_ID, containerId)) throw new Error('隔离操作需要完整的容器 ID');
  return join(stateDir, `isolated-${containerId}.json`);
}

export function createIsolation(stateDir) {
  return {
    async has(id) {
      return Boolean(await lstat(isolationPath(stateDir, id)).catch((error) => {
        if (error.code !== 'ENOENT') throw error;
        return null;
      }));
    },
    async set(id, requestId) {
      await writeJson(isolationPath(stateDir, id), { requestId }, { durable: true, mode: 0o600 });
    },
    async clear(id) {
      await unlink(isolationPath(stateDir, id));
      await syncDirectory(stateDir);
    },
  };
}

export function createJournal(stateDir, shared) {
  async function read(filename) {
    const record = await readSmallJson(join(stateDir, filename), MAX_RECORD_BYTES, { requireTrusted: true }).catch((error) => {
      if (error.code === 'ENOENT') return null;
      throw error;
    });
    if (record !== null && (!exactKeys(record, ['root', 'result']) || typeof record.root !== 'string'
        || !isResult(record.result, filename))) throw new Error('宿主请求账本格式损坏；未重放任何请求');
    return record;
  }
  async function publish(filename, value) {
    await writeJson(join(shared.results, filename), value);
  }
  async function store(filename, value) {
    await writeJson(join(stateDir, filename), { root: shared.root, result: value }, { durable: true, mode: 0o600 });
    await publish(filename, value);
  }
  async function recover(now) {
    for await (const item of await opendir(stateDir)) {
      if (!matches(REQUEST_FILENAME, item.name)) continue;
      const record = await read(item.name);
      if (!record || record.root !== shared.root) continue;
      if (record.result.state === 'running') {
        await store(item.name, result(record.result, 'interrupted', now, 'interrupted'));
      } else {
        const path = join(shared.results, item.name);
        const existing = await readSmallJson(path, MAX_RECORD_BYTES).catch((error) => {
          if (!isIgnoredRead(error)) throw error;
          return null;
        });
        if (JSON.stringify(existing) !== JSON.stringify(record.result)) await publish(item.name, record.result);
      }
    }
  }
  return { read, store, recover };
}

async function inspectedTarget(docker, target) {
  if (!target) return null;
  try {
    const state = await docker.inspect(target);
    if (!state) return null;
    return { ...state, current: await currentVersion(target.mountDir) };
  } catch {
    return null;
  }
}

function isExpectedTarget(candidate, { expectedStartedAt, expectedVersion, version }) {
  return candidate && candidate.current === expectedVersion && candidate.startedAt === expectedStartedAt && version !== expectedVersion;
}

async function prepareDelivery(request, context, target) {
  const { expectedVersion, version } = request;
  if (await context.isolation.has(request.containerId)) return { code: 'target-changed' };
  const candidate = await inspectedTarget(context.docker, target);
  if (!isExpectedTarget(candidate, request)) return { code: 'target-changed' };
  if (!await hasApprovedRelease(target, version).catch(() => false)) return { code: 'version-unavailable' };
  const snapshot = await context.docker.mountSources().catch(() => new Map());
  if (!hasUniqueSource(snapshot, target)) return { code: 'target-changed' };
  const rechecked = await inspectedTarget(context.docker, target);
  if (!rechecked || rechecked.startedAt !== candidate.startedAt || rechecked.current !== expectedVersion) {
    return { code: 'target-changed' };
  }
  return { state: rechecked };
}

function stopCode(request, { signal, now }) {
  if (signal.aborted) return 'interrupted';
  if (isExpired(request, now)) return 'expired';
  return undefined;
}

async function applyDelivery(request, context, target, previous) {
  const { docker, signal, healthLimits } = context;
  try {
    const code = await activateRelease(target.mountDir, request.version, request.expectedVersion, () => stopCode(request, context));
    if (code) return code;
  } catch {
    return 'activation-failed';
  }
  if (signal.aborted) return 'interrupted';
  try {
    await docker.restart(target.containerId);
  } catch {
    return 'restart-failed';
  }
  return await waitForRunning(docker, target, previous.startedAt, signal, healthLimits) ? undefined : 'health-failed';
}

async function dispatchRequest(filename, request, context) {
  const { journal, now, signal, targets, executorId } = context;
  if (signal.aborted || await journal.read(filename)) return;
  if (request.executorId !== executorId || isExpired(request, now)) {
    await journal.store(filename, result(request, 'expired', now, 'expired'));
    return;
  }
  if (signal.aborted) return;
  // 旧签名可识别，但未绑定运行代际的待处理请求不可执行。
  if (request.expectedStartedAt === undefined) {
    await journal.store(filename, result(request, 'failed', now, 'target-changed'));
    return;
  }
  await journal.store(filename, result(request, 'running', now));
  const target = targets.get(request.containerId);
  const prepared = signal.aborted ? {} : await prepareDelivery(request, context, target);
  const code = stopCode(request, context) ?? prepared.code;
  if (code) {
    const outcome = finishedOutcome(code, signal);
    await journal.store(filename, result(request, outcome.state, now, outcome.code));
    return;
  }
  await dispatchPrepared(filename, request, context, target, prepared.state);
}

async function dispatchPrepared(filename, request, context, target, previous) {
  const { isolation, journal, now, signal } = context;
  await isolation.set(target.containerId, request.id);
  const outcome = finishedOutcome(await applyDelivery(request, context, target, previous), signal);
  await journal.store(filename, result(request, outcome.state, now, outcome.code));
  if (!outcome.code || outcome.code === 'expired' || outcome.code === 'target-changed') await isolation.clear(target.containerId);
}

export async function scanRequests(context) {
  const paths = await getSharedPaths(context.shared.root);
  for await (const item of await opendir(paths.requests)) {
    if (context.signal.aborted) return;
    if (!item.isFile() || !matches(REQUEST_FILENAME, item.name)) continue;
    const request = await readRequest(join(paths.requests, item.name), item.name);
    if (request && isSigned(request, context.key)) await dispatchRequest(item.name, request, context);
  }
}

async function inventoryTarget(context, target) {
  if (await context.isolation.has(target.containerId)) return null;
  const state = await inspectedTarget(context.docker, target);
  if (!state) return null;
  const versions = await installedVersions(target).catch(() => []);
  const { name, current: currentVersion, startedAt } = state;
  return { containerId: target.containerId, name, currentVersion,
    ...(matches(STARTED_AT, startedAt) ? { startedAt } : {}), versions };
}

export async function publishInventory(context) {
  const { targets, docker, shared, now, executorId, hostName } = context;
  const [snapshot, items] = await Promise.all([
    targets.size ? docker.mountSources().catch(() => new Map()) : new Map(),
    Promise.all([...targets.values()].map((target) => inventoryTarget(context, target))),
  ]);
  const eligible = items.filter((item) => item && hasUniqueSource(snapshot, targets.get(item.containerId)));
  await writeJson(join(shared.root, 'inventory.json'), {
    updatedAt: now(), executorId, ...(matches(HOST_NAME, hostName) ? { hostName } : {}), targets: eligible,
  });
}
