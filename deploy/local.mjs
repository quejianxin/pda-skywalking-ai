import * as crypto from 'node:crypto';
import { join } from 'node:path';
import { composeFile, localDocker, projectName, projectRoot } from './docker.mjs';
import { readEnvFile, writeEnvFile } from './env-file.mjs';
import { loadIngestEnv } from './ingest-env.mjs';

const username = process.env.PDA_M0_ADMIN_USER ?? 'admin';
const password = process.env.PDA_M0_ADMIN_PASSWORD ?? 'admin';
const agentOptions = '-javaagent:/skywalking/agent/skywalking-agent.jar';
const ownerTemplate = '{{.Label "com.docker.compose.project.working_dir"}}';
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

function verifyProjectOwner(docker) {
  const current = docker(['ps', '-a', '--filter', `label=com.docker.compose.project=${projectName}`,
    '--format', ownerTemplate], {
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

function main() {
  if (typeof crypto.argon2Sync !== 'function') {
    throw new Error(`需要 Node.js 24.7 或更新版本，当前为 ${process.version}`);
  }
  const docker = localDocker();
  verifyProjectOwner(docker);
  const usersEnv = loadHorizonUsers();
  const composeArgs = ['compose', '--project-name', projectName, '--file', composeFile,
    'up', '-d', '--build', '--wait', '--wait-timeout', '180'];
  const result = docker(composeArgs, {
    envOverrides: {
      ...usersEnv,
      ...loadIngestEnv(),
      PDA_M0_AGENT_OPTIONS: agentOptions,
    },
    stdio: 'inherit',
  });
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
  main();
} catch (error) {
  process.stderr.write(`M0 启动失败：${error.message}\n`);
  process.exitCode = 1;
}
