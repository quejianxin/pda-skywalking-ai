import * as crypto from 'node:crypto';
import { existsSync, readdirSync } from 'node:fs';
import { join, resolve } from 'node:path';
import { composeFile, localDocker, projectName, projectRoot } from './docker.mjs';
import { readEnvFile, writeEnvFile } from './env-file.mjs';
import { loadIngestEnv } from './ingest-env.mjs';
import { verifyProjectOwner, withProjectLock } from './project-guard.mjs';

const ARCHIVE_PATTERN = /\.tar(\.gz)?$/;
const DOCKER_LOAD_TIMEOUT = 600_000;
const ARCHIVE_IMAGE_ENV = {
  PDA_M0_BANYANDB_DIGEST: '',
  PDA_M0_OAP_DIGEST: '',
  PDA_M0_POSTGRES_DIGEST: '',
};

const username = process.env.PDA_M0_ADMIN_USER ?? 'admin';
const password = process.env.PDA_M0_ADMIN_PASSWORD ?? 'admin';
const agentOptions = '-javaagent:/skywalking/agent/skywalking-agent.jar';
const ingestEnvPath = join(projectRoot, '.m0', 'ingest.env');
const compose = ['compose', '--project-name', projectName, '--file', composeFile];
const usersEnvPath = join(projectRoot, '.m0', 'horizon.env');
// 本机演示栈默认只放行 DeepSeek 官方 API 端点，便于 AI 助手页直接保存；
// 设置 PDA_M0_AI_ALLOWED_BASE_URLS=none 可清空名单（清空后页面只读）。
const DEFAULT_AI_ALLOWED_BASE_URLS = 'https://api.deepseek.com';
const AI_ALLOWLIST_DISABLED = 'none';

function resolveAllowedBaseUrls(existing) {
  const requested = process.env.PDA_M0_AI_ALLOWED_BASE_URLS;
  if (requested !== undefined) {
    return requested.trim() === AI_ALLOWLIST_DISABLED ? '' : requested;
  }
  const saved = existing.PDA_M0_AI_ALLOWED_BASE_URLS;
  if (saved === undefined || saved.trim() === '') {
    return DEFAULT_AI_ALLOWED_BASE_URLS;
  }
  return saved;
}

function passwordHash(password) {
  const memory = 65_536;
  const passes = 3;
  const parallelism = 1;
  const nonce = crypto.randomBytes(16);
  const hash = crypto.argon2Sync('argon2id', { message: password, nonce, memory, passes, parallelism, tagLength: 32 });
  const encode = (bytes) => bytes.toString('base64').replace(/=+$/, '');
  return `$argon2id$v=19$m=${memory},t=${passes},p=${parallelism}$${encode(nonce)}$${encode(hash)}`;
}

function loadHorizonUsers() {
  const existing = readEnvFile(usersEnvPath);
  const users = resolveUsers(existing);
  // 出站名单只在进程启动时读取：优先当前环境，其次沿用上次保存的值。
  const env = {
    PDA_M0_HORIZON_USERS: users,
    HORIZON_LOG_SOURCES_ALLOWED_BASE_URLS: process.env.HORIZON_LOG_SOURCES_ALLOWED_BASE_URLS
      ?? existing.HORIZON_LOG_SOURCES_ALLOWED_BASE_URLS ?? '',
    PDA_M0_AI_ALLOWED_BASE_URLS: resolveAllowedBaseUrls(existing),
    PDA_M0_AI_ALLOWED_BEDROCK_REGIONS: process.env.PDA_M0_AI_ALLOWED_BEDROCK_REGIONS
      ?? existing.PDA_M0_AI_ALLOWED_BEDROCK_REGIONS ?? '',
  };
  writeEnvFile(usersEnvPath, env);
  return env;
}

function resolveUsers(existing) {
  if (existing.PDA_M0_HORIZON_USERS && process.env.PDA_M0_ADMIN_PASSWORD === undefined) {
    if (process.env.PDA_M0_ADMIN_USER !== undefined) {
      throw new Error('更换管理员账号时也必须设置 PDA_M0_ADMIN_PASSWORD');
    }
    return existing.PDA_M0_HORIZON_USERS;
  }
  return JSON.stringify([{ username, passwordHash: passwordHash(password), roles: ['admin'] }]);
}

/** `--images <目录>`：镜像已在本机，直接从目录里的归档加载并跳过构建。 */
function parseArgs(argv) {
  if (argv.length === 0) {
    return { action: 'up', imagesDir: null };
  }
  const [flag, directory] = argv;
  if (argv.length === 1 && flag === 'stop') return { action: 'stop' };
  if (argv.length !== 2 || flag !== '--images' || !directory || directory.startsWith('--')) {
    throw new Error('用法：node deploy/local.mjs [--images <镜像归档目录> | stop]');
  }
  return { action: 'up', imagesDir: resolve(directory) };
}

