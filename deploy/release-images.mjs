import { createHash } from 'node:crypto';
import { closeSync, constants, fstatSync, openSync, readFileSync, readSync } from 'node:fs';
import { join } from 'node:path';
import { composeFile, projectName } from './docker.mjs';
import { verifyDockerArchiveTags } from './archive-tags.mjs';

export const ARCHIVE_NAME = 'images.tar';
export const MANIFEST_NAME = 'images.json';
export const LOCAL_SERVICES = {
  horizon: ['PDA_FUSION_HORIZON_IMAGE', 'pda-horizon-ui'],
  mservice: ['PDA_FUSION_FIXTURE_IMAGE', 'pda-m0-fixture'],
  ingest: ['PDA_FUSION_INGEST_IMAGE', 'pda-m1-ingest'],
};
export const PINNED_SERVICES = {
  banyandb: ['PDA_FUSION_BANYANDB_IMAGE', 'pda-offline/banyandb'],
  oap: ['PDA_FUSION_OAP_IMAGE', 'pda-offline/oap'],
  'ingest-db': ['PDA_FUSION_POSTGRES_IMAGE', 'pda-offline/postgres'],
};
const RELEASE_SERVICES = { ...LOCAL_SERVICES, ...PINNED_SERVICES };
const RELEASE_ID = /^[0-9a-f]{32}$/;
const SOURCE_TAG = `source-${projectName}`;
export const COMPOSE = ['compose', '--env-file', '/dev/null', '--project-name', projectName, '--file', composeFile];
export const ONLINE_IMAGE_ENV = {
  ...Object.fromEntries(Object.values(PINNED_SERVICES).map(([key]) => [key, ''])),
  ...makeImageEnv(LOCAL_SERVICES, SOURCE_TAG),
};
export const HORIZON_IMAGE = ONLINE_IMAGE_ENV.PDA_FUSION_HORIZON_IMAGE;
export const PROJECT_IMAGES = [ONLINE_IMAGE_ENV.PDA_FUSION_FIXTURE_IMAGE, ONLINE_IMAGE_ENV.PDA_FUSION_INGEST_IMAGE];

function makeImageEnv(services, tag) {
  return Object.fromEntries(Object.values(services).map(([key, repo]) => [key, `${repo}:${tag}`]));
}

export function offlineImageEnv(releaseId) {
  if (!matches(releaseId, RELEASE_ID)) throw new Error('离线发布号格式无效');
  return makeImageEnv(RELEASE_SERVICES, `release-${releaseId}`);
}
// 仅供 Compose 展开镜像清单、构建及停止，不用于启动容器。
export const CONFIG_ENV = {
  PDA_M0_HORIZON_USERS: '[]',
  PDA_INGEST_COLLECTOR_TOKEN: 'config-only', PDA_INGEST_OPS_TOKEN: 'config-only', PDA_INGEST_DB_PASSWORD: 'config-only',
};
const REVISION = /^[0-9a-f]{40}$/;
const LAYER_DIGEST = /^sha256:[0-9a-f]{64}$/;
const IMAGE_REF = /^[a-zA-Z0-9][a-zA-Z0-9_.:/@-]{0,254}$/;
const HASH = /^[0-9a-f]{64}$/;
const PLATFORM = /^linux\/(?:arm64|amd64)$/;
const MAX_MANIFEST_BYTES = 16 * 1024;
const COPY_BUFFER_BYTES = 1024 * 1024;
const COMMAND_TIMEOUT = 30_000;

function matches(value, pattern) {
  return typeof value === 'string' && pattern.test(value);
}

export function requireRevision(value, description) {
  if (!matches(value, REVISION)) throw new Error(`${description} 必须是 40 位完整 Git 提交号`);
  return value;
}

export function dockerText(docker, args, envOverrides) {
  const result = docker(args, { envOverrides, encoding: 'utf8', stdio: ['ignore', 'pipe', 'inherit'], timeout: COMMAND_TIMEOUT });
  if (result.error || result.status !== 0) throw new Error(`Docker ${args[0]} 检查失败`, { cause: result.error });
  return result.stdout.trim();
}

export function dockerPlatform(docker) {
  const platform = dockerText(docker, ['version', '--format', '{{.Server.Os}}/{{.Server.Arch}}']);
  if (!matches(platform, PLATFORM)) throw new Error(`暂不支持 Docker 平台：${platform}`);
  return platform;
}

