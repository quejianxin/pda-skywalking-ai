import assert from 'node:assert/strict';
import { test } from 'node:test';
import { projectName, projectRoot } from './docker.mjs';
import { mkdtempSync, rmSync, statSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { readEnvFile, writeEnvFile } from './env-file.mjs';
import { persistIngestEnv, prepareIngestEnv, resolveIngestEnv } from './ingest-env.mjs';
import { verifyProjectOwner, VOLUME_OWNER } from './project-guard.mjs';

const INGEST_VOLUME = `${projectName}_ingest-data`;
const SAMPLE_ENV = {
  PDA_INGEST_COLLECTOR_TOKEN: 'synthetic-collector',
  PDA_INGEST_OPS_TOKEN: 'synthetic-operations',
  PDA_INGEST_DB_PASSWORD: 'synthetic-database',
};

function dockerWithState({ directory = '', volume = '', owner = '' } = {}) {
  return ([command, action, ...args]) => {
    if (command === 'ps') return { status: 0, stdout: directory };
    assert.equal(command, 'volume');
    if (action === 'ls') return { status: 0, stdout: volume };
    assert.equal(action, 'inspect');
    assert.equal(args.at(-1), INGEST_VOLUME);
    return { status: 0, stdout: owner };
  };
}

test('新项目不采用其他实例的卷，原目录可识别没有容器的保留卷', () => {
  const unrelated = dockerWithState({ volume: 'unrelated_ingest-data' });
  const owned = dockerWithState({ volume: INGEST_VOLUME, owner: VOLUME_OWNER });
  assert.deepEqual(verifyProjectOwner(unrelated), { hasContainers: false, hasVolumes: false });
  assert.deepEqual(verifyProjectOwner(owned), { hasContainers: false, hasVolumes: true });
});

test('保留卷归属未知或与本目录不符时拒绝，容器存在也不替代卷校验', () => {
  const ownership = { volume: INGEST_VOLUME, directory: `${projectRoot}\n` };
  assert.throws(() => verifyProjectOwner(dockerWithState({ ...ownership, owner: 'different-owner' })), /归属未知/);
  assert.throws(() => verifyProjectOwner(dockerWithState({ volume: INGEST_VOLUME })), /归属未知/);
  assert.throws(() => verifyProjectOwner(dockerWithState({ directory: '/another/install\n' })), /不会覆盖现有容器/);
});

test('复用完整凭据，已有数据或文件不完整时拒绝重新生成', () => {
  const { PDA_INGEST_DB_PASSWORD: omitted, ...partial } = SAMPLE_ENV;
  const extra = { ...SAMPLE_ENV, PDA_M0_HORIZON_USERS: 'synthetic-unrelated' };
  assert.deepEqual(resolveIngestEnv(extra, false), SAMPLE_ENV);
  assert.throws(() => resolveIngestEnv({ ...SAMPLE_ENV, PDA_INGEST_DB_PASSWORD: '   ' }, false), /请恢复原文件/);
  assert.throws(() => resolveIngestEnv(partial, false), /请恢复原文件/);
  assert.throws(() => resolveIngestEnv(partial, true), /请恢复原文件/);
  assert.throws(() => resolveIngestEnv({}, false), /请恢复原文件/);
  const fresh = resolveIngestEnv(null, true);
  assert.deepEqual(Object.keys(fresh), Object.keys(SAMPLE_ENV));
  assert.equal(new Set(Object.values(fresh)).size, 3);
  assert.ok(Object.values(fresh).every((value) => /^[A-Za-z0-9_-]{32,}$/.test(value)));
});

test('排他初始化接入文件，启动前拒绝覆盖外部恢复的凭据或使用已变化的凭据', (t) => {
  const dir = mkdtempSync(join(tmpdir(), 'fusion-ingest-test-'));
  t.after(() => rmSync(dir, { recursive: true }));
  const path = join(dir, 'ingest.env');
  const prepared = prepareIngestEnv(true, path);
  persistIngestEnv(prepared, path);
  assert.equal(statSync(path).mode & 0o777, 0o600);
  assert.deepEqual(readEnvFile(path), prepared.env);
  const restored = { ...SAMPLE_ENV, PDA_INGEST_DB_PASSWORD: 'synthetic-restored' };
  writeEnvFile(path, restored);
  assert.throws(() => persistIngestEnv(prepared, path), /准备期间改变/);
  assert.deepEqual(readEnvFile(path), restored);
  const existing = prepareIngestEnv(false, path);
  persistIngestEnv(existing, path);
  writeEnvFile(path, SAMPLE_ENV);
  assert.throws(() => persistIngestEnv(existing, path), /准备期间改变/);
});
