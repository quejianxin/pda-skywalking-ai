import assert from 'node:assert/strict';
import { createHmac, randomBytes, randomUUID } from 'node:crypto';
import { link, mkdir, mkdtemp, readFile, readlink, realpath, rm, symlink, writeFile } from 'node:fs/promises';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { test } from 'node:test';
import { deliveryDocker, MOUNT_DESTINATION } from './agent-delivery-docker.mjs';
import { getSharedPaths, readSigningKey, writeJson } from './agent-delivery-files.mjs';
import { createIsolation, createJournal, publishInventory, scanRequests } from './agent-delivery-queue.mjs';
import { hashRelease, loadApprovals } from './agent-delivery-releases.mjs';
import { withExecutorLock } from './agent-delivery.mjs';
import { composeFile, deliveryComposeArgs, projectName, projectRoot } from './docker.mjs';

const CONTAINER = 'a'.repeat(64);
const OTHER = 'b'.repeat(64);
const HOST = 'agent-host.example.test';
const TIME = 1_730_000_000_000;
const BEFORE = '2026-01-01T00:00:00.000Z';
const AGENT_OPTIONS = `JAVA_TOOL_OPTIONS=-javaagent:${MOUNT_DESTINATION}/current/skywalking-agent.jar`;

async function temporary(t) {
  const path = await mkdtemp(join(await realpath(tmpdir()), 'agent-delivery-test-'));
  t.after(() => rm(path, { recursive: true, force: true }));
  return path;
}

async function install(mountDir, version) {
  const directory = join(mountDir, 'releases', version);
  await mkdir(join(directory, 'plugins'), { recursive: true });
  await writeFile(join(directory, 'skywalking-agent.jar'), `jar:${version}`);
  await writeFile(join(directory, 'plugins', 'fixture.jar'), `plugin:${version}`);
  return hashRelease(directory);
}

function mockDocker(mountDir, overrides = {}) {
  const calls = [];
  const restartIds = [];
  let inspections = 0;
  const run = async (args, timeout) => {
    const id = args.at(-1);
    calls.push(args);
    assert.equal(args[0], 'container');
    if (args[1] === 'ls') {
      assert.deepEqual(args, ['container', 'ls', '--all', '--quiet', '--no-trunc']);
      return { stdout: `${CONTAINER}\n${OTHER}\n` };
    }
    if (args[1] === 'inspect' && args.at(-3) === '--') {
      assert.deepEqual(args.slice(-2), [CONTAINER, OTHER]);
      const own = [mountDir, ...(overrides.extraMounts ?? []).map(([, source]) => source)];
      const mounts = [[CONTAINER, own], [OTHER, overrides.otherSources ?? []]];
      return { stdout: `${mounts.map(JSON.stringify).join('\n')}\n` };
    }
    assert.equal(args.at(-2), '--');
    assert.equal(id, CONTAINER, '不得详细检查或重启其他容器');
    if (args[1] === 'restart') {
      assert.deepEqual(args.slice(0, -1), ['container', 'restart', '--timeout', '10', '--']);
      assert.equal(timeout, 30_000);
      restartIds.push(id);
      if (overrides.restartFails) throw new Error('虚拟重启失败');
      return { stdout: `${id}\n` };
    }
    assert.equal(args[1], 'inspect');
    assert.equal(args[2], '--format');
    assert.equal(timeout, 1_500);
    await overrides.beforeInspect?.(++inspections);
    const status = overrides.inspectStatus ?? 'running';
    const startedAt = new Date(Date.parse(BEFORE) + restartIds.length * 1000).toISOString();
    const health = restartIds.length ? overrides.afterHealth ?? 'healthy' : 'healthy';
    const mount = [overrides.type ?? 'bind', overrides.source ?? mountDir, MOUNT_DESTINATION, overrides.isWritable ?? false];
    const mounts = [mount, ...(overrides.extraMounts ?? [])];
    const fields = [overrides.id ?? id, '/java-fixture', status, startedAt, health, true, mounts,
      [overrides.javaOptions ?? AGENT_OPTIONS, null]];
    return { stdout: `${fields.map((field) => JSON.stringify(field)).join('\n')}\n` };
  };
  return { docker: deliveryDocker(run), calls, restartIds };
}

