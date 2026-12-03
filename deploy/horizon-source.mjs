import { spawnSync } from 'node:child_process';
import { closeSync, mkdtempSync, openSync, rmSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join, resolve } from 'node:path';
import { localDocker, projectRoot } from './docker.mjs';
import { dockerPlatform, HORIZON_IMAGE, requireRevision, verifyImage } from './release-images.mjs';
import { verifyProjectOwner, withProjectLock } from './project-guard.mjs';

function git(args, options = {}) {
  const result = spawnSync('git', args, { cwd: projectRoot, encoding: 'utf8', ...options });
  if (result.error) throw result.error;
  if (result.status !== 0) throw new Error('Git 操作失败，请检查仓库可读性及完整提交号');
  return result.stdout?.trim();
}

function repository() {
  const raw = process.env.PDA_HORIZON_REPO;
  const checkout = process.env.PDA_HORIZON_CHECKOUT;
  if (raw && checkout) throw new Error('只能指定一个 Horizon 仓库来源');
  if (checkout) return resolve(checkout);
  if (!raw) throw new Error('请指定 PDA_HORIZON_REPO，或用 PDA_HORIZON_CHECKOUT 指定可信的本地 Git 检出');
  const url = new URL(raw);
  if (!['https:', 'ssh:'].includes(url.protocol) || url.password || url.search || url.hash
      || (url.protocol === 'https:' && url.username)) {
    throw new Error('Horizon 仓库必须使用无内联凭据的 HTTPS 或 SSH 地址');
  }
  return url.href;
}

function buildFromArchive(docker, ref, archive, platform) {
  const input = openSync(archive, 'r');
  try {
    const result = docker(['build', '--platform', platform, '--build-arg', 'BUILD_NODE_HEAP_MB=4096',
      '--label', `org.opencontainers.image.revision=${ref}`, '-t', HORIZON_IMAGE, '-'], {
      stdio: [input, 'inherit', 'inherit'],
    });
    if (result.error || result.status !== 0) throw new Error('Docker 构建失败', { cause: result.error });
  } finally {
    closeSync(input);
  }
}

function build(docker, ref, repo) {
  verifyProjectOwner(docker);
  const platform = dockerPlatform(docker);
  const work = mkdtempSync(join(tmpdir(), 'pda-horizon-source-'));
  const gitDir = join(work, 'git');
  const inRepo = ['--git-dir', gitDir];
  const archive = join(work, 'source.tar');
  try {
    git(['init', '--bare', '--quiet', gitDir]);
    git([...inRepo, 'fetch', '--quiet', '--no-tags', '--depth', '1', '--', repo, ref], { stdio: 'inherit' });
    if (git([...inRepo, 'rev-parse', 'FETCH_HEAD^{commit}']) !== ref) throw new Error('Horizon 源码提交不匹配');
    // 只使用该提交的树；未跟踪文件、本机设置和运行数据不进入构建上下文。
    git([...inRepo, 'archive', '--format=tar', `--output=${archive}`, ref]);
    buildFromArchive(docker, ref, archive, platform);
    verifyImage(docker, HORIZON_IMAGE, platform, ref);
    process.stdout.write(`镜像 ${HORIZON_IMAGE} 已构建，Horizon 提交 ${ref}\n`);
  } finally {
    rmSync(work, { recursive: true });
  }
}

try {
  const ref = requireRevision(process.env.PDA_HORIZON_REF, 'PDA_HORIZON_REF');
  const repo = repository();
  const docker = localDocker();
  withProjectLock(() => build(docker, ref, repo));
} catch (error) {
  process.stderr.write(`构建 Horizon 镜像失败：${error.message}\n`);
  process.exitCode = 1;
}
