import { spawnSync } from 'node:child_process';
import { randomBytes } from 'node:crypto';
import { mkdirSync, mkdtempSync, rmSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join, resolve } from 'node:path';
import { composeFile, localDocker } from './docker.mjs';
import { verifyProjectOwner, withProjectLock } from './project-guard.mjs';
import { extractProjectFiles, projectRevision, RELEASE_FILES } from './project-source.mjs';
import { ARCHIVE_NAME, dockerPlatform, listImageRefs, LOCAL_SERVICES, MANIFEST_NAME, offlineImageEnv,
  ONLINE_IMAGE_ENV, onlineServiceImages, PINNED_SERVICES, requiredImages, requireRevision, runDocker,
  sha256File, verifyImage, verifyLoadedImages, withVerifiedRelease } from './release-images.mjs';

const SAVE_TIMEOUT = 600_000;

function releaseImages(docker, versions, imageEnv) {
  const pinned = onlineServiceImages(docker);
  const local = Object.entries(LOCAL_SERVICES).map(([service, [key]]) => ({
    key, source: ONLINE_IMAGE_ENV[key], revision: service === 'horizon' ? versions.horizonRevision : versions.projectRevision,
  }));
  const upstream = Object.entries(PINNED_SERVICES).map(([service, [key]]) => ({ key, source: pinned[service] }));
  const available = listImageRefs(docker);
  const images = [...local, ...upstream].map(({ key, source, revision }) => {
    const ref = imageEnv[key];
    if (available.has(ref)) throw new Error(`发布镜像标签已占用：${ref}`);
    return { ref, source, fingerprint: verifyImage(docker, source, versions.platform, revision).fingerprint };
  });
  for (const { source, ref } of images) runDocker(docker, ['image', 'tag', source, ref]);
  return images.map(({ ref, fingerprint }) => ({ ref, fingerprint }));
}

function makeManifest(docker, versions, directory) {
  const imageEnv = offlineImageEnv(versions.releaseId);
  const wanted = requiredImages(docker, imageEnv);
  if (JSON.stringify(Object.values(imageEnv).sort()) !== JSON.stringify(wanted)) {
    throw new Error('离线归档的镜像集合与 Compose 不一致');
  }
  const images = releaseImages(docker, versions, imageEnv);
  const manifest = { version: 2, ...versions, images, composeSha256: sha256File(join(directory, 'compose.yaml')) };
  verifyLoadedImages(docker, manifest);
  const archive = join(directory, ARCHIVE_NAME);
  runDocker(docker, ['image', 'save', '--platform', versions.platform, '--output', archive, ...wanted], { timeout: SAVE_TIMEOUT });
  return { ...manifest, archiveSha256: sha256File(archive) };
}

function writeBundle(stage, name, destination) {
  const output = mkdtempSync(join(destination, `${name}-`));
  try {
    const filename = `${name}.tar.gz`;
    const archive = join(output, filename);
    const result = spawnSync('tar', ['-czf', archive, '-C', stage, name], {
      env: { ...process.env, COPYFILE_DISABLE: '1' }, stdio: 'inherit', timeout: SAVE_TIMEOUT,
    });
    if (result.error || result.status !== 0) throw new Error('生成部署压缩包失败', { cause: result.error });
    writeFileSync(`${archive}.sha256`, `${sha256File(archive)}  ${filename}\n`, { flag: 'wx', mode: 0o644 });
    process.stdout.write(`离线部署包：${archive}\n校验文件：${archive}.sha256\n`);
  } catch (error) {
    rmSync(output, { recursive: true });
    throw error;
  }
}

function pack(docker, destination) {
  verifyProjectOwner(docker);
  const versions = { releaseId: randomBytes(16).toString('hex'), projectRevision: projectRevision(),
    platform: dockerPlatform(docker), horizonRevision: requireRevision(process.env.PDA_HORIZON_REF, 'PDA_HORIZON_REF') };
  const stage = mkdtempSync(join(tmpdir(), 'pda-fusion-export-'));
  const name = `pda-horizon-fusion-${versions.platform.split('/')[1]}`;
  const directory = join(stage, name);
  try {
    mkdirSync(directory);
    extractProjectFiles(directory, versions.projectRevision, RELEASE_FILES);
    if (sha256File(composeFile) !== sha256File(join(directory, 'compose.yaml'))) throw new Error('工作区 Compose 与交付提交不一致');
    const manifest = makeManifest(docker, versions, directory);
    writeFileSync(join(directory, MANIFEST_NAME), `${JSON.stringify(manifest, null, 2)}\n`, { flag: 'wx', mode: 0o644 });
    withVerifiedRelease(directory, docker, () => writeBundle(stage, name, destination));
  } finally { rmSync(stage, { recursive: true }); }
}

try {
  const args = process.argv.slice(2);
  if (args.length !== 1) throw new Error('用法：node deploy/package.mjs <已存在的输出目录>');
  const docker = localDocker();
  withProjectLock(() => pack(docker, resolve(args[0])));
} catch (error) {
  process.stderr.write(`导出离线部署包失败：${error.message}\n`);
  process.exitCode = 1;
}
