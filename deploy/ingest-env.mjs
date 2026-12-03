import { randomBytes } from 'node:crypto';
import { join } from 'node:path';
import { stateDir } from './docker.mjs';
import { readEnvFile, writeEnvFile } from './env-file.mjs';

export const ingestEnvPath = join(stateDir, 'ingest.env');

const REQUIRED_KEYS = ['PDA_INGEST_COLLECTOR_TOKEN', 'PDA_INGEST_OPS_TOKEN', 'PDA_INGEST_DB_PASSWORD'];

const MISSING_ENV = '接入启动文件缺失或不完整；请恢复原文件，不会重新生成凭据';
const CHANGED_ENV = '接入启动文件在准备期间改变；未启动容器，请核对文件后重试';

export function resolveIngestEnv(existing = null, mayInitialize = false) {
  if (existing && REQUIRED_KEYS.every((key) => typeof existing[key] === 'string' && existing[key].trim())) {
    return Object.fromEntries(REQUIRED_KEYS.map((key) => [key, existing[key]]));
  }
  if (!mayInitialize || existing !== null) throw new Error(MISSING_ENV);
  return {
    PDA_INGEST_COLLECTOR_TOKEN: randomBytes(32).toString('base64url'),
    PDA_INGEST_OPS_TOKEN: randomBytes(32).toString('base64url'),
    PDA_INGEST_DB_PASSWORD: randomBytes(24).toString('base64url'),
  };
}

export function prepareIngestEnv(isFresh, path = ingestEnvPath) {
  const existing = readEnvFile(path, null);
  return { env: resolveIngestEnv(existing, isFresh), shouldCreate: existing === null };
}

export function persistIngestEnv({ env, shouldCreate }, path = ingestEnvPath) {
  if (shouldCreate) {
    try { writeEnvFile(path, env, { exclusive: true }); }
    catch (error) {
      if (error.code === 'EEXIST') throw new Error(CHANGED_ENV, { cause: error });
      throw error;
    }
    return;
  }
  const current = resolveIngestEnv(readEnvFile(path, null));
  if (!REQUIRED_KEYS.every((key) => current[key] === env[key])) throw new Error(CHANGED_ENV);
}
