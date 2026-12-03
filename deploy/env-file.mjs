import { linkSync, mkdirSync, readFileSync, renameSync, unlinkSync, writeFileSync } from 'node:fs';
import { randomBytes } from 'node:crypto';
import { dirname } from 'node:path';

const LINE_PATTERN = /^([A-Z][A-Z0-9_]*)=(.*)$/;

/** 读取 KEY="VALUE" 形式的本地环境文件；文件不存在时返回空对象。 */
export function readEnvFile(path, missing = {}) {
  let text;
  try {
    text = readFileSync(path, 'utf8');
  } catch (error) {
    if (error.code === 'ENOENT') {
      return missing;
    }
    throw error;
  }
  const entries = {};
  for (const line of text.split('\n')) {
    const match = LINE_PATTERN.exec(line.trim());
    if (match) {
      entries[match[1]] = unquote(match[2]);
    }
  }
  return entries;
}

/**
 * 以 0600 权限原子写入环境文件。调用方保证值不含换行；
 * 这里再次校验，避免把密钥写成多行污染解析。
 */
export function writeEnvFile(path, entries, { exclusive = false } = {}) {
  const lines = Object.entries(entries).map(([key, value]) => {
    const text = String(value ?? '');
    if (/[\r\n]/.test(text)) {
      throw new Error(`环境变量 ${key} 含换行，已拒绝写入`);
    }
    return `${key}="${text.replace(/\\/g, '\\\\').replace(/"/g, '\\"')}"`;
  });
  mkdirSync(dirname(path), { recursive: true, mode: 0o700 });
  const temporary = `${path}.${randomBytes(4).toString('hex')}.tmp`;
  writeFileSync(temporary, `${lines.join('\n')}\n`, { flag: 'wx', mode: 0o600 });
  if (exclusive) {
    try { linkSync(temporary, path); } finally { unlinkSync(temporary); }
  } else {
    try { renameSync(temporary, path); } catch (error) { unlinkSync(temporary); throw error; }
  }
}

function unquote(value) {
  if (value.length >= 2 && value.startsWith('"') && value.endsWith('"')) {
    return value.slice(1, -1).replace(/\\(.)/g, '$1');
  }
  return value;
}
