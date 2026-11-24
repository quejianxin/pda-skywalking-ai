import { randomBytes } from 'node:crypto';
import { join } from 'node:path';
import { projectRoot } from './docker.mjs';
import { readEnvFile, writeEnvFile } from './env-file.mjs';

export const ingestEnvPath = join(projectRoot, '.m0', 'ingest.env');

const REQUIRED_KEYS = ['PDA_INGEST_COLLECTOR_TOKEN', 'PDA_INGEST_OPS_TOKEN', 'PDA_INGEST_DB_PASSWORD'];

/**
 * 读取接入服务环境；缺失的令牌与数据库口令随机生成并落盘（0600，已被 Git 忽略）。
 * 已存在的值保持不变，避免重建后采集侧令牌与数据库口令失效。
 */
export function loadIngestEnv() {
  const existing = readEnvFile(ingestEnvPath);
  if (REQUIRED_KEYS.every((key) => existing[key])) {
    return existing;
  }
  const generated = {
    PDA_INGEST_COLLECTOR_TOKEN: randomBytes(32).toString('base64url'),
    PDA_INGEST_OPS_TOKEN: randomBytes(32).toString('base64url'),
    PDA_INGEST_DB_PASSWORD: randomBytes(24).toString('base64url'),
  };
  const env = Object.fromEntries(REQUIRED_KEYS.map((key) => [key, existing[key] || generated[key]]));
  writeEnvFile(ingestEnvPath, env);
  return env;
}