async function fixture(t, overrides = {}) {
  const root = await temporary(t);
  const sharedRoot = join(root, 'shared');
  const stateDir = join(root, 'private');
  const mountDir = join(root, 'mount');
  const config = join(root, 'approvals.json');
  await mkdir(join(sharedRoot, 'requests'), { recursive: true });
  await mkdir(join(sharedRoot, 'results'));
  await mkdir(stateDir, { mode: 0o700 });
  const shared = await getSharedPaths(sharedRoot);
  const versions = { '1.0': await install(mountDir, '1.0'), '2.0': await install(mountDir, '2.0') };
  await symlink('releases/1.0', join(mountDir, 'current'));
  await writeJson(config, { targets: [{ containerId: CONTAINER, mountDir, versions }] }, { mode: 0o600 });
  const targets = await loadApprovals(config, { sharedRoot, stateDir });
  const mock = mockDocker(mountDir, overrides);
  const journal = createJournal(stateDir, shared);
  const isolation = createIsolation(stateDir);
  const controller = new AbortController();
  const executorId = randomUUID();
  const key = randomBytes(32);
  const keyFile = join(root, 'key');
  await writeFile(keyFile, key, { mode: 0o600 });
  const context = { shared, targets, docker: mock.docker, journal, isolation, signal: controller.signal,
    now: () => TIME, healthLimits: { timeout: 30, poll: 1 }, key, executorId, hostName: HOST };
  const request = (fields = {}) => signedRequest({ id: randomUUID(), containerId: CONTAINER, version: '2.0', expectedVersion: '1.0',
    actor: '本地测试管理员', submittedAt: TIME, executorId, expectedStartedAt: BEFORE, ...fields }, key);
  const put = (value, filename = `${value.id}.json`) => writeJson(join(shared.requests, filename), value);
  const get = async (value) => JSON.parse(await readFile(join(shared.results, `${value.id}.json`), 'utf8'));
  return { root, context, ...mock, mountDir, config, stateDir, shared, request, put, get, controller, keyFile };
}

function signedRequest(request, key) {
  const { id, containerId, expectedVersion, version, actor, submittedAt, executorId, expectedStartedAt } = request;
  const payload = JSON.stringify([id, containerId, expectedVersion, version, actor, submittedAt, executorId,
    ...(expectedStartedAt === undefined ? [] : [expectedStartedAt])]);
  return { ...request, signature: createHmac('sha256', key).update(payload).digest('hex') };
}

function outcome(value, state, code) {
  const { id, containerId, version } = value;
  return { id, containerId, version, updatedAt: TIME, state, ...(code ? { code } : {}) };
}

async function unchanged(environment) {
  assert.deepEqual(environment.restartIds, []);
  assert.equal(await readlink(join(environment.mountDir, 'current')), 'releases/1.0');
}

test('刷新库存不产生操作，单个请求只重启指定完整 ID 且重复文件不重放', async (t) => {
  const env = await fixture(t);
  await publishInventory(env.context);
  await unchanged(env);
  assert.deepEqual(JSON.parse(await readFile(join(env.shared.root, 'inventory.json'), 'utf8')), {
    updatedAt: TIME, executorId: env.context.executorId, hostName: HOST,
    targets: [{ containerId: CONTAINER, name: 'java-fixture', currentVersion: '1.0', startedAt: BEFORE, versions: ['1.0', '2.0'] }],
  });
  const request = env.request();
  await env.put(request);
  await scanRequests(env.context);
  assert.deepEqual(await env.get(request), outcome(request, 'succeeded'));
  await rm(join(env.shared.results, `${request.id}.json`));
  await env.put({ ...request, version: '1.0' });
  await env.context.journal.recover(() => TIME);
  await scanRequests(env.context);
  assert.deepEqual(await env.get(request), outcome(request, 'succeeded'));
  assert.deepEqual(env.restartIds, [CONTAINER]);
  assert.equal(await readlink(join(env.mountDir, 'current')), 'releases/2.0');
});

test('没有可展示的主机名时仍可读取库存，主机名不能写入签名请求', async (t) => {
  const env = await fixture(t);
  for (const hostName of [undefined, 'forged\nname']) {
    await publishInventory({ ...env.context, hostName });
    const inventory = JSON.parse(await readFile(join(env.shared.root, 'inventory.json'), 'utf8'));
    assert.equal(Object.hasOwn(inventory, 'hostName'), false);
    assert.equal(inventory.executorId, env.context.executorId);
    assert.equal(inventory.targets.length, 1);
  }
  const request = env.request({ hostName: HOST });
  await env.put(request);
  await scanRequests(env.context);
  await assert.rejects(env.get(request), { code: 'ENOENT' });
  await unchanged(env);
});

