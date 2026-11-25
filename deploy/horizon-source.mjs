import { spawnSync } from 'node:child_process';
import { existsSync } from 'node:fs';
import { join } from 'node:path';
import { localDocker, projectRoot } from './docker.mjs';
import { verifyProjectOwner, withProjectLock } from './project-guard.mjs';

const REPO = process.env.PDA_HORIZON_REPO ?? 'https://github.com/quejianxin/skywalking-horizon-ui.git';
// 默认固定本部署版本验证过的 Horizon 提交，不随功能分支移动。
const REF = process.env.PDA_HORIZON_REF ?? '1f87db0f97f88bb72d857bce40cde0e8a372dc83';
const IMAGE = process.env.PDA_HORIZON_IMAGE ?? 'pda-horizon-ui:local';
const SOURCE = join(projectRoot, '.m0', 'horizon-source');

function git(args, options = {}) {
  const result = spawnSync('git', args, { encoding: 'utf8', ...options });
  if (result.error) throw result.error;
  if (result.status !== 0) throw new Error(`git ${args.join(' ')} 失败：${(result.stderr ?? '').trim()}`);
  return (result.stdout ?? '').trim();
}

function prepareSource() {
  if (!existsSync(join(SOURCE, '.git'))) {
    process.stdout.write(`克隆 ${REPO}\n`);
    git(['clone', '--filter=blob:none', REPO, SOURCE], { stdio: 'inherit' });
  } else if (git(['-C', SOURCE, 'status', '--porcelain', '--untracked-files=no'])) {
    throw new Error(`检出目录存在未提交改动，拒绝覆盖：${SOURCE}`);
  }
  git(['-C', SOURCE, 'fetch', '--depth', '1', 'origin', REF], { stdio: 'inherit' });
  git(['-C', SOURCE, 'checkout', '--detach', 'FETCH_HEAD'], { stdio: 'inherit' });
  return git(['-C', SOURCE, 'rev-parse', 'HEAD']);
}

function build(docker) {
  verifyProjectOwner(docker);
  const commit = prepareSource();
  process.stdout.write(`构建 ${IMAGE}（${REF} @ ${commit}）\n`);
  const result = docker(['build', '--build-arg', 'BUILD_NODE_HEAP_MB=4096', '-t', IMAGE, SOURCE], {
    stdio: 'inherit',
  });
  if (result.error) throw result.error;
  if (result.status !== 0) process.exitCode = result.status ?? 1;
  else process.stdout.write(`镜像 ${IMAGE} 已就绪，来源提交 ${commit}\n`);
}

try {
  const docker = localDocker();
  withProjectLock(() => build(docker));
} catch (error) {
  process.stderr.write(`构建 Horizon 镜像失败：${error.message}\n`);
  process.exitCode = 1;
}
