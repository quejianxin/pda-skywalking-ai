import { spawnSync } from 'node:child_process';
import * as crypto from 'node:crypto';
import { closeSync, constants, existsSync, fstatSync, lstatSync, mkdirSync, openSync, readFileSync,
  realpathSync, writeFileSync } from 'node:fs';
import { dirname, join } from 'node:path';
import { fileURLToPath } from 'node:url';

const root = realpathSync(fileURLToPath(new URL('..', import.meta.url)));
const passwordPath = join(root, '.m0', 'horizon-password');
const projectName = 'pda-m0';
const username = 'pda-local';
const agentOptions = '-javaagent:/skywalking/agent/skywalking-agent.jar';
const ownerTemplate = '{{.Label "com.docker.compose.project.working_dir"}}';

function localDocker() {
  const result = spawnSync('docker', ['context', 'inspect', '--format', '{{.Endpoints.docker.Host}}'], {
    cwd: root,
    encoding: 'utf8',
    timeout: 10_000,
  });
  const host = result.stdout?.trim();
  if (result.error || result.status !== 0 || !host?.startsWith('unix:///')) {
    throw new Error('M0 只允许通过本机 Unix socket 使用 Docker，请检查当前 Docker context');
  }
  const env = { ...process.env, DOCKER_HOST: host, DOCKER_CONTEXT: '' };
  return (args, { envOverrides = {}, ...options } = {}) => spawnSync('docker', ['--host', host, ...args], {
    cwd: root,
    env: { ...env, ...envOverrides },
    ...options,
  });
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
  if (directories.some((directory) => directory !== root)) {
    throw new Error(`本 Docker 环境已由其他目录启动 ${projectName}，不会覆盖现有容器`);
  }
}

function verifyPrivate(stats, isExpectedType, name) {
  if (!isExpectedType || stats.uid !== process.getuid() || (stats.mode & 0o077) !== 0) {
    throw new Error(`${name}必须由当前用户独占，且不得使用符号链接`);
  }
}

function localPassword() {
  const directory = dirname(passwordPath);
  mkdirSync(directory, { recursive: true, mode: 0o700 });
  const directoryStats = lstatSync(directory);
  verifyPrivate(directoryStats, directoryStats.isDirectory(), '本地凭据目录');
  if (!existsSync(passwordPath)) {
    writeFileSync(passwordPath, crypto.randomBytes(24).toString('base64url'), { flag: 'wx', mode: 0o600 });
  }
  const descriptor = openSync(passwordPath, constants.O_RDONLY | constants.O_NOFOLLOW | constants.O_NONBLOCK);
  try {
    const fileStats = fstatSync(descriptor);
    verifyPrivate(fileStats, fileStats.isFile(), '本地口令文件');
    if (fileStats.size !== 32) {
      throw new Error('本地凭据文件长度无效');
    }
    const password = readFileSync(descriptor, 'utf8');
    if (!/^[\w-]{32}$/.test(password)) {
      throw new Error('本地凭据文件内容无效');
    }
    return password;
  } finally {
    closeSync(descriptor);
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

function main() {
  if (typeof crypto.argon2Sync !== 'function') {
    throw new Error(`需要 Node.js 24.7 或更新版本，当前为 ${process.version}`);
  }
  const docker = localDocker();
  verifyProjectOwner(docker);
  const users = [{ username, passwordHash: passwordHash(localPassword()), roles: ['viewer'] }];
  const composeArgs = ['compose', '--project-name', projectName, '--file', join(root, 'compose.yaml'),
    'up', '-d', '--build', '--wait', '--wait-timeout', '180'];
  const result = docker(composeArgs, {
    envOverrides: { PDA_M0_HORIZON_USERS: JSON.stringify(users), PDA_M0_AGENT_OPTIONS: agentOptions },
    stdio: 'inherit',
  });
  if (result.error) {
    throw result.error;
  }
  if (result.status === 0) {
    process.stdout.write(`Horizon: http://127.0.0.1:18081，用户 ${username}，密码文件 .m0/horizon-password\n`);
  }
  process.exitCode = result.status ?? 1;
}

try {
  main();
} catch (error) {
  process.stderr.write(`M0 启动失败：${error.message}\n`);
  process.exitCode = 1;
}