test('旧签名请求可核对结果，但待执行且无运行代际时不检查或重启容器', async (t) => {
  const env = await fixture(t);
  const legacy = env.request({ expectedStartedAt: undefined });
  await env.put(legacy);
  await scanRequests(env.context);
  assert.deepEqual(await env.get(legacy), outcome(legacy, 'failed', 'target-changed'));
  assert.deepEqual(env.calls, []);
  await unchanged(env);
});

test('签名覆盖容器启动时间，拒绝篡改、移除或过时的运行代际', async (t) => {
  const env = await fixture(t);
  const stale = env.request({ expectedStartedAt: '2025-01-01T00:00:00.000Z' });
  const forged = env.request({ expectedStartedAt: stale.expectedStartedAt });
  const { expectedStartedAt, ...stripped } = env.request({ expectedStartedAt: BEFORE });
  await env.put(stale);
  await env.put({ ...forged, expectedStartedAt });
  await env.put(stripped);
  await scanRequests(env.context);
  assert.deepEqual(await env.get(stale), outcome(stale, 'failed', 'target-changed'));
  await assert.rejects(env.get(forged), { code: 'ENOENT' });
  await assert.rejects(env.get(stripped), { code: 'ENOENT' });
  await unchanged(env);
  const valid = env.request({ expectedStartedAt });
  await env.put(valid);
  await scanRequests(env.context);
  assert.deepEqual(await env.get(valid), outcome(valid, 'succeeded'));
  assert.deepEqual(env.restartIds, [CONTAINER]);
});

test('过时或同版本确认不重启，独立的新确认可人工回退', async (t) => {
  const env = await fixture(t);
  const upgrade = env.request();
  await env.put(upgrade);
  await scanRequests(env.context);
  assert.deepEqual(await env.get(upgrade), outcome(upgrade, 'succeeded'));
  const stale = env.request();
  const same = env.request({ expectedVersion: '2.0' });
  await env.put(stale);
  await env.put(same);
  await scanRequests(env.context);
  assert.deepEqual(await env.get(stale), outcome(stale, 'failed', 'target-changed'));
  assert.deepEqual(await env.get(same), outcome(same, 'failed', 'target-changed'));
  assert.deepEqual(env.restartIds, [CONTAINER]);
  const rollback = env.request({ version: '1.0', expectedVersion: '2.0', expectedStartedAt: '2026-01-01T00:00:01.000Z' });
  await env.put(rollback);
  await scanRequests(env.context);
  assert.deepEqual(await env.get(rollback), outcome(rollback, 'succeeded'));
  assert.equal(await readlink(join(env.mountDir, 'current')), 'releases/1.0');
  assert.deepEqual(env.restartIds, [CONTAINER, CONTAINER]);
});

test('摘要之后发现当前版本已变更，不覆盖人工变更', async (t) => {
  const env = await fixture(t);
  const { docker, restartIds } = mockDocker(env.mountDir, { beforeInspect: async (count) => {
    if (count !== 2) return;
    const current = join(env.mountDir, 'current');
    await rm(current);
    await symlink('releases/2.0', current);
  } });
  const request = env.request();
  await env.put(request);
  await scanRequests({ ...env.context, docker });
  assert.deepEqual(await env.get(request), outcome(request, 'failed', 'target-changed'));
  assert.deepEqual(restartIds, []);
  assert.equal(await readlink(join(env.mountDir, 'current')), 'releases/2.0');
});

test('写入隔离标记期间过期的请求不激活且不残留隔离', async (t) => {
  const env = await fixture(t);
  let now = TIME;
  const isolation = { ...env.context.isolation, async set(id, requestId) {
    await env.context.isolation.set(id, requestId);
    now = TIME + 120_000;
  } };
  const request = env.request();
  await env.put(request);
  await scanRequests({ ...env.context, isolation, now: () => now });
  assert.deepEqual(await env.get(request), { ...outcome(request, 'expired', 'expired'), updatedAt: now });
  assert.equal(await isolation.has(CONTAINER), false);
  await unchanged(env);
});

test('拒绝过期、未来、未批准容器及未知版本，明确返回结果', async (t) => {
  const env = await fixture(t);
  const cases = [
    [env.request({ submittedAt: TIME - 120_000 }), 'expired', 'expired'],
    [env.request({ submittedAt: TIME + 1 }), 'expired', 'expired'],
    [env.request({ executorId: randomUUID() }), 'expired', 'expired'],
    [env.request({ containerId: OTHER }), 'failed', 'target-changed'],
    [env.request({ version: 'not-approved' }), 'failed', 'version-unavailable'],
  ];
  for (const [request] of cases) await env.put(request);
  await scanRequests(env.context);
  for (const [request, state, code] of cases) assert.deepEqual(await env.get(request), outcome(request, state, code));
  assert.ok(env.calls.filter((args) => args.at(-2) === '--').every((args) => args.at(-1) === CONTAINER));
  await unchanged(env);
});

