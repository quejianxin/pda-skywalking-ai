import { createServer } from 'node:http';
import { randomBytes } from 'node:crypto';
import { readFile } from 'node:fs/promises';
import { join } from 'node:path';
import { localDocker, projectName, projectRoot } from './docker.mjs';

const HOST = '127.0.0.1';
const PORT = Number(process.env.PDA_CONSOLE_PORT ?? 18_082);
const HORIZON_URL = process.env.PDA_CONSOLE_HORIZON_URL ?? 'http://127.0.0.1:18081';
const COOKIE_NAME = 'pda_console_sid';
const SESSION_TTL_MS = 30 * 60_000;
const MAX_BODY_BYTES = 8 * 1024;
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
    throw new HttpError(403, '该账号没有管理员角色，不能访问配置台');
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

function listServices() {
  const docker = localDocker();
  const result = docker([
    'ps', '-a', '--filter', `label=com.docker.compose.project=${projectName}`,
    '--filter', `label=com.docker.compose.project.working_dir=${projectRoot}`,
    '--format', '{{json (.Label "com.docker.compose.service")}}\t{{json .State}}\t{{json .Status}}',
  ], { encoding: 'utf8', timeout: 20_000, stdio: ['ignore', 'pipe', 'pipe'] });
  if (result.error || result.status !== 0) {
    throw new HttpError(500, '无法读取容器状态，请确认本地 Docker 已启动');
  }
  return result.stdout.split('\n').filter(Boolean).map((line) => {
    const [service, state, status] = line.split('\t').map((field) => JSON.parse(field));
    return { service, state, health: status.match(/\((healthy|unhealthy|health: starting)\)$/)?.[1] ?? '' };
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
