const assert = require('node:assert/strict');
const { chromium } = require('playwright');

const HORIZON = `http://127.0.0.1:${process.env.PDA_M0_HORIZON_PORT ?? '18081'}`;
const USERNAME = process.env.PDA_M0_ADMIN_USER ?? 'admin';
const UI_TIMEOUT_MS = 15_000;

function password() {
  const value = process.env.PDA_M0_ADMIN_PASSWORD;
  assert.ok(value, '请先导出 PDA_M0_ADMIN_PASSWORD 再运行浏览器验收');
  return value;
}

async function verifyAuth(page) {
  const rejected = await page.request.post(`${HORIZON}/api/auth/login`, {
    data: { username: USERNAME, password: 'invalid-test-password' },
  });
  assert.equal(rejected.status(), 401, '错误口令未被拒绝');
  const anonymous = await page.request.post(`${HORIZON}/api/explore/query`, { data: {} });
  assert.equal(anonymous.status(), 401, '匿名查询未被拒绝');

  await page.goto(HORIZON);
  await page.locator('input[type=text]').fill(USERNAME);
  await page.locator('input[type=password]').fill(password());
  await page.getByRole('button', { name: 'Sign in', exact: true }).click();
  await page.getByRole('heading', { name: 'Services Dashboard' }).waitFor();
  await page.getByRole('link', { name: /admin\s*admin/i }).waitFor();
  process.stdout.write('PASS Horizon 拒绝匿名查询及错误口令，允许管理员登录\n');
}

async function verifyTrace(page, traceId) {
  await page.getByRole('link', { name: 'Trace inspect' }).click();
  await page.getByRole('button', { name: 'Trace ID', exact: true }).click();
  await page.getByRole('textbox', { name: 'Trace ID' }).fill(traceId);
  const response = page.waitForResponse((item) => {
    const request = item.request();
    return new URL(item.url()).pathname === '/api/explore/query' && request.method() === 'POST'
      && request.postDataJSON()?.traceId === traceId;
  });
  await page.getByRole('button', { name: 'Run query', exact: true }).click();
  const query = await response;
  assert.equal(query.status(), 200, 'Horizon 查询失败');
  const result = await query.json();
  assert.equal(result.native?.traces?.length, 1, '按 ID 查询没有返回唯一链路');
  const [trace] = result.native.traces;
  assert.deepEqual(trace.traceIds, [traceId], '返回链路的 ID 与请求不一致');
  assert.ok(trace.spans.length && trace.spans.every((span) => span.traceId === traceId), '链路混入了其他请求');
  await page.getByText('GET:/orders/audit', { exact: true }).first().click();
  await page.getByText('GET:/internal/audit', { exact: true }).first().waitFor();
  process.stdout.write(`PASS Horizon 管理员查到同一 Trace ${traceId} 的两段服务调用\n`);
}

async function main() {
  const traceId = process.argv[2];
  assert.match(traceId ?? '', /^[a-zA-Z0-9.=-]{10,128}$/, '请传入最近生成的 Trace ID');
  const browser = await chromium.launch({ channel: 'chrome' });
  try {
    const page = await browser.newPage();
    page.setDefaultTimeout(UI_TIMEOUT_MS);
    await verifyAuth(page);
    await verifyTrace(page, traceId);
  } finally {
    await browser.close();
  }
}

main().catch((error) => {
  process.stderr.write(`Horizon 验收失败：${error.message.split('\n')[0]}\n`);
  process.exitCode = 1;
});