test('忽略符号链接、硬链接、字段注入、路径遍历、错误文件名及超限文件', async (t) => {
  const env = await fixture(t);
  const linked = env.request();
  const hardLinked = env.request();
  const external = join(env.root, 'external.json');
  await writeJson(external, linked);
  await symlink(external, join(env.shared.requests, `${linked.id}.json`));
  const externalHard = join(env.root, 'external-hard.json');
  await writeJson(externalHard, hardLinked);
  await link(externalHard, join(env.shared.requests, `${hardLinked.id}.json`));
  const forged = { ...env.request(), actor: '篡改的签名载荷' };
  const invalid = [env.request({ shell: '/bin/sh' }), env.request({ version: '../2.0' }), env.request({ expectedVersion: null }),
    forged, env.request({ containerId: `${CONTAINER}\n` }), env.request({ actor: 'x'.repeat(5000) }), linked, hardLinked];
  for (const request of invalid.slice(0, -2)) await env.put(request);
  const mismatched = env.request();
  await env.put(env.request(), `${mismatched.id}.json`);
  await scanRequests(env.context);
  for (const request of [...invalid, mismatched]) await assert.rejects(env.get(request), { code: 'ENOENT' });
  assert.deepEqual(env.calls, []);
  await unchanged(env);
});

test('变更插件内容或使用 Agent 目录符号链接不能通过总摘要批准', async (t) => {
  const env = await fixture(t);
  const release = join(env.mountDir, 'releases', '2.0');
  const plugin = join(release, 'plugins', 'fixture.jar');
  await writeFile(plugin, '被修改的插件');
  const first = env.request();
  await env.put(first);
  await scanRequests(env.context);
  assert.deepEqual(await env.get(first), outcome(first, 'failed', 'version-unavailable'));
  await rm(plugin);
  await symlink('../skywalking-agent.jar', plugin);
  await assert.rejects(hashRelease(release), /不受信任|独立普通文件/);
  await unchanged(env);
});

test('拒绝 ID 漂移、非运行、错误挂载、遮蔽路径及未声明 current JVM 选项', async (t) => {
  const checks = [
    { id: OTHER }, { inspectStatus: 'paused' }, { isWritable: true }, { source: '/another' }, { type: 'volume' },
    { extraMounts: [['bind', '/another', `${MOUNT_DESTINATION}/current`, false]] },
    { javaOptions: `JAVA_TOOL_OPTIONS=-javaagent:${MOUNT_DESTINATION}/skywalking-agent.jar` },
    { javaOptions: `JAVA_TOOL_OPTIONS=-Dquoted=" ${AGENT_OPTIONS.slice('JAVA_TOOL_OPTIONS='.length)} "` },
  ];
  for (const overrides of checks) await t.test(JSON.stringify(overrides), async (child) => {
    const env = await fixture(child, overrides);
    const request = env.request();
    await env.put(request);
    await scanRequests(env.context);
    assert.deepEqual(await env.get(request), outcome(request, 'failed', 'target-changed'));
    await unchanged(env);
  });
});

test('重启失败和健康失败只发布一次失败，不自动回退和重试', async (t) => {
  const cases = [[{ restartFails: true }, 'restart-failed'], [{ afterHealth: 'unhealthy' }, 'health-failed']];
  for (const [overrides, code] of cases) await t.test(code, async (child) => {
    const env = await fixture(child, overrides);
    const request = env.request();
    await env.put(request);
    await scanRequests(env.context);
    await scanRequests(env.context);
    assert.deepEqual(await env.get(request), outcome(request, 'failed', code));
    assert.equal(await readlink(join(env.mountDir, 'current')), 'releases/2.0');
    assert.deepEqual(env.restartIds, [CONTAINER]);
    const reopened = createIsolation(env.stateDir);
    assert.equal(await reopened.has(CONTAINER), true);
    const rollback = env.request({ version: '1.0', expectedVersion: '2.0', expectedStartedAt: '2026-01-01T00:00:01.000Z' });
    await env.put(rollback);
    await scanRequests({ ...env.context, isolation: reopened });
    assert.deepEqual(await env.get(rollback), outcome(rollback, 'failed', 'target-changed'));
    assert.deepEqual(env.restartIds, [CONTAINER]);
    await publishInventory(env.context);
    const inventory = JSON.parse(await readFile(join(env.shared.root, 'inventory.json'), 'utf8'));
    assert.deepEqual(inventory.targets, []);
    await reopened.clear(CONTAINER);
    assert.equal(await reopened.has(CONTAINER), false);
    assert.deepEqual(env.restartIds, [CONTAINER]);
  });
});

