import { readSync } from 'node:fs';

const BLOCK = 512;
const MAX_METADATA_BYTES = 256 * 1024;
const MAX_ENTRIES = 4096;
const MAX_END_PADDING = 20 * BLOCK;
const METADATA = new Set(['manifest.json', 'index.json', 'oci-layout', 'repositories']);
const OCI_NAME = 'io.containerd.image.name';
const OCI_TAG = 'org.opencontainers.image.ref.name';
const OCI_SUBJECT = 'io.containerd.manifest.subject';
const OCI_MANIFEST = 'application/vnd.oci.image.manifest.v1+json';
const DOCKER_MANIFEST = 'application/vnd.docker.distribution.manifest.v2+json';
const SHA = /^sha256:[0-9a-f]{64}$/;
const SAVE_PATH = /^(?:blobs(?:\/sha256(?:\/[0-9a-f]{64})?)?|[0-9a-f]{64}(?:\/(?:VERSION|json|layer\.tar))?|[0-9a-f]{64}\.json)$/;

function invalidArchive() {
  return new Error('Docker 归档标签或格式不符合发布清单，未导入镜像');
}

function readAt(fd, length, position) {
  const bytes = Buffer.alloc(length);
  if (readSync(fd, bytes, 0, length, position) !== length) throw invalidArchive();
  return bytes;
}

function readOctal(bytes) {
  const text = bytes.toString('ascii').replace(/\0.*$/, '').trim();
  if (!/^[0-7]+$/.test(text)) throw invalidArchive();
  const value = Number.parseInt(text, 8);
  if (!Number.isSafeInteger(value)) throw invalidArchive();
  return value;
}

function parseHeader(header) {
  // 只接受 docker save 的普通 USTAR 成员，不允许覆盖路径的扩展头、链接或特殊文件。
  const magic = header.toString('latin1', 257, 265);
  if (magic !== 'ustar\x0000' && magic !== 'ustar  \x00') throw invalidArchive();
  if (header.subarray(345, 500).some(Boolean) && magic === 'ustar\x0000') throw invalidArchive();
  const checksum = header.reduce((sum, byte, index) => sum + (index >= 148 && index < 156 ? 32 : byte), 0);
  if (readOctal(header.subarray(148, 156)) !== checksum) throw invalidArchive();
  const type = header[156];
  const isDirectory = type === 53;
  const path = header.toString('latin1', 0, 100).split('\0', 1)[0].replace(/\/$/, '');
  const size = readOctal(header.subarray(124, 136));
  if (![0, 48, 53].includes(type) || (isDirectory && (METADATA.has(path) || size !== 0))) throw invalidArchive();
  if (!METADATA.has(path) && !SAVE_PATH.test(path)) throw invalidArchive();
  return { path, size };
}

function archiveMetadata(fd, fileSize) {
  const metadata = new Map();
  const paths = new Set();
  for (let offset = 0; offset < fileSize && paths.size < MAX_ENTRIES;) {
    const header = readAt(fd, BLOCK, offset);
    if (!header.some(Boolean)) {
      const remaining = fileSize - offset;
      if (remaining < 2 * BLOCK || remaining > MAX_END_PADDING || remaining % BLOCK !== 0) throw invalidArchive();
      if (readAt(fd, remaining, offset).some(Boolean)) throw invalidArchive();
      return metadata;
    }
    const { path, size } = parseHeader(header);
    const start = offset + BLOCK;
    const next = start + Math.ceil(size / BLOCK) * BLOCK;
    if (paths.has(path) || !Number.isSafeInteger(next) || next > fileSize) throw invalidArchive();
    paths.add(path);
    if (METADATA.has(path)) metadata.set(path, readMetadata(fd, size, start));
    offset = next;
  }
  throw invalidArchive();
}

function readMetadata(fd, size, start) {
  if (size === 0 || size > MAX_METADATA_BYTES) throw invalidArchive();
  try { return JSON.parse(readAt(fd, size, start).toString('utf8')); }
  catch { throw invalidArchive(); }
}

function assertTags(tags, expected) {
  if (tags.length !== expected.length || new Set(tags).size !== expected.length || !expected.every((ref) => tags.includes(ref))) {
    throw invalidArchive();
  }
}

function normalizeRef(value) {
  if (typeof value !== 'string') throw invalidArchive();
  const prefix = 'docker.io/';
  const name = value.startsWith(prefix) ? value.slice(prefix.length) : value;
  // Docker Hub 只给单段镜像名称补上默认命名空间。
  return `${prefix}${name.includes('/') ? name : `library/${name}`}`;
}

function legacyTags(manifest) {
  if (!Array.isArray(manifest) || !manifest.every((row) => Array.isArray(row?.RepoTags) && row.RepoTags.length > 0)) {
    throw invalidArchive();
  }
  return manifest.flatMap(({ RepoTags }) => RepoTags.map(normalizeRef));
}

function ociTags(index) {
  if (index?.schemaVersion !== 2 || !Array.isArray(index.manifests) || index.annotations?.[OCI_NAME] !== undefined
    || index.annotations?.[OCI_TAG] !== undefined) throw invalidArchive();
  const rows = index.manifests;
  const tags = rows.filter((row) => row?.annotations?.[OCI_NAME] !== undefined);
  const subjects = new Set(tags.map(({ digest }) => digest));
  for (const row of rows) {
    if (![OCI_MANIFEST, DOCKER_MANIFEST].includes(row?.mediaType) || !SHA.test(row.digest)) throw invalidArchive();
    const annotations = row.annotations ?? {};
    if (annotations[OCI_NAME] === undefined && (annotations[OCI_TAG] !== undefined || !subjects.has(annotations[OCI_SUBJECT]))) {
      throw invalidArchive();
    }
  }
  return tags.map(({ annotations }) => {
    const ref = normalizeRef(annotations[OCI_NAME]);
    if (annotations[OCI_TAG] !== ref.split(':').at(-1)) throw invalidArchive();
    return ref;
  });
}

function repositoryTags(repositories) {
  if (!repositories || typeof repositories !== 'object' || Array.isArray(repositories)) throw invalidArchive();
  return Object.entries(repositories).flatMap(([repo, tags]) => {
    if (!tags || typeof tags !== 'object' || Array.isArray(tags)) throw invalidArchive();
    return Object.keys(tags).map((tag) => normalizeRef(`${repo}:${tag}`));
  });
}

export function verifyDockerArchiveTags(fd, size, expected) {
  const canonicalExpected = expected.map(normalizeRef);
  const files = archiveMetadata(fd, size);
  assertTags(legacyTags(files.get('manifest.json')), canonicalExpected);
  if (files.has('index.json') || files.has('oci-layout')) {
    if (files.get('oci-layout')?.imageLayoutVersion !== '1.0.0') throw invalidArchive();
    assertTags(ociTags(files.get('index.json')), canonicalExpected);
  }
  if (files.has('repositories')) assertTags(repositoryTags(files.get('repositories')), canonicalExpected);
}
