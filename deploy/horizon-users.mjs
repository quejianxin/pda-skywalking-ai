import { argon2Sync, randomBytes } from 'node:crypto';
import { join } from 'node:path';
import { isDeepStrictEqual } from 'node:util';
import { stateDir } from './docker.mjs';
import { readEnvFile, writeEnvFile } from './env-file.mjs';

const USERS_ENV_PATH = join(stateDir, 'horizon.env');
const USERS_KEY = 'PDA_M0_HORIZON_USERS';
const CHANGED_ENV = '管理员启动文件在准备期间改变；未启动容器，请核对文件后重试';
const OPTIONAL_SETTINGS = {
  HORIZON_LOG_SOURCES_ALLOWED_BASE_URLS: '', PDA_M0_AI_ALLOWED_BASE_URLS: '',
  PDA_M0_AI_ALLOWED_BEDROCK_REGIONS: '', PDA_HORIZON_BUSINESS_MAPPING: '[]',
  PDA_HORIZON_COLLECTION_POLICY_VERSION: '',
  HORIZON_LOG_RULE_ENGINE_ENABLED: '0', HORIZON_LOG_INCIDENT_CAPTURE_ENABLED: '0',
  HORIZON_LOG_INCIDENT_CAPTURE_PRE_MINUTES: '5', HORIZON_LOG_INCIDENT_CAPTURE_POST_MINUTES: '10',
  HORIZON_LOG_INCIDENT_CAPTURE_RETENTION_DAYS: '7',
  HORIZON_LOG_RULE_CHANNELS: '[]', HORIZON_LOG_RULE_WEBHOOK_ALLOWED_HOSTS: '',
};
const DEFAULT_USER = 'admin';
const USERNAME_PATTERN = /^[A-Za-z0-9_.@-]{1,128}$/;
const INVALID_USERS = '管理员启动文件须包含非空、有效的本机账号名单';
const MIN_CUSTOM_PASSWORD_LENGTH = 12;
const DIAGNOSIS_ROLE = 'diagnosis-local-admin';
export const LOCAL_ROLES = JSON.stringify({ [DIAGNOSIS_ROLE]: [
  'diagnosis-task:read', 'diagnosis-task:write', 'diagnosis-audit:read',
  'collection:read', 'collection:write', 'diagnosis-policy:read', 'diagnosis-policy:write',
  'diagnosis-policy:approve', 'diagnosis-policy:quota-all', 'diagnosis-tools:read', 'diagnosis-tools:run',
] });

function hashPassword(password) {
  const memory = 65_536;
  const passes = 3;
  const parallelism = 1;
  const nonce = randomBytes(16);
  const hash = argon2Sync('argon2id', { message: password, nonce, memory, passes, parallelism, tagLength: 32 });
  const encode = (bytes) => bytes.toString('base64').replace(/=+$/, '');
  return `$argon2id$v=19$m=${memory},t=${passes},p=${parallelism}$${encode(nonce)}$${encode(hash)}`;
}

function readUsers(serialized) {
  let users;
  try { users = JSON.parse(serialized); } catch { throw new Error(INVALID_USERS); }
  if (!Array.isArray(users) || users.length === 0 || !users.every((user) =>
    typeof user?.username === 'string' && user.username.trim() && typeof user.passwordHash === 'string' && user.passwordHash.trim())) {
    throw new Error(INVALID_USERS);
  }
  return users;
}

function existingUsername(users) {
  if (users.length !== 1) throw new Error('无法确定现有本机管理员，请显式指定 PDA_M0_ADMIN_USER');
  return users[0].username;
}

/** 源码与离线安装共用出厂默认值；已有安装不重置账号或哈希。 */
export function resolveLocalUsers(existingUsers, env = process.env) {
  const { PDA_M0_ADMIN_USER: requestedUser, PDA_M0_ADMIN_PASSWORD: requestedPassword } = env;
  const saved = existingUsers ? readUsers(existingUsers) : null;
  if (saved && requestedUser === undefined && requestedPassword === undefined) {
    return { serializedUsers: existingUsers, isDefaultPassword: false };
  }
  const username = requestedUser ?? (saved ? existingUsername(saved) : DEFAULT_USER);
  if (!USERNAME_PATTERN.test(username)) throw new Error('管理员用户名格式不合法');
  const isDefaultPassword = !saved && username === DEFAULT_USER && requestedPassword === undefined;
  if (!isDefaultPassword && (!requestedPassword || requestedPassword.length < MIN_CUSTOM_PASSWORD_LENGTH)) {
    throw new Error('自定义管理员或更换凭据时需设置至少 12 字符的 PDA_M0_ADMIN_PASSWORD');
  }
  const passwordHash = hashPassword(isDefaultPassword ? DEFAULT_USER : requestedPassword);
  return { serializedUsers: JSON.stringify([{ username, passwordHash, roles: ['admin', DIAGNOSIS_ROLE] }]), isDefaultPassword };
}

export function prepareHorizonUsers(isFresh, path = USERS_ENV_PATH, overrides = process.env) {
  const original = readEnvFile(path, null);
  if ((!isFresh || original !== null) && !original?.[USERS_KEY]?.trim()) {
    throw new Error('管理员启动文件缺失或不完整；请恢复原文件，不会重新初始化管理员');
  }
  const { serializedUsers, isDefaultPassword } = resolveLocalUsers(original?.[USERS_KEY], overrides);
  const settings = Object.fromEntries(Object.entries(OPTIONAL_SETTINGS).map(([key, fallback]) =>
    [key, overrides[key] ?? original?.[key] ?? fallback]));
  const roles = original?.PDA_HORIZON_ROLES ?? LOCAL_ROLES;
  const env = { ...settings, [USERS_KEY]: serializedUsers, PDA_HORIZON_ROLES: roles };
  return { env, original, isDefaultPassword };
}

export function persistHorizonUsers({ env, original }, path = USERS_ENV_PATH) {
  if (original === null) {
    try { writeEnvFile(path, env, { exclusive: true }); }
    catch (error) {
      if (error.code === 'EEXIST') throw new Error(CHANGED_ENV, { cause: error });
      throw error;
    }
    return;
  }
  if (!isDeepStrictEqual(readEnvFile(path, null), original)) throw new Error(CHANGED_ENV);
  const updated = { ...original, ...env };
  if (!isDeepStrictEqual(updated, original)) writeEnvFile(path, updated);
}
