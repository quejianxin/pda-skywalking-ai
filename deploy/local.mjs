import { argon2Sync } from 'node:crypto';
import { resolve } from 'node:path';
import { localDocker } from './docker.mjs';
import { persistIngestEnv, prepareIngestEnv } from './ingest-env.mjs';
import { persistHorizonUsers, prepareHorizonUsers } from './horizon-users.mjs';
import { verifyProjectOwner, VOLUME_OWNER, withProjectLock } from './project-guard.mjs';
import { projectRevision, withBuildSource } from './project-source.mjs';
import { COMPOSE, CONFIG_ENV, dockerPlatform, HORIZON_IMAGE, matchingReleaseAlreadyLoaded, offlineImageEnv,
  ONLINE_IMAGE_ENV, PINNED_SERVICES, PROJECT_IMAGES, requiredImages, requireRevision, runDocker, verifyImage,
  verifyLoadedImages, withVerifiedRelease } from './release-images.mjs';

const DOCKER_LOAD_TIMEOUT = 600_000;
const START_TIMEOUT_SECONDS = '180';
const AGENT_OPTIONS = '-javaagent:/skywalking/agent/skywalking-agent.jar';

function parseArgs(argv) {
  if (argv.length === 0) return { action: 'up', imagesDir: null };
  const [flag, directory] = argv;
  if (argv.length === 1 && flag === 'stop') return { action: 'stop' };
  if (argv.length !== 2 || flag !== '--images' || !directory || directory.startsWith('--')) {
    throw new Error('用法：node deploy/local.mjs [--images <镜像归档目录> | stop]');
  }
  return { action: 'up', imagesDir: resolve(directory) };
}

function loadImages(docker, directory) {
  return withVerifiedRelease(directory, docker, (fd, manifest) => {
    if (!matchingReleaseAlreadyLoaded(docker, manifest)) {
      runDocker(docker, ['load', '--platform', manifest.platform], {
        stdio: [fd, 'inherit', 'inherit'], timeout: DOCKER_LOAD_TIMEOUT,
      });
      verifyLoadedImages(docker, manifest);
    }
    process.stdout.write(`离线镜像已校验：部署 ${manifest.projectRevision}，Horizon ${manifest.horizonRevision}\n`);
    return offlineImageEnv(manifest.releaseId);
  });
}

function buildImages(docker) {
  const revision = projectRevision();
  const horizonRevision = requireRevision(process.env.PDA_HORIZON_REF, 'PDA_HORIZON_REF');
  const platform = dockerPlatform(docker);
  verifyImage(docker, HORIZON_IMAGE, platform, horizonRevision);
  const buildEnv = { ...CONFIG_ENV, ...ONLINE_IMAGE_ENV,
    DOCKER_DEFAULT_PLATFORM: platform, PDA_FUSION_PROJECT_REVISION: revision };
  withBuildSource(revision, (file) => runDocker(docker,
    [...COMPOSE.slice(0, -1), file, 'build', 'mservice', 'ingest'], { envOverrides: buildEnv }));
  runDocker(docker, [...COMPOSE, 'pull', ...Object.keys(PINNED_SERVICES)], { envOverrides: buildEnv });
  for (const image of requiredImages(docker, ONLINE_IMAGE_ENV)) {
    verifyImage(docker, image, platform, PROJECT_IMAGES.includes(image) ? revision : undefined);
  }
  return ONLINE_IMAGE_ENV;
}

function stop(docker) {
  const { hasContainers } = verifyProjectOwner(docker);
  if (!hasContainers) {
    process.stdout.write('本目录没有可停止的 Horizon 融合栈容器\n');
    return;
  }
  const envOverrides = { ...CONFIG_ENV, ...ONLINE_IMAGE_ENV, PDA_FUSION_VOLUME_OWNER: VOLUME_OWNER };
  runDocker(docker, [...COMPOSE, 'stop'], { envOverrides });
}

function start(docker, imagesDir) {
  if (typeof argon2Sync !== 'function') throw new Error(`需要 Node.js 24.7 或更新的 24.x 版本，当前为 ${process.version}`);
  const { hasContainers, hasVolumes } = verifyProjectOwner(docker);
  const isFresh = !hasContainers && !hasVolumes;
  const users = prepareHorizonUsers(isFresh);
  const ingest = prepareIngestEnv(isFresh);
  const imageEnv = imagesDir === null ? buildImages(docker) : loadImages(docker, imagesDir);
  verifyProjectOwner(docker);
  persistIngestEnv(ingest);
  persistHorizonUsers(users);
  const { env: usersEnv, isDefaultPassword } = users;
  if (isDefaultPassword) process.stderr.write('已初始化本机默认管理员：admin / admin，仅限回环演示。\n');
  const envOverrides = { ...usersEnv, ...ingest.env, ...imageEnv, PDA_FUSION_VOLUME_OWNER: VOLUME_OWNER,
    DOCKER_DEFAULT_PLATFORM: dockerPlatform(docker), PDA_M0_AGENT_OPTIONS: AGENT_OPTIONS };
  runDocker(docker, [...COMPOSE, 'up', '-d', '--no-build', '--pull', 'never',
    '--wait', '--wait-timeout', START_TIMEOUT_SECONDS], { envOverrides });
  const port = process.env.PDA_HORIZON_HORIZON_PORT || '18081';
  process.stdout.write(`Horizon: http://127.0.0.1:${port}，使用本机管理员登录。\n`);
  const templatesMode = process.env.HORIZON_TEMPLATES_MODE || process.env.PDA_M0_TEMPLATES_MODE || 'live';
  process.stdout.write(`仪表板模板模式：${templatesMode}\n`);
  if (!usersEnv.PDA_M0_AI_ALLOWED_BASE_URLS) process.stdout.write('未批准 AI 模型地址；诊断使用本地规则。\n');
}

try {
  const command = parseArgs(process.argv.slice(2));
  const docker = localDocker();
  withProjectLock(() => command.action === 'stop' ? stop(docker) : start(docker, command.imagesDir));
} catch (error) {
  process.stderr.write(`Horizon 融合栈操作失败：${error.message}\n`);
  process.exitCode = 1;
}
