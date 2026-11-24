import { createServer } from 'node:http';
import { randomBytes } from 'node:crypto';
import { readFile } from 'node:fs/promises';
import { join } from 'node:path';
import { composeFile, localDocker, projectName, projectRoot } from './docker.mjs';
import { readEnvFile, writeEnvFile } from './env-file.mjs';

const HOST = '127.0.0.1';
const PORT = Number(process.env.PDA_CONSOLE_PORT ?? 18_082);
const HORIZON_URL = process.env.PDA_CONSOLE_HORIZON_URL ?? 'http://127.0.0.1:18081';
const COOKIE_NAME = 'pda_console_sid';
const SESSION_TTL_MS = 30 * 60_000;
const MAX_BODY_BYTES = 8 * 1024;
const AI_ENV_PATH = join(projectRoot, '.m0', 'ai.env');
const USERS_ENV_PATH = join(projectRoot, '.m0', 'horizon.env');
const PROVIDERS = new Set(['openai-compatible', 'bedrock']);
const STATIC_FILES = new Map([
  ['/', { file: 'console.html', type: 'text/html; charset=utf-8' }],
  ['/console.js', { file: 'console.js', type: 'text/javascript; charset=utf-8' }],
  ['/console.css', { file: 'console.css', type: 'text/css; charset=utf-8' }],
]);

const sessions = new Map();

class HttpError extends Error {
  constructor(status, message) {
    super(message);
    this.status = status;
  }
}

function sendJson(response, status, payload) {
  const body = JSON.stringify(payload);
  response.writeHead(status, {
    'content-type': 'application/json; charset=utf-8',
    'cache-control': 'no-store',
  });
  response.end(body);
}

function sendError(response, status, message) {
  sendJson(response, status, { error: message });
}

function parseCookies(header) {
  const cookies = {};
  for (const part of (header ?? '').split(';')) {
    const index = part.indexOf('=');
    if (index > 0) {
      cookies[part.slice(0, index).trim()] = decodeURIComponent(part.slice(index + 1).trim());
    }
  }
  return cookies;
}

function currentSession(request) {
  const token = parseCookies(request.headers.cookie)[COOKIE_NAME];
  const session = token ? sessions.get(token) : undefined;
  if (!session) {
    return undefined;
  }
  if (session.expiresAt < Date.now()) {
    sessions.delete(token);
    return undefined;
  }
  session.expiresAt = Date.now() + SESSION_TTL_MS;
  return session;
}

function requireAdmin(request) {
  const session = currentSession(request);
  if (!session) {
    throw new HttpError(401, '请先用 Horizon 管理员账号登录');
  }
  if (!session.roles.includes('admin')) {
    throw new HttpError(403, '当前账号没有管理员角色');
  }
  return session;
}

async function readJsonBody(request) {
  const chunks = [];
  let size = 0;
  for await (const chunk of request) {
    size += chunk.length;
    if (size > MAX_BODY_BYTES) {
      throw new HttpError(413, '请求体过大');
    }
    chunks.push(chunk);
  }
  if (size === 0) {
    return {};
  }
  try {
    return JSON.parse(Buffer.concat(chunks).toString('utf8'));
  } catch {
    throw new HttpError(400, '请求体不是合法 JSON');
  }
}

async function login(request, response) {
  const body = await readJsonBody(request);
  const username = String(body.username ?? '').trim();
  const password = String(body.password ?? '');
  if (!username || !password) {
    throw new HttpError(400, '请输入用户名和口令');
  }
  let upstream;
  try {
    upstream = await fetch(`${HORIZON_URL}/api/auth/login`, {
      method: 'POST',
      headers: { 'content-type': 'application/json' },
      body: JSON.stringify({ username, password }),
      signal: AbortSignal.timeout(5_000),
    });
  } catch {
    throw new HttpError(502, '无法连接 Horizon，请确认本地栈已启动');
  }
  if (!upstream.ok) {
    throw new HttpError(401, 'Horizon 拒绝登录，请检查用户名与口令');
  }
  const identity = await upstream.json();
  const roles = Array.isArray(identity.roles) ? identity.roles : [];
  if (!roles.includes('admin')) {
    throw new HttpError(403, '该账号没有管理员角色，不能修改配置');
  }
  const token = randomBytes(32).toString('base64url');
  sessions.set(token, {
    username: identity.username ?? username,
    roles,
    expiresAt: Date.now() + SESSION_TTL_MS,
  });
  response.setHeader('set-cookie',
    `${COOKIE_NAME}=${token}; Path=/; HttpOnly; SameSite=Strict; Max-Age=${SESSION_TTL_MS / 1000}`);
  sendJson(response, 200, { username: identity.username ?? username, roles });
}

