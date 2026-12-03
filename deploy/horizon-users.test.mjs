import assert from 'node:assert/strict';
import { argon2Sync } from 'node:crypto';
import { mkdtempSync, rmSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { test } from 'node:test';
import { readEnvFile, writeEnvFile } from './env-file.mjs';
import { LOCAL_ROLES, persistHorizonUsers, prepareHorizonUsers, resolveLocalUsers } from './horizon-users.mjs';

const STRONG_PASSWORD = 'fixture-only-strong-passphrase';

function matchesHash(serialized, password) {
  const [{ passwordHash }] = JSON.parse(serialized);
  const [, algorithm, version, params, salt, encoded] = passwordHash.split('$');
  assert.equal(algorithm, 'argon2id');
  assert.equal(version, 'v=19');
  const [memory, passes, parallelism] = params.split(',').map((part) => Number(part.split('=')[1]));
  const expected = Buffer.from(encoded, 'base64');
  return argon2Sync(algorithm, { message: password, nonce: Buffer.from(salt, 'base64'),
    memory, passes, parallelism, tagLength: expected.length }).equals(expected);
}

test('首次本机初始化默认账号，并分配显式诊断权限', () => {
  const { serializedUsers, isDefaultPassword } = resolveLocalUsers(undefined, {});
  assert.equal(isDefaultPassword, true);
  const [{ username, roles }] = JSON.parse(serializedUsers);
  assert.equal(username, 'admin');
  assert.deepEqual(roles, ['admin', 'diagnosis-local-admin']);
  assert.equal(JSON.parse(LOCAL_ROLES)[roles[1]].length, 11);
  assert.equal(matchesHash(serializedUsers, 'admin'), true);
  assert.deepEqual(resolveLocalUsers(serializedUsers, {}), { serializedUsers, isDefaultPassword: false });
});

test('用强口令初始化自定义账号，随后轮换口令时不改用户名', () => {
  const first = resolveLocalUsers(undefined, { PDA_M0_ADMIN_USER: 'fixture-admin', PDA_M0_ADMIN_PASSWORD: STRONG_PASSWORD });
  const next = resolveLocalUsers(first.serializedUsers, { PDA_M0_ADMIN_PASSWORD: `${STRONG_PASSWORD}-rotated` });
  assert.equal(JSON.parse(next.serializedUsers)[0].username, 'fixture-admin');
  assert.equal(next.isDefaultPassword, false);
  assert.equal(matchesHash(next.serializedUsers, STRONG_PASSWORD), false);
  assert.equal(matchesHash(next.serializedUsers, `${STRONG_PASSWORD}-rotated`), true);
});

test('拒绝弱口令和没有强口令的改名', () => {
  assert.throws(() => resolveLocalUsers(undefined, { PDA_M0_ADMIN_PASSWORD: 'admin' }), /至少 12 字符/);
  assert.throws(() => resolveLocalUsers(undefined, { PDA_M0_ADMIN_USER: 'fixture-admin' }), /至少 12 字符/);
  assert.throws(() => resolveLocalUsers(undefined, { PDA_M0_ADMIN_USER: 'invalid user' }), /用户名格式/);
});

test('出厂预置随安装落盘，下一次启动不重新生成', (t) => {
  const directory = mkdtempSync(join(tmpdir(), 'fusion-users-factory-'));
  t.after(() => rmSync(directory, { recursive: true }));
  const path = join(directory, 'horizon.env');
  const factory = prepareHorizonUsers(true, path, {});
  assert.equal(factory.isDefaultPassword, true);
  assert.equal(matchesHash(factory.env.PDA_M0_HORIZON_USERS, 'admin'), true);
  assert.equal(JSON.parse(factory.env.PDA_M0_HORIZON_USERS)[0].username, 'admin');
  assert.equal(factory.env.PDA_M0_HORIZON_USERS.includes('"password":'), false);
  persistHorizonUsers(factory, path);
  const next = prepareHorizonUsers(false, path, {});
  assert.equal(next.isDefaultPassword, false);
  assert.equal(next.env.PDA_M0_HORIZON_USERS, factory.env.PDA_M0_HORIZON_USERS);
});

test('空账号名单被拒绝，不以默认管理员覆盖已有配置', () => {
  for (const value of ['[]', '{}', 'not-json', '[{"username":"admin"}]']) {
    assert.throws(() => resolveLocalUsers(value, {}), /非空、有效的本机账号名单/);
  }
});

test('已有的账号、角色和本地附加配置在启动时保留', (t) => {
  const directory = mkdtempSync(join(tmpdir(), 'fusion-users-preserve-'));
  t.after(() => rmSync(directory, { recursive: true }));
  const path = join(directory, 'horizon.env');
  const input = resolveLocalUsers(undefined, { PDA_M0_ADMIN_USER: 'saved-user', PDA_M0_ADMIN_PASSWORD: STRONG_PASSWORD });
  const custom = { PDA_M0_HORIZON_USERS: input.serializedUsers,
    PDA_HORIZON_ROLES: '{"custom":["logs:read"]}', LOCAL_NOTE: 'keep-on-disk' };
  writeEnvFile(path, custom);
  const next = prepareHorizonUsers(false, path, {});
  assert.equal(next.env.PDA_M0_HORIZON_USERS, custom.PDA_M0_HORIZON_USERS);
  assert.equal(next.env.PDA_HORIZON_ROLES, custom.PDA_HORIZON_ROLES);
  assert.equal(Object.hasOwn(next.env, 'LOCAL_NOTE'), false);
  persistHorizonUsers(next, path);
  assert.deepEqual(readEnvFile(path), { ...next.env, ...custom });
});

test('拒绝覆盖准备镜像期间新增或更新的管理员配置', (t) => {
  const directory = mkdtempSync(join(tmpdir(), 'fusion-users-test-'));
  t.after(() => rmSync(directory, { recursive: true }));
  const path = join(directory, 'horizon.env');
  assert.throws(() => prepareHorizonUsers(false, path, {}), /缺失或不完整/);
  const fresh = prepareHorizonUsers(true, path, {});
  const restored = prepareHorizonUsers(true, path, { PDA_M0_ADMIN_USER: 'restored', PDA_M0_ADMIN_PASSWORD: STRONG_PASSWORD });
  persistHorizonUsers(restored, path);
  assert.throws(() => persistHorizonUsers(fresh, path), /准备期间改变/);
  assert.deepEqual(readEnvFile(path), restored.env);
  const existing = prepareHorizonUsers(false, path, { PDA_M0_ADMIN_PASSWORD: `${STRONG_PASSWORD}-rotated` });
  const edited = { ...restored.env, PDA_HORIZON_COLLECTION_POLICY_VERSION: 'restored-policy' };
  writeEnvFile(path, edited);
  assert.throws(() => persistHorizonUsers(existing, path), /准备期间改变/);
  assert.deepEqual(readEnvFile(path), edited);
  writeEnvFile(path, {});
  assert.throws(() => prepareHorizonUsers(true, path, {}), /缺失或不完整/);
});
