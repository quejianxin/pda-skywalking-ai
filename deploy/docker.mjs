import { execFile, spawnSync } from 'node:child_process';
import { lstatSync, realpathSync } from 'node:fs';
import { dirname, isAbsolute, join } from 'node:path';
import { fileURLToPath } from 'node:url';
import { promisify } from 'node:util';
import { DIR_ENV, isPrivateKey, KEY_ENV, overlaps } from './agent-delivery-files.mjs';

const execFileAsync = promisify(execFile);

const instance = process.env.PDA_HORIZON_INSTANCE ?? '';
if (instance && !/^[a-z0-9][a-z0-9-]{0,19}$/.test(instance)) {
  throw new Error('PDA_HORIZON_INSTANCE 只允许 1–20 个小写字母、数字或连字符，首字符不能为连字符');
}
const suffix = instance ? `-${instance}` : '';
export const projectRoot = realpathSync(fileURLToPath(new URL('..', import.meta.url)));
export const projectName = `pda-horizon-fusion${suffix}`;
export const stateDir = join(projectRoot, '.m0', `fusion${suffix}`);
export const composeFile = join(projectRoot, 'compose.yaml');

/**
 * 只允许通过本机 Unix socket 访问 Docker，并返回带固定参数的 docker 调用器。
 * 所有部署脚本共用同一限制，避免误连远程或共享 Docker。
 */
function localDockerConnection() {
  const result = spawnSync('docker', ['context', 'inspect', '--format', '{{.Endpoints.docker.Host}}'], {
    cwd: projectRoot,
    encoding: 'utf8',
    timeout: 10_000,
  });
  const host = result.stdout?.trim();
  if (result.error || result.status !== 0 || !host?.startsWith('unix:///')) {
    throw new Error('M0 只允许通过本机 Unix socket 使用 Docker，请检查当前 Docker context');
  }
  return { host, env: { ...process.env, DOCKER_HOST: host, DOCKER_CONTEXT: '' } };
}

export function deliveryComposeArgs(args, env = process.env) {
  const prefix = ['compose', '--env-file', '/dev/null', '--project-name', projectName, '--file', composeFile];
  if (!env[DIR_ENV] || args[prefix.length] !== 'up'
      || !prefix.every((value, index) => args[index] === value)) return args;
  const root = env[DIR_ENV];
  if (!isAbsolute(root) || dirname(root) === root || realpathSync.native(root) !== root
      || [root, join(root, 'requests'), join(root, 'results')].some((path) => !lstatSync(path).isDirectory())) {
    throw new Error('PDA_AGENT_DELIVERY_DIR 及其 requests、results 必须是预建的真实目录（绝对路径）');
  }
  const key = env[KEY_ENV];
  if (!key || !isAbsolute(key) || overlaps(key, root) || realpathSync.native(key) !== key || !isPrivateKey(lstatSync(key))) {
    throw new Error('PDA_AGENT_DELIVERY_KEY_FILE 必须是共享目录外的私有 32 字节密钥文件（绝对路径）');
  }
  return [...prefix, '--file', join(projectRoot, 'compose.agent-delivery.yaml'), ...args.slice(prefix.length)];
}

export function localDocker() {
  const { host, env } = localDockerConnection();
  return (args, { envOverrides = {}, ...options } = {}) => spawnSync('docker',
    ['--host', host, ...deliveryComposeArgs(args, env)], {
      cwd: projectRoot,
      env: { ...env, ...envOverrides },
      ...options,
    });
}

export function localDockerAsync() {
  const { host, env } = localDockerConnection();
  return (args, timeout) => execFileAsync('docker', ['--host', host, ...args], {
    cwd: projectRoot, env, timeout, killSignal: 'SIGKILL', maxBuffer: 128 * 1024,
  });
}