function logout(request, response) {
  const token = parseCookies(request.headers.cookie)[COOKIE_NAME];
  if (token) {
    sessions.delete(token);
  }
  response.setHeader('set-cookie', `${COOKIE_NAME}=; Path=/; HttpOnly; SameSite=Strict; Max-Age=0`);
  sendJson(response, 200, { ok: true });
}

function readAiConfig() {
  const env = readEnvFile(AI_ENV_PATH);
  return {
    enabled: env.PDA_M0_AI_ENABLED === 'true',
    provider: env.PDA_M0_AI_PROVIDER || 'openai-compatible',
    model: env.PDA_M0_AI_MODEL || '',
    baseUrl: env.PDA_M0_AI_BASE_URL || '',
    region: env.PDA_M0_AI_REGION || '',
    hasApiKey: Boolean(env.PDA_M0_AI_API_KEY),
  };
}

function validateAiConfig(input, current) {
  const provider = String(input.provider ?? '').trim();
  if (!PROVIDERS.has(provider)) {
    throw new HttpError(400, '模型提供方只能是 openai-compatible 或 bedrock');
  }
  const model = String(input.model ?? '').trim();
  if (!model || model.length > 200) {
    throw new HttpError(400, '模型名称必填，且不超过 200 个字符');
  }
  const baseUrl = String(input.baseUrl ?? '').trim();
  if (provider === 'openai-compatible' && !/^https?:\/\/\S+$/.test(baseUrl)) {
    throw new HttpError(400, '接口地址必须以 http:// 或 https:// 开头');
  }
  if (baseUrl.length > 500) {
    throw new HttpError(400, '接口地址过长');
  }
  const region = String(input.region ?? '').trim();
  if (region.length > 64) {
    throw new HttpError(400, '区域名称过长');
  }
  const apiKeyInput = String(input.apiKey ?? '').trim();
  if (/[\r\n]/.test(apiKeyInput)) {
    throw new HttpError(400, 'API 密钥不能包含换行');
  }
  const apiKey = apiKeyInput || current.apiKey;
  const enabled = input.enabled === true;
  if (enabled && !apiKey) {
    throw new HttpError(400, '启用 AI 助手前必须填写 API 密钥');
  }
  return { enabled, provider, model, baseUrl, region, apiKey };
}

/**
 * 兼容由旧启动脚本创建的容器：.m0/horizon.env 缺失时，
 * 从正在运行的 Horizon 容器读取管理员配置，避免重建后登录失效。
 */
function runningHorizonUsers() {
  try {
    const docker = localDocker();
    const ids = docker(['compose', '--project-name', projectName, '--file', composeFile, 'ps', '-q', 'horizon'],
      { encoding: 'utf8', timeout: 15_000, stdio: ['ignore', 'pipe', 'pipe'] });
    const containerId = ids.status === 0 ? ids.stdout.trim() : '';
    if (!containerId) {
      return {};
    }
    const inspected = docker(['inspect', containerId, '--format', '{{json .Config.Env}}'],
      { encoding: 'utf8', timeout: 15_000, stdio: ['ignore', 'pipe', 'pipe'] });
    if (inspected.status !== 0) {
      return {};
    }
    const entry = JSON.parse(inspected.stdout).find((item) => item.startsWith('HORIZON_AUTH_LOCAL_USERS='));
    return entry ? { PDA_M0_HORIZON_USERS: entry.slice(entry.indexOf('=') + 1) } : {};
  } catch {
    return {};
  }
}

function restartHorizon() {
  const docker = localDocker();
  const envOverrides = {
    ...process.env,
    ...runningHorizonUsers(),
    ...readEnvFile(USERS_ENV_PATH),
    ...readEnvFile(AI_ENV_PATH),
  };
  const result = docker([
    'compose', '--project-name', projectName, '--file', composeFile,
    'up', '-d', '--no-deps', '--force-recreate', '--wait', '--wait-timeout', '120', 'horizon',
  ], { envOverrides, encoding: 'utf8', timeout: 180_000, stdio: ['ignore', 'pipe', 'pipe'] });
  if (result.error) {
    throw new HttpError(500, `无法调用 Docker：${result.error.message}`);
  }
  if (result.status !== 0) {
    const detail = (result.stderr ?? '').trim().split('\n').slice(-3).join(' ');
    throw new HttpError(500, `Horizon 重启失败：${detail || '未知错误'}`);
  }
}

