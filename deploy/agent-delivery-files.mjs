import { randomUUID } from 'node:crypto';
import { constants, realpath } from 'node:fs';
import { lstat, mkdir, open, rename, rm } from 'node:fs/promises';
import { dirname, isAbsolute, join, relative, resolve, sep } from 'node:path';
import { promisify } from 'node:util';

// 使用系统解析消除 macOS 不区分大小写卷上的大小写别名。
export const canonicalPath = promisify(realpath.native);

export const CONTAINER_ID = /^[a-f0-9]{64}$/u;
export const VERSION = /^[a-zA-Z0-9][a-zA-Z0-9._-]{0,63}$/u;
export const REQUEST_ID = /^[a-f0-9]{8}(?:-[a-f0-9]{4}){3}-[a-f0-9]{12}$/u;
export const REQUEST_FILENAME = /^[a-f0-9]{8}(?:-[a-f0-9]{4}){3}-[a-f0-9]{12}\.json$/u;
export const DIR_ENV = 'PDA_AGENT_DELIVERY_DIR';
export const KEY_ENV = 'PDA_AGENT_DELIVERY_KEY_FILE';
export const SIGNATURE = /^[a-f0-9]{64}$/u;
const KEY_BYTES = 32;
const utf8 = new TextDecoder('utf-8', { fatal: true });

export function exactKeys(value, keys) {
  return value !== null && typeof value === 'object' && !Array.isArray(value)
    && Object.keys(value).length === keys.length && keys.every((key) => Object.hasOwn(value, key));
}

export function matches(pattern, value) {
  // JavaScript 的 $ 也可匹配末尾换行前，安全字段要求整串匹配。
  return typeof value === 'string' && pattern.exec(value)?.[0] === value;
}

export function overlaps(a, b) {
  const isWithin = (parent, child) => {
    const part = relative(parent, child);
    return part !== '..' && !part.startsWith(`..${sep}`) && !isAbsolute(part);
  };
  return isWithin(a, b) || isWithin(b, a);
}

export function isTrusted(stat) {
  return (stat.uid === 0 || stat.uid === process.getuid()) && (stat.mode & 0o022) === 0;
}

export async function trustedPath(path, type) {
  if (typeof path !== 'string' || !isAbsolute(path) || resolve(path) !== path || await canonicalPath(path) !== path) {
    throw new Error('需要规范的绝对路径，不能包含符号链接');
  }
  const stat = await lstat(path);
  if (!isTrusted(stat) || (type === 'directory' ? !stat.isDirectory() : !stat.isFile())) {
    throw new Error('宿主路径必须由执行帐号或 root 所有，且不可由组或其他用户写入');
  }
  for (let parent = dirname(path); parent !== dirname(parent); parent = dirname(parent)) {
    const info = await lstat(parent);
    if (!info.isDirectory() || (!isTrusted(info) && !(info.uid === 0 && (info.mode & 0o1000)))) {
      throw new Error('宿主路径的父目录不可信');
    }
  }
  return stat;
}

export async function getSharedPaths(root) {
  await trustedPath(root, 'directory');
  if (dirname(root) === root) throw new Error('共享目录不能是文件系统根目录');
  const requests = join(root, 'requests');
  const results = join(root, 'results');
  const stat = await lstat(requests);
  if (!stat.isDirectory() || await canonicalPath(requests) !== requests) throw new Error('requests 必须是预建的真实目录');
  await trustedPath(results, 'directory');
  return { root, requests, results };
}

export async function privateDirectory(path) {
  await mkdir(path, { mode: 0o700 }).catch((error) => {
    if (error.code !== 'EEXIST') throw error;
  });
  const stat = await trustedPath(path, 'directory');
  if (stat.uid !== process.getuid() || (stat.mode & 0o077) !== 0) {
    throw new Error('宿主私有状态目录必须由执行帐号所有且权限为 0700');
  }
}

export async function readSmallJson(path, maxBytes, { requireTrusted = false } = {}) {
  const handle = await open(path, constants.O_RDONLY | constants.O_NOFOLLOW | constants.O_NONBLOCK);
  try {
    const stat = await handle.stat();
    if (!stat.isFile() || stat.nlink !== 1 || stat.size > maxBytes || (requireTrusted && !isTrusted(stat))) {
      throw new TypeError('JSON 文件不是受支持的独立普通文件，或超过大小限制');
    }
    const buffer = Buffer.alloc(stat.size + 1);
    const { bytesRead } = await handle.read({ buffer });
    if (bytesRead !== stat.size) throw new TypeError('JSON 文件在读取时发生变化');
    return JSON.parse(utf8.decode(buffer.subarray(0, bytesRead)));
  } finally {
    await handle.close();
  }
}

export function isPrivateKey(stat) {
  return isTrusted(stat) && stat.isFile() && stat.nlink === 1 && stat.size === KEY_BYTES && (stat.mode & 0o137) === 0;
}

export async function readSigningKey(path, sharedRoot) {
  await trustedPath(path, 'file');
  if (overlaps(path, sharedRoot)) throw new Error('签名密钥不能位于共享目录中');
  const handle = await open(path, constants.O_RDONLY | constants.O_NOFOLLOW | constants.O_NONBLOCK);
  try {
    if (!isPrivateKey(await handle.stat())) throw new Error('签名密钥需为 32 字节的独立文件，仅 owner 和指定只读组可访问');
    const buffer = Buffer.alloc(KEY_BYTES + 1);
    const { bytesRead } = await handle.read({ buffer });
    if (bytesRead !== KEY_BYTES) throw new Error('签名密钥在读取时发生变化');
    return buffer.subarray(0, KEY_BYTES);
  } finally {
    await handle.close();
  }
}

export async function syncDirectory(path) {
  const handle = await open(path, constants.O_RDONLY | constants.O_DIRECTORY | constants.O_NOFOLLOW);
  try {
    await handle.sync();
  } finally {
    await handle.close();
  }
}

export async function writeJson(path, value, { durable = false, mode = 0o644 } = {}) {
  const directory = dirname(path);
  const temp = join(directory, `.${randomUUID()}.tmp`);
  const file = await open(temp, 'wx', mode);
  try {
    try {
      await file.chmod(mode);
      await file.writeFile(`${JSON.stringify(value)}\n`);
      if (durable) await file.sync();
    } finally {
      await file.close();
    }
    await rename(temp, path);
    if (durable) await syncDirectory(directory);
  } finally {
    await rm(temp, { force: true });
  }
}