export function requiredImages(docker, imageEnv) {
  const output = dockerText(docker, [...COMPOSE, 'config', '--images'], { ...CONFIG_ENV, ...imageEnv });
  return [...new Set(output.split(/\s+/).filter(Boolean))].sort();
}

export function onlineServiceImages(docker) {
  const output = dockerText(docker, [...COMPOSE, 'config', '--format', 'json'], { ...CONFIG_ENV, ...ONLINE_IMAGE_ENV });
  const { services } = JSON.parse(output);
  return Object.fromEntries(Object.keys(PINNED_SERVICES).map((service) => {
    const ref = services?.[service]?.image;
    if (!matches(ref, IMAGE_REF) || !/@sha256:[0-9a-f]{64}$/.test(ref)) {
      throw new Error(`在线服务没有固定镜像摘要：${service}`);
    }
    return [service, ref];
  }));
}

function orderedJson(value) {
  if (Array.isArray(value)) return value.map(orderedJson);
  if (!value || typeof value !== 'object') return value;
  return Object.fromEntries(Object.keys(value).sort().map((key) => [key, orderedJson(value[key])]));
}

function canonicalConfig(config) {
  return orderedJson(Object.fromEntries(Object.entries(config).filter(([, entry]) =>
    entry != null && entry !== '' && entry !== false && entry !== 0
    && (typeof entry !== 'object' || Object.keys(entry).length > 0))));
}

function parseImageJson(json, ref) {
  try { return JSON.parse(json); } catch { throw new Error(`镜像信息不可识别：${ref}`); }
}

function inspectImage(docker, ref, platform) {
  // 丢弃 Docker 镜像存储特有的 .Id；使用未压缩层和运行配置核对镜像内容。
  const format = '{{.Os}}/{{.Architecture}}\n{{json .RootFS.Layers}}\n{{json .Config}}';
  const args = ['image', 'inspect', '--platform', platform, '--format', format, ref];
  const [actualPlatform, rawLayers, rawConfig] = dockerText(docker, args).split('\n');
  const layers = parseImageJson(rawLayers, ref);
  const config = parseImageJson(rawConfig, ref);
  if (!matches(actualPlatform, PLATFORM) || !Array.isArray(layers) || !layers.length
      || !layers.every((layer) => matches(layer, LAYER_DIGEST)) || !config || Array.isArray(config) || typeof config !== 'object') {
    throw new Error(`镜像信息不可识别：${ref}`);
  }
  const fingerprint = createHash('sha256').update(JSON.stringify([actualPlatform, layers, canonicalConfig(config)])).digest('hex');
  return { fingerprint, platform: actualPlatform, revision: config.Labels?.['org.opencontainers.image.revision'] };
}

export function verifyImage(docker, ref, platform, revision) {
  const image = inspectImage(docker, ref, platform);
  if (image.platform !== platform || (revision && image.revision !== revision)) {
    throw new Error(`镜像架构或源码提交不匹配，请用指定的提交重新构建：${ref}`);
  }
  return image;
}

function openRegular(path) {
  const fd = openSync(path, constants.O_RDONLY | constants.O_NOFOLLOW | constants.O_NONBLOCK);
  try {
    const stat = fstatSync(fd);
    if (!stat.isFile()) throw new Error('发布文件必须是普通文件');
    return { fd, stat };
  } catch (error) {
    closeSync(fd);
    throw error;
  }
}

function sha256Fd(fd) {
  const hash = createHash('sha256');
  const buffer = Buffer.alloc(COPY_BUFFER_BYTES);
  let position = 0;
  for (let size = readSync(fd, buffer, 0, buffer.length, position); size > 0;
    size = readSync(fd, buffer, 0, buffer.length, position)) {
    hash.update(buffer.subarray(0, size));
    position += size;
  }
  return hash.digest('hex');
}

export function sha256File(path) {
  const { fd } = openRegular(path);
  try { return sha256Fd(fd); } finally { closeSync(fd); }
}

function isManifestHeader(manifest) {
  return manifest?.version === 2 && matches(manifest.releaseId, RELEASE_ID) && matches(manifest.platform, PLATFORM)
    && matches(manifest.archiveSha256, HASH) && matches(manifest.composeSha256, HASH)
    && Array.isArray(manifest.images) && manifest.images.length > 0;
}

