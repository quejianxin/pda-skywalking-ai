import { spawnSync } from 'node:child_process';
import { realpathSync } from 'node:fs';
import { join } from 'node:path';
import { fileURLToPath } from 'node:url';

export const projectRoot = realpathSync(fileURLToPath(new URL('..', import.meta.url)));
export const projectName = process.env.PDA_M0_PROJECT ?? 'pda-m0';
export const composeFile = join(projectRoot, 'compose.yaml');

/**
 * 只允许通过本机 Unix socket 访问 Docker，并返回带固定参数的 docker 调用器。
 * 所有部署脚本共用同一限制，避免误连远程或共享 Docker。
 */
export function localDocker() {
  const result = spawnSync('docker', ['context', 'inspect', '--format', '{{.Endpoints.docker.Host}}'], {
    cwd: projectRoot,
    encoding: 'utf8',
    timeout: 10_000,
  });
  const host = result.stdout?.trim();
  if (result.error || result.status !== 0 || !host?.startsWith('unix:///')) {
    throw new Error('M0 只允许通过本机 Unix socket 使用 Docker，请检查当前 Docker context');
  }
  const env = { ...process.env, DOCKER_HOST: host, DOCKER_CONTEXT: '' };
  return (args, { envOverrides = {}, ...options } = {}) => spawnSync('docker', ['--host', host, ...args], {
    cwd: projectRoot,
    env: { ...env, ...envOverrides },
    ...options,
  });
}