test('残留 running 标记恢复为 interrupted，不依赖请求文件；锁阻挡第二执行器', async (t) => {
  const env = await fixture(t);
  const request = env.request();
  const lock = join(env.root, 'lock');
  await withExecutorLock(lock, async () => {
    await assert.rejects(withExecutorLock(lock, () => assert.fail('锁未生效')), /已启动|残留锁/);
    await env.context.journal.store(`${request.id}.json`, outcome(request, 'running'));
    await env.context.isolation.set(CONTAINER, request.id);
  });
  const recovered = createJournal(env.stateDir, env.shared);
  await withExecutorLock(lock, () => recovered.recover(() => TIME));
  assert.deepEqual(await env.get(request), outcome(request, 'interrupted', 'interrupted'));
  await env.put(request);
  await scanRequests({ ...env.context, journal: recovered });
  await unchanged(env);
});

test('清单不能位于共享目录或通过链接读取，多个容器不能共用挂载', async (t) => {
  const env = await fixture(t);
  const { shared, stateDir, config, mountDir } = env;
  const approvals = { sharedRoot: shared.root, stateDir };
  const sharedConfig = join(shared.root, 'config.json');
  await writeFile(sharedConfig, await readFile(config));
  await assert.rejects(loadApprovals(sharedConfig, approvals), /通信和状态目录之外/);
  const symlinked = join(env.root, 'config-link.json');
  await symlink(config, symlinked);
  await assert.rejects(loadApprovals(symlinked, approvals), /符号链接/);
  const target = { containerId: CONTAINER, mountDir, versions: { '2.0': 'e'.repeat(64) } };
  await writeJson(config, { targets: [target, { ...target, containerId: OTHER }] });
  await assert.rejects(loadApprovals(config, approvals), /各自独占/);
});

test('共享同一 Agent 源或父目录的其他容器阻止下发且不进入库存', async (t) => {
  const env = await fixture(t, { otherSources: [] });
  const alias = join(env.root, 'mount-alias');
  await symlink(env.mountDir, alias);
  for (const source of [env.mountDir, env.root, alias]) {
    const { docker, restartIds } = mockDocker(env.mountDir, { otherSources: [source] });
    const context = { ...env.context, docker };
    await publishInventory(context);
    const inventory = JSON.parse(await readFile(join(env.shared.root, 'inventory.json'), 'utf8'));
    assert.deepEqual(inventory.targets, []);
    const request = env.request();
    await env.put(request);
    await scanRequests(context);
    assert.deepEqual(await env.get(request), outcome(request, 'failed', 'target-changed'));
    assert.deepEqual(restartIds, []);
  }
  await unchanged(env);
});

test('仅从共享目录外读取拥有权限的 32 字节原始签名密钥', async (t) => {
  const env = await fixture(t);
  assert.deepEqual(await readSigningKey(env.keyFile, env.shared.root), env.context.key);
  const sharedKey = join(env.shared.root, 'key');
  await writeFile(sharedKey, env.context.key, { mode: 0o600 });
  await assert.rejects(readSigningKey(sharedKey, env.shared.root), /不能位于共享目录/);
  const publicKey = join(env.root, 'public-key');
  await writeFile(publicKey, env.context.key, { mode: 0o644 });
  await assert.rejects(readSigningKey(publicKey, env.shared.root), /只读组/);
});

test('部署仅在显式设置共享目录时修改 Compose up 参数，不干预离线校验', async (t) => {
  const env = await fixture(t);
  const base = ['compose', '--env-file', '/dev/null', '--project-name', projectName, '--file', composeFile];
  const up = [...base, 'up', '--wait'];
  const config = [...base, 'config', '--images'];
  const variables = { PDA_AGENT_DELIVERY_DIR: env.shared.root, PDA_AGENT_DELIVERY_KEY_FILE: env.keyFile };
  assert.equal(deliveryComposeArgs(up, {}), up);
  assert.equal(deliveryComposeArgs(config, variables), config);
  assert.deepEqual(deliveryComposeArgs(up, variables), [...base,
    '--file', join(projectRoot, 'compose.agent-delivery.yaml'), 'up', '--wait']);
  assert.throws(() => deliveryComposeArgs(up, { PDA_AGENT_DELIVERY_DIR: 'relative' }), /绝对路径/);
});
