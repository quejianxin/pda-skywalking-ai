import { randomUUID } from 'node:crypto';
import { mkdir, realpath, rmdir } from 'node:fs/promises';
import { hostname, userInfo } from 'node:os';
import { join, resolve } from 'node:path';
import { performance } from 'node:perf_hooks';
import { setTimeout as delay } from 'node:timers/promises';
import { pathToFileURL } from 'node:url';
import { localDockerAsync } from './docker.mjs';
import { deliveryDocker } from './agent-delivery-docker.mjs';
import { DIR_ENV, getSharedPaths, KEY_ENV, overlaps, privateDirectory, readSigningKey } from './agent-delivery-files.mjs';
import { createIsolation, createJournal, publishInventory, scanRequests } from './agent-delivery-queue.mjs';
import { hashRelease, loadApprovals } from './agent-delivery-releases.mjs';

const INVENTORY_INTERVAL = 1_500;
const REQUEST_INTERVAL = 1_000;
const LOCK_NAME = 'pda-agent-delivery.lock';
const STATE_NAME = '.pda-agent-delivery';
const HELP = `用法：
  node deploy/agent-delivery.mjs /绝对路径/批准清单.json
  node deploy/agent-delivery.mjs hash /绝对路径/Agent发行目录
  node deploy/agent-delivery.mjs clear-isolation /绝对路径/批准清单.json <完整容器ID>

启用前：
  1. 使用专用宿主帐号。预建独立共享目录及 requests、results 子目录；设置 ${DIR_ENV} 为规范绝对路径。
     另生成 32 个原始随机字节（例如设置 umask 077 后执行 openssl rand -out /绝对路径/密钥 32），通过 ${KEY_ENV} 指定此文件。
     在共享目录和所有 Agent 挂载目录之外保存密钥；权限仅授予执行器和 Horizon 实际 UID/GID（0600 或 0640），禁止其他容器读取。
  2. Agent 发行物完整放在每个容器独占的宿主挂载目录 releases/<版本>/ 中，包含 skywalking-agent.jar。
     current 必须使用 releases/<版本> 作为相对符号链接目标。整个挂载目录只读绑定到 /skywalking/agent。
     已运行的目标容器须把 JAVA_TOOL_OPTIONS 严格设为 -javaagent:/skywalking/agent/current/skywalking-agent.jar。
     Docker inspect 报告的 bind 源必须和批准清单完全一致；不能把 current 本身作为 bind 源，其他容器不得共享该源或其父路径。
  3. 私有清单格式：{"targets":[{"containerId":"64 位完整小写容器 ID","mountDir":"独占挂载的规范绝对路径","versions":{"版本":"hash 命令输出的 SHA-256"}}]}。
     不得共享清单、发行物和账本；发行文件校验后不得改动。回退只能另行人工选择已批准旧版本。
  4. 同样设置 ${DIR_ENV} 和 ${KEY_ENV} 再运行 node deploy/local.mjs（保留平时的启动参数）。不设置共享目录即关闭。
     Horizon 只写 requests，需让其实际运行 UID/GID 可写 requests，并可读取只读密钥及 inventory/results。
     Docker Desktop 中须预先允许共享宿主 bind 路径并核对 UID/GID 映射；Linux 按容器实际 UID/GID 授予定向权限。
  5. 单独运行此执行器。只处理 Horizon 主动提交的单个容器请求，不根据库存自动操作。

结果仅表示链接切换、容器重新启动并观察到 running（配置 healthcheck 时同时观察到 healthy），不代表 JVM 加载或 Trace 已验证。
失败不会自动回退或重试；链接可能已经切换。保留 ~/${STATE_NAME} 的账本，不要删除。
异常退出时，确认执行器及任何可能进行中的重启均已结束后，才可用 rmdir 删除真实 /tmp 下的 ${LOCK_NAME} 目录。
如果下发失败或状态不明，该容器可能保持隔离。确认链接、容器和应用状态后用 clear-isolation，仅解除指定容器的隔离；随后需重新选择版本确认。
`;


