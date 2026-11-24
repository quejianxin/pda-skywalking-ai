import { argon2Sync, randomBytes } from 'node:crypto';
import { join } from 'node:path';
import { composeFile, localDocker, projectName, projectRoot } from './docker.mjs';
import { readEnvFile, writeEnvFile } from './env-file.mjs';

const AGENT_OPTIONS = '-javaagent:/skywalking/agent/skywalking-agent.jar';
const OWNER_LABEL = '{{.Label "com.docker.compose.project.working_dir"}}';
const STATE_PATH = join(projectRoot, '.m0', 'deployment.env');

function verifyProjectOwner(docker) {
  const result = docker(['ps', '-a', '--filter', `label=com.docker.compose.project=${projectName}`,
    '--format', OWNER_LABEL], { encoding: 'utf8', timeout: 10_000 });
  if (result.error || result.status !== 0) {
    throw new Error('无法检查 Docker 项目，请确认本地 Docker 已启动', { cause: result.error });
  }
  if (result.stdout.split('\n').filter(Boolean).some((directory) => directory !== projectRoot)) {
    throw new Error(`Docker 项目 ${projectName} 已在其他目录启动，不会覆盖它的容器；可用 PDA_M0_PROJECT 指定其他项目名`);
  }
}

function passwordHash(password) {
  const memory = 65_536;
  const passes = 3;
  const parallelism = 1;
  const nonce = randomBytes(16);
  const hash = argon2Sync('argon2id', { message: password, nonce, memory, passes, parallelism, tagLength: 32 });
  const encode = (value) => value.toString('base64').replace(/=+$/, '');
  return `$argon2id$v=19$m=${memory},t=${passes},p=${parallelism}$${encode(nonce)}$${encode(hash)}`;
}

// 口令只在首次或显式更换时提供；本地仅保存 Argon2id 哈希。
function resolveUsers(stored) {
  const username = process.env.PDA_M0_ADMIN_USER;
  const password = process.env.PDA_M0_ADMIN_PASSWORD;
  if (password === undefined) {
    if (username !== undefined) throw new Error('更换管理员账号时必须同时设置 PDA_M0_ADMIN_PASSWORD');
    if (stored) return stored;
    throw new Error('首次启动需设置 PDA_M0_ADMIN_PASSWORD，使用至少 12 个字符的独立口令');
  }
  if (password.trim().length < 12) throw new Error('管理员口令必须至少 12 个字符');
  if (username !== undefined && !/^[A-Za-z0-9._-]{1,80}$/.test(username)) {
    throw new Error('管理员账号只能使用 1–80 个字母、数字、点、下划线或连字符');
  }
  const accounts = [{ username: username ?? 'admin', passwordHash: passwordHash(password), roles: ['admin'] }];
  return JSON.stringify(accounts);
}

function resolveApprovals(stored) {
  const baseUrls = process.env.PDA_M0_AI_ALLOWED_BASE_URLS ?? stored.PDA_M0_AI_ALLOWED_BASE_URLS ?? '';
  const regions = process.env.PDA_M0_AI_ALLOWED_BEDROCK_REGIONS ?? stored.PDA_M0_AI_ALLOWED_BEDROCK_REGIONS ?? '';
  return { baseUrls, regions };
}

function loadDeployment() {
  const stored = readEnvFile(STATE_PATH);
  const users = resolveUsers(stored.PDA_M0_HORIZON_USERS);
  const { baseUrls, regions } = resolveApprovals(stored);
  writeEnvFile(STATE_PATH, {
    PDA_M0_HORIZON_USERS: users,
    PDA_M0_AI_ALLOWED_BASE_URLS: baseUrls,
    PDA_M0_AI_ALLOWED_BEDROCK_REGIONS: regions,
  });
  return { users, baseUrls, regions };
}

function main() {
  if (!/^[a-z0-9][a-z0-9_-]*$/.test(projectName)) throw new Error('PDA_M0_PROJECT 不是有效的 Docker Compose 项目名');
  const docker = localDocker();
  verifyProjectOwner(docker);
  const deployment = loadDeployment();
  const result = docker(['compose', '--project-name', projectName, '--file', composeFile,
    'up', '-d', '--build', '--wait', '--wait-timeout', '240'], {
    envOverrides: {
      PDA_M0_HORIZON_USERS: deployment.users,
      PDA_M0_AI_ALLOWED_BASE_URLS: deployment.baseUrls,
      PDA_M0_AI_ALLOWED_BEDROCK_REGIONS: deployment.regions,
      PDA_M0_AGENT_OPTIONS: AGENT_OPTIONS,
    },
    stdio: 'inherit',
  });
  if (result.error) throw result.error;
  if (result.status === 0) {
    const port = process.env.PDA_M0_HORIZON_PORT ?? '18081';
    process.stdout.write(`Horizon：http://127.0.0.1:${port}，管理员账号由 PDA_M0_ADMIN_USER 指定（默认 admin）。\n`);
    if (!deployment.baseUrls) {
      process.stdout.write('提示：未设置 PDA_M0_AI_ALLOWED_BASE_URLS，AI 管理页无法保存模型地址。\n');
    }
  }
  process.exitCode = result.status ?? 1;
}

try {
  main();
} catch (error) {
  process.stderr.write(`M0 启动失败：${error.message}\n`);
  process.exitCode = 1;
}
