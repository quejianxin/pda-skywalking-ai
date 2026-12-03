import { createHash, randomUUID } from 'node:crypto';
import { constants } from 'node:fs';
import { lstat, open, readdir, readlink, rename, rm, symlink } from 'node:fs/promises';
import { basename, join } from 'node:path';
import { CONTAINER_ID, exactKeys, isTrusted, matches, overlaps, readSmallJson, syncDirectory,
  trustedPath, VERSION } from './agent-delivery-files.mjs';

const DIGEST = /^[a-f0-9]{64}$/u;
const MAX_CONFIG_BYTES = 128 * 1024;
const MAX_TARGETS = 16;
const MAX_VERSIONS = 64;
const AGENT_JAR = 'skywalking-agent.jar';
const RELEASES = 'releases';
const utf8 = new TextDecoder('utf-8', { fatal: true, ignoreBOM: true });

async function approvedTarget(value, protectedPaths) {
  if (!exactKeys(value, ['containerId', 'mountDir', 'versions']) || !matches(CONTAINER_ID, value.containerId)
      || value.versions === null || typeof value.versions !== 'object' || Array.isArray(value.versions)) {
    throw new Error('批准目标需要完整的容器 ID、独占挂载目录和版本摘要映射');
  }
  const entries = Object.entries(value.versions);
  if (!entries.length || entries.length > MAX_VERSIONS
      || entries.some(([version, digest]) => !matches(VERSION, version) || !matches(DIGEST, digest))) {
    throw new Error('批准版本或 SHA-256 摘要无效');
  }
  await trustedPath(value.mountDir, 'directory');
  await trustedPath(join(value.mountDir, RELEASES), 'directory');
  if (protectedPaths.some((path) => overlaps(path, value.mountDir))) throw new Error('挂载目录和通信、配置或状态路径不能重叠');
  return { containerId: value.containerId, mountDir: value.mountDir, versions: new Map(entries) };
}

export async function loadApprovals(path, { sharedRoot, stateDir, keyFile }) {
  await trustedPath(path, 'file');
  if (overlaps(path, sharedRoot) || overlaps(path, stateDir)) throw new Error('批准清单必须位于通信和状态目录之外');
  const data = await readSmallJson(path, MAX_CONFIG_BYTES, { requireTrusted: true });
  if (!exactKeys(data, ['targets']) || !Array.isArray(data.targets) || data.targets.length > MAX_TARGETS) {
    throw new Error(`批准清单必须包含 targets 数组，最多 ${MAX_TARGETS} 个目标`);
  }
  const protectedPaths = [path, sharedRoot, stateDir, ...(keyFile ? [keyFile] : [])];
  const targets = await Promise.all(data.targets.map((target) => approvedTarget(target, protectedPaths)));
  for (const [index, target] of targets.entries()) {
    if (targets.slice(0, index).some((other) => other.containerId === target.containerId || overlaps(other.mountDir, target.mountDir))) {
      throw new Error('容器 ID 和 Agent 挂载目录必须各自独占');
    }
  }
  return new Map(targets.map((target) => [target.containerId, target]));
}

async function hashFile(path, stat) {
  if (!stat.isFile() || stat.nlink !== 1) throw new Error('发行物只允许独立普通文件和目录');
  const handle = await open(path, constants.O_RDONLY | constants.O_NOFOLLOW | constants.O_NONBLOCK);
  try {
    const opened = await handle.stat();
    if (opened.ino !== stat.ino || opened.dev !== stat.dev || !opened.isFile()) throw new Error('发行文件在校验期间被替换');
    const digest = createHash('sha256');
    for await (const chunk of handle.createReadStream({ autoClose: false })) digest.update(chunk);
    const after = await handle.stat();
    if (after.size !== stat.size || after.mtimeMs !== stat.mtimeMs || after.ctimeMs !== stat.ctimeMs) {
      throw new Error('发行文件在校验期间被修改');
    }
    return digest.digest('hex');
  } finally {
    await handle.close();
  }
}

async function hashEntry(digest, root, relativeName) {
  const path = join(root, relativeName);
  const stat = await lstat(path);
  if (!isTrusted(stat)) throw new Error('发行物不能由不受信任的用户或组写入');
  if (!stat.isDirectory()) {
    digest.update(`${JSON.stringify(['file', relativeName, stat.mode & 0o777, await hashFile(path, stat)])}\n`);
    return;
  }
  digest.update(`${JSON.stringify(['directory', relativeName, stat.mode & 0o777])}\n`);
  const names = (await readdir(path, { encoding: 'buffer' })).sort(Buffer.compare);
  for (const name of names) await hashEntry(digest, root, join(relativeName, utf8.decode(name)));
  const after = await lstat(path);
  if (after.ino !== stat.ino || after.dev !== stat.dev || after.mtimeMs !== stat.mtimeMs || after.ctimeMs !== stat.ctimeMs) {
    throw new Error('发行目录在校验期间被修改');
  }
}

async function checkJar(releaseDir) {
  const jar = await lstat(join(releaseDir, AGENT_JAR));
  if (!jar.isFile() || jar.nlink !== 1 || jar.size === 0 || !isTrusted(jar)) throw new Error('发行物缺少可用的 Agent JAR');
}

export async function hashRelease(releaseDir) {
  await trustedPath(releaseDir, 'directory');
  await checkJar(releaseDir);
  const digest = createHash('sha256');
  await hashEntry(digest, releaseDir, '');
  return digest.digest('hex');
}

function releasePath(mountDir, version) {
  if (!matches(VERSION, version)) throw new Error('版本无效');
  return join(mountDir, RELEASES, version);
}

export async function currentVersion(mountDir) {
  const path = join(mountDir, 'current');
  const link = await readlink(path).catch((error) => {
    if (error.code === 'ENOENT') return null;
    throw error;
  });
  if (link === null) return null;
  const version = basename(link);
  if (link !== `${RELEASES}/${version}`) throw new Error('current 必须是指向 releases/<版本> 的相对符号链接');
  const release = releasePath(mountDir, version);
  await trustedPath(release, 'directory');
  await checkJar(release);
  return version;
}

export async function installedVersions(target) {
  await trustedPath(join(target.mountDir, RELEASES), 'directory');
  const versions = await Promise.all([...target.versions.keys()].map(async (version) => {
    const path = releasePath(target.mountDir, version);
    try {
      await trustedPath(path, 'directory');
      await checkJar(path);
      return version;
    } catch {
      return null;
    }
  }));
  return versions.filter((version) => version !== null).sort();
}

export async function hasApprovedRelease(target, version) {
  const approved = target.versions.get(version);
  return approved !== undefined && approved === await hashRelease(releasePath(target.mountDir, version));
}

export async function activateRelease(mountDir, version, expectedVersion, stopCode) {
  const release = releasePath(mountDir, version);
  await trustedPath(release, 'directory');
  const temp = join(mountDir, `.current-${randomUUID()}`);
  await symlink(`${RELEASES}/${version}`, temp);
  try {
    if (await currentVersion(mountDir) !== expectedVersion) return 'target-changed';
    const code = stopCode();
    if (code) return code;
    await rename(temp, join(mountDir, 'current'));
    await syncDirectory(mountDir);
    return undefined;
  } finally {
    await rm(temp, { force: true });
  }
}