function parseRelease(text) {
  const manifest = JSON.parse(text);
  if (!isManifestHeader(manifest)) throw new Error('离线镜像清单格式无效');
  requireRevision(manifest.projectRevision, '部署源码提交');
  requireRevision(manifest.horizonRevision, 'Horizon 源码提交');
  if (!manifest.images.every((image) => matches(image?.ref, IMAGE_REF) && matches(image?.fingerprint, HASH))
      || new Set(manifest.images.map(({ ref }) => ref)).size !== manifest.images.length) {
    throw new Error('离线镜像清单包含非法或重复的镜像引用');
  }
  return manifest;
}

export function readRelease(directory) {
  const { fd, stat } = openRegular(join(directory, MANIFEST_NAME));
  try {
    if (stat.size > MAX_MANIFEST_BYTES) throw new Error('离线镜像清单过大');
    const bytes = Buffer.alloc(MAX_MANIFEST_BYTES + 1);
    const size = readSync(fd, bytes, 0, bytes.length, 0);
    if (size !== stat.size) throw new Error('离线镜像清单读取期间发生变化');
    return parseRelease(bytes.toString('utf8', 0, size));
  } finally { closeSync(fd); }
}

export function withVerifiedRelease(directory, docker, load) {
  const manifest = readRelease(directory);
  const imageEnv = offlineImageEnv(manifest.releaseId);
  const expected = Object.values(imageEnv).sort();
  const listed = manifest.images.map(({ ref }) => ref).sort();
  const configured = requiredImages(docker, imageEnv);
  if (JSON.stringify(expected) !== JSON.stringify(listed) || JSON.stringify(expected) !== JSON.stringify(configured)
      || manifest.platform !== dockerPlatform(docker)) {
    throw new Error('离线镜像清单与部署镜像或 Docker 平台不匹配');
  }
  if (sha256File(composeFile) !== manifest.composeSha256) throw new Error('compose.yaml 与离线版本不匹配');
  const { fd, stat } = openRegular(join(directory, ARCHIVE_NAME));
  try {
    const sha = sha256Fd(fd);
    if (sha === manifest.archiveSha256) verifyDockerArchiveTags(fd, stat.size, expected);
    const after = fstatSync(fd);
    if (sha !== manifest.archiveSha256 || stat.size !== after.size || stat.mtimeMs !== after.mtimeMs) {
      throw new Error('镜像归档 SHA-256 校验失败');
    }
    // 通过同一个描述符导入，避免校验后重新按路径打开另一个文件。
    return load(fd, manifest);
  } finally { closeSync(fd); }
}

export function listImageRefs(docker) {
  return new Set(dockerText(docker, ['image', 'ls', '--format', '{{.Repository}}:{{.Tag}}']).split('\n'));
}

export function matchingReleaseAlreadyLoaded(docker, manifest) {
  const present = listImageRefs(docker);
  const existing = manifest.images.filter(({ ref }) => present.has(ref));
  if (existing.length === 0) return false;
  const env = offlineImageEnv(manifest.releaseId);
  for (const image of existing) verifyReleaseImage(docker, manifest, env, image);
  if (existing.length !== manifest.images.length) throw new Error('此发布只导入了部分镜像；请使用完整的新发布包恢复');
  return true;
}

function verifyReleaseImage(docker, manifest, env, { ref, fingerprint }) {
  const revision = ref === env.PDA_FUSION_HORIZON_IMAGE ? manifest.horizonRevision
    : [env.PDA_FUSION_FIXTURE_IMAGE, env.PDA_FUSION_INGEST_IMAGE].includes(ref) ? manifest.projectRevision : undefined;
  const image = verifyImage(docker, ref, manifest.platform, revision);
  if (image.fingerprint !== fingerprint) throw new Error(`镜像内容与发布清单不匹配：${ref}`);
}

export function verifyLoadedImages(docker, manifest) {
  const env = offlineImageEnv(manifest.releaseId);
  for (const image of manifest.images) verifyReleaseImage(docker, manifest, env, image);
}

export function runDocker(docker, args, options = {}) {
  const result = docker(args, { stdio: 'inherit', ...options });
  if (result.error || result.status !== 0) throw new Error(`Docker ${args[0]} 执行失败`, { cause: result.error });
}
