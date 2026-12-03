import assert from 'node:assert/strict';
import { execFileSync } from 'node:child_process';
import { mkdtempSync, readFileSync, renameSync, rmSync, symlinkSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { test } from 'node:test';
import { composeFile } from './docker.mjs';
import { ARCHIVE_NAME, MANIFEST_NAME, matchingReleaseAlreadyLoaded, offlineImageEnv, readRelease, sha256File,
  verifyImage, verifyLoadedImages, withVerifiedRelease } from './release-images.mjs';

const PLATFORM = 'linux/arm64';
const PROJECT_REVISION = 'a'.repeat(40);
const HORIZON_REVISION = 'b'.repeat(40);
const DIFF_ID = `sha256:${'c'.repeat(64)}`;
const RELEASE_ID = '9'.repeat(32);
const ENV = offlineImageEnv(RELEASE_ID);
const REFS = Object.values(ENV).sort();
const PROJECT_IMAGES = [ENV.PDA_FUSION_FIXTURE_IMAGE, ENV.PDA_FUSION_INGEST_IMAGE];
function writeArchive(directory, tags) {
  const metadata = join(directory, 'manifest.json');
  writeFileSync(metadata, JSON.stringify([{ RepoTags: tags }]));
  execFileSync('tar', ['--format', 'ustar', '-cf', join(directory, ARCHIVE_NAME), '-C', directory, 'manifest.json']);
}

function setup(t) {
  const directory = mkdtempSync(join(tmpdir(), 'fusion-release-test-'));
  t.after(() => rmSync(directory, { recursive: true }));
  const archive = join(directory, ARCHIVE_NAME);
  writeArchive(directory, REFS);
  const write = (manifest) => writeFileSync(join(directory, MANIFEST_NAME), JSON.stringify(manifest));
  const manifest = { version: 2, releaseId: RELEASE_ID, platform: PLATFORM, projectRevision: PROJECT_REVISION,
    horizonRevision: HORIZON_REVISION, composeSha256: sha256File(composeFile), archiveSha256: sha256File(archive),
    images: REFS.map((ref) => ({ ref, fingerprint: verifyImage(mockDocker(), ref, PLATFORM).fingerprint })) };
  write(manifest);
  return { directory, archive, manifest, write };
}

function mockDocker({ platform = PLATFORM, refs = REFS, horizonRevision = HORIZON_REVISION, projectRevision = PROJECT_REVISION,
  layer = DIFF_ID, existing = [], configDefaults = {}, cmd = ['/bin/start'] } = {}) {
  return (args) => {
    if (args[0] === 'compose') return { status: 0, stdout: refs.join('\n') };
    if (args[0] === 'version') return { status: 0, stdout: platform };
    if (args[1] === 'ls') return { status: 0, stdout: existing.join('\n') };
    assert.deepEqual(args.slice(0, 5), ['image', 'inspect', '--platform', PLATFORM, '--format']);
    assert.match(args[5], /\.RootFS\.Layers/);
    assert.doesNotMatch(args[5], /\.Id/);
    const ref = args.at(-1);
    const revision = ref === ENV.PDA_FUSION_HORIZON_IMAGE ? horizonRevision : PROJECT_IMAGES.includes(ref) ? projectRevision : '';
    const config = revision ? { Labels: { 'org.opencontainers.image.revision': revision }, Cmd: cmd } : { Cmd: cmd };
    return { status: 0, stdout: `${platform}\n${JSON.stringify([layer])}\n${JSON.stringify({ ...configDefaults, ...config })}` };
  };
}

test('离线导入使用已校验的同一个文件描述符', (t) => {
  const { directory, archive, manifest } = setup(t);
  const bytes = readFileSync(archive);
  const value = withVerifiedRelease(directory, mockDocker(), (fd, read) => {
    renameSync(archive, `${archive}.original`);
    writeFileSync(archive, '替换路径');
    assert.deepEqual(read, manifest);
    return readFileSync(fd);
  });
  assert.deepEqual(value, bytes);
  assert.doesNotThrow(() => verifyLoadedImages(mockDocker(), manifest));
});

test('拒绝隐式类型转换、旧版清单、重复镜像和符号链接', (t) => {
  const { directory, archive, manifest, write } = setup(t);
  write({ ...manifest, archiveSha256: [manifest.archiveSha256] });
  assert.throws(() => readRelease(directory), /清单格式/);
  write({ ...manifest, version: 1 });
  assert.throws(() => readRelease(directory), /清单格式/);
  const [first] = manifest.images;
  write({ ...manifest, images: [{ ...first, fingerprint: [first.fingerprint] }] });
  assert.throws(() => readRelease(directory), /非法或重复/);
  write({ ...manifest, images: [first, first] });
  assert.throws(() => readRelease(directory), /非法或重复/);
  write(manifest);
  renameSync(archive, `${archive}.original`);
  symlinkSync(`${archive}.original`, archive);
  assert.throws(() => withVerifiedRelease(directory, mockDocker(), assert.fail), { code: 'ELOOP' });
});

test('镜像集合、发布号、平台、Compose 或归档哈希不符时不导入', (t) => {
  const { directory, archive, manifest, write } = setup(t);
  const check = (docker) => withVerifiedRelease(directory, docker, assert.fail);
  assert.throws(() => check(mockDocker({ refs: REFS.slice(1) })), /镜像或 Docker 平台/);
  assert.throws(() => check(mockDocker({ platform: 'linux/amd64' })), /镜像或 Docker 平台/);
  write({ ...manifest, releaseId: '8'.repeat(32) });
  assert.throws(() => check(mockDocker()), /镜像或 Docker 平台/);
  write({ ...manifest, composeSha256: '0'.repeat(64) });
  assert.throws(() => check(mockDocker()), /compose.yaml/);
  write(manifest);
  writeFileSync(archive, '损坏');
  assert.throws(() => check(mockDocker()), /归档 SHA-256/);
});

test('归档哈希正确但多带了标签时，在导入前拒绝', (t) => {
  const { directory, archive, manifest, write } = setup(t);
  writeArchive(directory, [...REFS, 'pda-horizon-ui:another-release']);
  write({ ...manifest, archiveSha256: sha256File(archive) });
  assert.throws(() => withVerifiedRelease(directory, mockDocker(), assert.fail), /Docker 归档标签或格式/);
});

test('完整 Docker Hub 名称与简写等价，但仓库命名空间保留', (t) => {
  const { directory, archive, manifest, write } = setup(t);
  const qualified = REFS.map((ref) => `docker.io/${ref.includes('/') ? ref : `library/${ref}`}`);
  const update = (tags) => {
    writeArchive(directory, tags);
    write({ ...manifest, archiveSha256: sha256File(archive) });
  };
  update(qualified);
  assert.equal(withVerifiedRelease(directory, mockDocker(), () => 'verified'), 'verified');
  update(qualified.map((ref) => ref.replace('docker.io/pda-offline/', 'docker.io/other-team/')));
  assert.throws(() => withVerifiedRelease(directory, mockDocker(), assert.fail), /Docker 归档标签或格式/);
});

test('指纹兼容缺省字段，拒绝镜像层、运行配置或提交不匹配', (t) => {
  const { manifest } = setup(t);
  assert.doesNotThrow(() => verifyLoadedImages(mockDocker({ configDefaults: { ArgsEscaped: false, Env: null, Volumes: {} } }), manifest));
  assert.throws(() => verifyLoadedImages(mockDocker({ layer: `sha256:${'d'.repeat(64)}` }), manifest), /镜像内容/);
  assert.throws(() => verifyLoadedImages(mockDocker({ cmd: ['/bin/changed'] }), manifest), /镜像内容/);
  assert.throws(() => verifyLoadedImages(mockDocker({ horizonRevision: PROJECT_REVISION }), manifest), /源码提交不匹配/);
  assert.throws(() => verifyLoadedImages(mockDocker({ projectRevision: HORIZON_REVISION }), manifest), /源码提交不匹配/);
});

test('拒绝覆盖冲突的同发布镜像，不影响其他发布，完整已核验的发布可复用', (t) => {
  const { manifest } = setup(t);
  const foreign = Object.values(offlineImageEnv('8'.repeat(32)));
  assert.equal(matchingReleaseAlreadyLoaded(mockDocker({ existing: foreign }), manifest), false);
  assert.equal(matchingReleaseAlreadyLoaded(mockDocker({ existing: [...foreign, ...REFS] }), manifest), true);
  assert.throws(() => matchingReleaseAlreadyLoaded(mockDocker({ existing: REFS.slice(1) }), manifest), /部分镜像/);
  assert.throws(() => matchingReleaseAlreadyLoaded(mockDocker({ existing: REFS, cmd: ['/bin/changed'] }), manifest), /镜像内容/);
});
