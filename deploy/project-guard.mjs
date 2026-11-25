import { mkdirSync, rmdirSync } from 'node:fs';
import { projectName, projectRoot } from './docker.mjs';

const LOCK_DIR = `/tmp/${projectName}.deploy.lock`;
const OWNER_TEMPLATE = '{{.Label "com.docker.compose.project.working_dir"}}';

/** 跨检出目录串行化；不依赖 TMPDIR 或 Docker context 的别名。 */
export function withProjectLock(operation) {
  try {
    mkdirSync(LOCK_DIR, { mode: 0o700 });
  } catch (error) {
    if (error.code !== 'EEXIST') throw error;
    throw new Error(`另一项 M0 操作正在执行，或存在遗留锁：${LOCK_DIR}`, { cause: error });
  }
  try {
    return operation();
  } finally {
    rmdirSync(LOCK_DIR);
  }
}

/** 返回本目录是否已有容器；标签不明或不一致时不允许修改。 */
export function verifyProjectOwner(docker) {
  const current = docker(['ps', '-a', '--filter', `label=com.docker.compose.project=${projectName}`,
    '--format', OWNER_TEMPLATE], {
    encoding: 'utf8',
    stdio: ['ignore', 'pipe', 'inherit'],
    timeout: 10_000,
  });
  if (current.error || current.status !== 0) {
    throw new Error('无法检查 Docker 项目，请确认本地 Docker 已启动', { cause: current.error });
  }
  const directories = current.stdout === '' ? [] : current.stdout.replace(/\n$/, '').split('\n');
  if (directories.some((directory) => directory !== projectRoot)) {
    throw new Error(`本 Docker 环境已由其他目录启动 ${projectName}，不会覆盖现有容器`);
  }
  return directories.length > 0;
}
