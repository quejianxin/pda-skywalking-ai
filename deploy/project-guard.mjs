import { createHash } from 'node:crypto';
import { mkdirSync, rmdirSync } from 'node:fs';
import { projectName, projectRoot } from './docker.mjs';
import { dockerText } from './release-images.mjs';

const LOCK_DIR = '/tmp/pda-horizon-fusion.deploy.lock';
const OWNER_TEMPLATE = '{{.Label "com.docker.compose.project.working_dir"}}';
const VOLUME_OWNER_LABEL = 'org.pda.horizon.owner';
const VOLUME_SUFFIXES = ['observability', 'horizon-data', 'ingest-data', 'ingest-objects'];
export const VOLUME_OWNER = createHash('sha256').update(projectRoot).digest('hex');

/** 源码镜像构建和发布镜像导入、打包及容器变更必须串行。 */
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

function verifyContainerOwner(docker) {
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

function verifyVolumeOwner(docker) {
  const names = new Set(dockerText(docker, ['volume', 'ls', '--quiet']).split('\n'));
  const volumes = VOLUME_SUFFIXES.map((suffix) => `${projectName}_${suffix}`).filter((name) => names.has(name));
  const format = `{{with .Labels}}{{index . "${VOLUME_OWNER_LABEL}"}}{{end}}`;
  for (const volume of volumes) {
    const owner = dockerText(docker, ['volume', 'inspect', '--format', format, volume]);
    if (owner !== VOLUME_OWNER) throw new Error(`数据卷 ${volume} 不属于当前目录或归属未知；请恢复原部署或使用新实例`);
  }
  return volumes.length > 0;
}

export function verifyProjectOwner(docker) {
  return { hasContainers: verifyContainerOwner(docker), hasVolumes: verifyVolumeOwner(docker) };
}
