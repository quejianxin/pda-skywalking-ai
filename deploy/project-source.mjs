import { spawnSync } from 'node:child_process';
import { mkdtempSync, rmSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { projectRoot } from './docker.mjs';
import { requireRevision } from './release-images.mjs';

export const RELEASE_FILES = [
  'compose.yaml', 'docs/m0-runbook.md', 'docs/install.md', 'install.sh',
  'examples/java-scheduled-job/README.md', 'examples/java-scheduled-job/ScheduledJobSample.java',
  'deploy/archive-tags.mjs', 'deploy/docker.mjs', 'deploy/env-file.mjs',
  'deploy/horizon-users.mjs', 'deploy/ingest-env.mjs', 'deploy/local.mjs',
  'deploy/project-guard.mjs', 'deploy/project-source.mjs', 'deploy/release-images.mjs',
  'compose.agent-delivery.yaml', 'deploy/agent-delivery.mjs', 'deploy/agent-delivery-docker.mjs',
  'deploy/agent-delivery-files.mjs', 'deploy/agent-delivery-queue.mjs', 'deploy/agent-delivery-releases.mjs',
];
const BUILD_PATHS = ['compose.yaml', 'tests/m0-fixture', 'src/probe-extension', 'src/ingest-service'];
const SOURCE_SCRIPTS = ['deploy/horizon-source.mjs', 'deploy/package.mjs'];

function execute(program, args) {
  const result = spawnSync(program, args, { cwd: projectRoot, encoding: 'utf8', stdio: ['ignore', 'pipe', 'inherit'] });
  if (result.error || result.status !== 0) throw new Error(`${program} ${args[0]} 执行失败`, { cause: result.error });
  return result.stdout.trim();
}

export function projectRevision() {
  const paths = [...new Set([...BUILD_PATHS, ...RELEASE_FILES, ...SOURCE_SCRIPTS])];
  if (execute('git', ['status', '--porcelain', '--untracked-files=all', '--', ...paths])) {
    throw new Error('部署配置或构建源码未提交；请在干净的交付提交上构建或归档');
  }
  return requireRevision(execute('git', ['rev-parse', 'HEAD']), '部署源码提交');
}

export function extractProjectFiles(directory, revision, paths) {
  const tmp = mkdtempSync(join(tmpdir(), 'pda-fusion-git-'));
  const archive = join(tmp, 'source.tar');
  try {
    execute('git', ['archive', `--output=${archive}`, revision, '--', ...paths]);
    execute('tar', ['-xf', archive, '-C', directory]);
  } finally { rmSync(tmp, { recursive: true }); }
}

export function withBuildSource(revision, run) {
  const directory = mkdtempSync(join(tmpdir(), 'pda-fusion-build-'));
  try {
    extractProjectFiles(directory, revision, BUILD_PATHS);
    return run(join(directory, 'compose.yaml'));
  } finally { rmSync(directory, { recursive: true }); }
}