export async function withExecutorLock(path, run) {
  try {
    await mkdir(path, { mode: 0o700 });
  } catch (error) {
    if (error.code !== 'EEXIST') throw error;
    throw new Error(`宿主执行器已启动或存在残留锁：${path}；请先核实进程状态`);
  }
  try {
    return await run();
  } finally {
    await rmdir(path);
  }
}

async function runPeriodic(interval, controller, run, waitFirst = false) {
  const { signal } = controller;
  try {
    if (waitFirst) await delay(interval, undefined, { signal });
    while (!signal.aborted) {
      const start = performance.now();
      await run();
      await delay(Math.max(0, interval - (performance.now() - start)), undefined, { signal });
    }
  } catch (error) {
    if (signal.aborted && error.name === 'AbortError') return;
    controller.abort();
    throw error;
  }
}

async function runExecutor(context, controller) {
  await context.journal.recover(context.now);
  await publishInventory(context);
  const loops = await Promise.allSettled([
    runPeriodic(INVENTORY_INTERVAL, controller, () => publishInventory(context), true),
    runPeriodic(REQUEST_INTERVAL, controller, () => scanRequests(context)),
  ]);
  const error = loops.find(({ status }) => status === 'rejected');
  if (error) throw error.reason;
}

async function loadRuntime(config) {
  const shared = await getSharedPaths(process.env[DIR_ENV]);
  const stateDir = join(await realpath(userInfo().homedir), STATE_NAME);
  const lock = join(await realpath('/tmp'), LOCK_NAME);
  if (overlaps(shared.root, stateDir) || overlaps(shared.root, lock)) throw new Error('共享路径不得包含私有状态或锁');
  const keyFile = process.env[KEY_ENV];
  const key = await readSigningKey(keyFile, shared.root);
  const targets = await loadApprovals(config, { sharedRoot: shared.root, stateDir, keyFile });
  return { shared, stateDir, lock, key, targets };
}

async function clearTargetIsolation(config, id) {
  const { stateDir, lock, targets } = await loadRuntime(config);
  if (!targets.has(id)) throw new Error('只能解除批准清单中完整容器 ID 的隔离');
  await withExecutorLock(lock, async () => {
    await privateDirectory(stateDir);
    const isolation = createIsolation(stateDir);
    if (!await isolation.has(id)) throw new Error('指定容器没有隔离记录');
    await isolation.clear(id);
    process.stdout.write(`已仅清除容器 ${id} 的隔离；未重启容器或切换版本。\n`);
  });
}

async function serve(config) {
  const { shared, stateDir, lock, key, targets } = await loadRuntime(config);
  await withExecutorLock(lock, async () => {
    await privateDirectory(stateDir);
    const controller = new AbortController();
    const abort = () => controller.abort();
    process.once('SIGINT', abort);
    process.once('SIGTERM', abort);
    try {
      const docker = deliveryDocker(localDockerAsync());
      const journal = createJournal(stateDir, shared);
      const isolation = createIsolation(stateDir);
      const context = { docker, journal, isolation, targets, shared, key, executorId: randomUUID(),
        hostName: hostname(), now: Date.now, signal: controller.signal };
      process.stdout.write('Agent 手动下发执行器已启动；请在 Horizon 中选择登记宿主机、单个容器和批准版本。\n');
      await runExecutor(context, controller);
    } finally {
      process.off('SIGINT', abort);
      process.off('SIGTERM', abort);
    }
  });
}

async function main(args) {
  if (args.length === 1 && args[0] === '--help') {
    process.stdout.write(HELP);
  } else if (args.length === 2 && args[0] === 'hash') {
    process.stdout.write(`${await hashRelease(args[1])}\n`);
  } else if (args.length === 3 && args[0] === 'clear-isolation') {
    await clearTargetIsolation(args[1], args[2]);
  } else if (args.length === 1) {
    await serve(args[0]);
  } else {
    throw new Error(HELP);
  }
}

if (process.argv[1] && pathToFileURL(resolve(process.argv[1])).href === import.meta.url) {
  try {
    await main(process.argv.slice(2));
  } catch (error) {
    process.stderr.write(`Agent 下发执行器失败：${error.message}\n`);
    process.exitCode = 1;
  }
}