async function saveAiConfig(request, response) {
  const session = requireAdmin(request);
  const body = await readJsonBody(request);
  const raw = readEnvFile(AI_ENV_PATH);
  const current = { apiKey: raw.PDA_M0_AI_API_KEY ?? '' };
  const config = validateAiConfig(body, current);
  writeEnvFile(AI_ENV_PATH, {
    PDA_M0_AI_ENABLED: config.enabled ? 'true' : 'false',
    PDA_M0_AI_PROVIDER: config.provider,
    PDA_M0_AI_MODEL: config.model,
    PDA_M0_AI_BASE_URL: config.baseUrl,
    PDA_M0_AI_REGION: config.region,
    PDA_M0_AI_API_KEY: config.apiKey,
  });
  restartHorizon();
  sendJson(response, 200, { ok: true, operator: session.username, ...readAiConfig() });
}

function listServices() {
  const docker = localDocker();
  const result = docker([
    'compose', '--project-name', projectName, '--file', composeFile, 'ps', '--format', 'json',
  ], { encoding: 'utf8', timeout: 20_000, stdio: ['ignore', 'pipe', 'pipe'] });
  if (result.error || result.status !== 0) {
    throw new HttpError(500, '无法读取容器状态，请确认本地 Docker 已启动');
  }
  return result.stdout.split('\n').filter(Boolean).map((line) => {
    const row = JSON.parse(line);
    return {
      service: row.Service,
      state: row.State,
      health: row.Health || '',
      status: row.Status || '',
    };
  }).sort((left, right) => left.service.localeCompare(right.service));
}

async function serveStatic(pathname, response) {
  const entry = STATIC_FILES.get(pathname);
  if (!entry) {
    throw new HttpError(404, '页面不存在');
  }
  const content = await readFile(join(projectRoot, 'deploy', entry.file));
  response.writeHead(200, { 'content-type': entry.type, 'cache-control': 'no-store' });
  response.end(content);
}

async function route(request, response) {
  const url = new URL(request.url, `http://${HOST}:${PORT}`);
  const pathname = url.pathname;
  if (request.method === 'GET' && STATIC_FILES.has(pathname)) {
    await serveStatic(pathname, response);
    return;
  }
  if (pathname === '/api/session') {
    if (request.method === 'POST') {
      await login(request, response);
      return;
    }
    if (request.method === 'DELETE') {
      logout(request, response);
      return;
    }
    const session = currentSession(request);
    if (!session) {
      sendError(response, 401, '未登录');
      return;
    }
    sendJson(response, 200, { username: session.username, roles: session.roles });
    return;
  }
  if (pathname === '/api/ai-config') {
    if (request.method === 'GET') {
      requireAdmin(request);
      sendJson(response, 200, readAiConfig());
      return;
    }
    if (request.method === 'PUT') {
      await saveAiConfig(request, response);
      return;
    }
  }
  if (pathname === '/api/services' && request.method === 'GET') {
    requireAdmin(request);
    sendJson(response, 200, listServices());
    return;
  }
  throw new HttpError(404, '接口不存在');
}

const server = createServer(async (request, response) => {
  response.setHeader('x-content-type-options', 'nosniff');
  response.setHeader('x-frame-options', 'DENY');
  response.setHeader('referrer-policy', 'no-referrer');
  response.setHeader('content-security-policy',
    "default-src 'self'; script-src 'self'; style-src 'self' 'unsafe-inline'; img-src 'self' data:; connect-src 'self'; frame-ancestors 'none'");
  try {
    await route(request, response);
  } catch (error) {
    const status = error instanceof HttpError ? error.status : 500;
    const message = error instanceof HttpError ? error.message : '配置台内部错误';
    if (status === 500) {
      process.stderr.write(`[console] ${error?.stack ?? error}\n`);
    }
    if (!response.headersSent) {
      sendError(response, status, message);
    } else {
      response.end();
    }
  }
});

server.listen(PORT, HOST, () => {
  process.stdout.write(`配置台已启动：http://${HOST}:${PORT}（使用 Horizon 管理员账号登录）\n`);
});