function loadImages(docker, directory) {
  const archives = readdirSync(directory, { withFileTypes: true })
    .filter((entry) => entry.isFile() && ARCHIVE_PATTERN.test(entry.name))
    .map((entry) => entry.name)
    .sort();
  if (archives.length === 0) {
    throw new Error(`目录里没有镜像归档（*.tar / *.tar.gz）：${directory}`);
  }
  for (const name of archives) {
    const result = docker(['load', '-i', join(directory, name)], {
      encoding: 'utf8',
      stdio: ['ignore', 'pipe', 'inherit'],
      timeout: DOCKER_LOAD_TIMEOUT,
    });
    if (result.error || result.status !== 0) {
      throw new Error(`加载镜像归档失败：${name}`, { cause: result.error });
    }
  }
  process.stdout.write(`已从 ${directory} 加载 ${archives.length} 个镜像归档\n`);
}

/** 镜像清单由 compose 自己解析，脚本里不再抄第二份，改了 compose 也不会漂移。 */
function requiredImages(docker, envOverrides) {
  const result = docker([...compose, 'config', '--images'], {
    envOverrides,
    encoding: 'utf8',
    stdio: ['ignore', 'pipe', 'inherit'],
    timeout: 30_000,
  });
  if (result.error || result.status !== 0) {
    throw new Error('无法解析 compose.yaml 中的镜像清单', { cause: result.error });
  }
  return [...new Set(result.stdout.split('\n').map((line) => line.trim()).filter(Boolean))];
}

function verifyImages(docker, images) {
  const missing = images.filter((image) => docker(['image', 'inspect', image], {
    stdio: ['ignore', 'ignore', 'ignore'],
    timeout: 30_000,
  }).status !== 0);
  if (missing.length > 0) {
    throw new Error(`缺少镜像：${missing.join('、')}；请确认归档目录包含部署所需的全部镜像`);
  }
}

function stop(docker) {
  if (!verifyProjectOwner(docker)) {
    process.stdout.write('本目录没有可停止的 M0 容器\n');
    return;
  }
  if (!existsSync(ingestEnvPath)) throw new Error('缺少 .m0/ingest.env，请恢复原部署文件后再停止');
  const result = docker([...compose, '--env-file', ingestEnvPath, 'stop'], { stdio: 'inherit' });
  if (result.error) throw result.error;
  process.exitCode = result.status ?? 1;
}

function start(docker, imagesDir) {
  if (typeof crypto.argon2Sync !== 'function') {
    throw new Error(`需要 Node.js 24.7 或更新版本，当前为 ${process.version}`);
  }
  verifyProjectOwner(docker);
  const usersEnv = loadHorizonUsers();
  const ingestEnv = loadIngestEnv();
  const isOffline = imagesDir !== null;
  const envOverrides = {
    ...usersEnv,
    ...ingestEnv,
    ...(isOffline ? ARCHIVE_IMAGE_ENV : {}),
    PDA_M0_AGENT_OPTIONS: agentOptions,
  };
  if (isOffline) {
    loadImages(docker, imagesDir);
    verifyImages(docker, requiredImages(docker, envOverrides));
  }
  const modeArgs = isOffline ? ['--no-build', '--pull', 'never'] : ['--build'];
  verifyProjectOwner(docker);
  const composeArgs = [...compose, 'up', '-d', ...modeArgs, '--wait', '--wait-timeout', '180'];
  const result = docker(composeArgs, { envOverrides, stdio: 'inherit' });
  if (result.error) {
    throw result.error;
  }
  if (result.status === 0) {
    process.stdout.write('Horizon: http://127.0.0.1:18081，使用本机管理员账号登录；AI 入口在“管理 → AI 助手”。\n');
    const allowedBaseUrls = usersEnv.PDA_M0_AI_ALLOWED_BASE_URLS;
    process.stdout.write(`AI 模型地址白名单：${allowedBaseUrls === '' ? '（空，页面只读）' : allowedBaseUrls}\n`);
    process.stdout.write(`仪表板模板模式：${process.env.PDA_M0_TEMPLATES_MODE ?? 'live'}（live 由 OAP 存储读写）\n`);
    if (allowedBaseUrls === '') {
      process.stdout.write('提示：设置 PDA_M0_AI_ALLOWED_BASE_URLS 后重新启动，AI 管理页才能保存模型地址。\n');
    }
    process.stdout.write('配置台: node deploy/console.mjs 后打开 http://127.0.0.1:18082（查看本机容器状态）。\n');
    process.stdout.write(`证据接入: http://127.0.0.1:18083/health；上报与查询令牌见 .m0/ingest.env（权限 0600）\n`);
  }
  process.exitCode = result.status ?? 1;
}

try {
  const command = parseArgs(process.argv.slice(2));
  const docker = localDocker();
  withProjectLock(() => command.action === 'stop' ? stop(docker) : start(docker, command.imagesDir));
} catch (error) {
  process.stderr.write(`M0 操作失败：${error.message}\n`);
  process.exitCode = 1;
}
