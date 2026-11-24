const loginView = document.getElementById('login-view');
const appView = document.getElementById('app-view');
const loginError = document.getElementById('login-error');
const aiForm = document.getElementById('ai-form');
const aiStatus = document.getElementById('ai-status');
const keyBadge = document.getElementById('key-badge');
const servicesBody = document.getElementById('services-body');
const servicesStatus = document.getElementById('services-status');

async function api(path, options = {}) {
  const response = await fetch(path, {
    headers: { 'content-type': 'application/json' },
    ...options,
  });
  const payload = await response.json().catch(() => ({}));
  if (!response.ok) {
    const error = new Error(payload.error || `请求失败（${response.status}）`);
    error.status = response.status;
    throw error;
  }
  return payload;
}

function showLogin() {
  appView.hidden = true;
  loginView.hidden = false;
}

function showApp(username) {
  document.getElementById('account-name').textContent = username;
  loginView.hidden = true;
  appView.hidden = false;
  loadAiConfig();
}

async function boot() {
  try {
    const session = await api('/api/session');
    showApp(session.username);
  } catch {
    showLogin();
  }
}

loginView.addEventListener('submit', async (event) => {
  event.preventDefault();
  const form = new FormData(loginView);
  loginError.textContent = '';
  try {
    const session = await api('/api/session', {
      method: 'POST',
      body: JSON.stringify({ username: form.get('username'), password: form.get('password') }),
    });
    loginView.reset();
    showApp(session.username);
  } catch (error) {
    loginError.textContent = error.message;
  }
});

document.getElementById('logout').addEventListener('click', async () => {
  await api('/api/session', { method: 'DELETE' }).catch(() => {});
  showLogin();
});

document.getElementById('nav').addEventListener('click', (event) => {
  const button = event.target.closest('.nav-item');
  if (!button) {
    return;
  }
  for (const item of document.querySelectorAll('.nav-item')) {
    item.classList.toggle('active', item === button);
  }
  for (const view of document.querySelectorAll('.view')) {
    view.hidden = view.id !== `view-${button.dataset.view}`;
  }
  if (button.dataset.view === 'services') {
    loadServices();
  }
});

function applyProviderVisibility() {
  const provider = aiForm.elements.provider.value;
  for (const field of aiForm.querySelectorAll('[data-provider]')) {
    field.hidden = field.dataset.provider !== provider;
  }
}

async function loadAiConfig() {
  try {
    const config = await api('/api/ai-config');
    aiForm.elements.provider.value = config.provider;
    aiForm.elements.model.value = config.model;
    aiForm.elements.baseUrl.value = config.baseUrl;
    aiForm.elements.region.value = config.region;
    aiForm.elements.apiKey.value = '';
    aiForm.elements.enabled.checked = config.enabled;
    keyBadge.hidden = !config.hasApiKey;
    applyProviderVisibility();
    if (!config.hasApiKey) {
      aiStatus.textContent = '尚未保存 API 密钥';
      aiStatus.className = 'status';
    }
  } catch (error) {
    if (error.status === 401) {
      showLogin();
      return;
    }
    aiStatus.textContent = error.message;
    aiStatus.className = 'status error';
  }
}

aiForm.elements.provider.addEventListener('change', applyProviderVisibility);

aiForm.addEventListener('submit', async (event) => {
  event.preventDefault();
  const submit = aiForm.querySelector('button[type="submit"]');
  submit.disabled = true;
  aiStatus.textContent = '正在保存并重启 Horizon，约需 10–60 秒…';
  aiStatus.className = 'status';
  try {
    const config = await api('/api/ai-config', {
      method: 'PUT',
      body: JSON.stringify({
        provider: aiForm.elements.provider.value,
        model: aiForm.elements.model.value,
        baseUrl: aiForm.elements.baseUrl.value,
        region: aiForm.elements.region.value,
        apiKey: aiForm.elements.apiKey.value,
        enabled: aiForm.elements.enabled.checked,
      }),
    });
    aiForm.elements.apiKey.value = '';
    keyBadge.hidden = !config.hasApiKey;
    aiStatus.textContent = config.enabled
      ? '已保存，Horizon 已重启；打开 Horizon 的「AI 助手」即可使用。'
      : '已保存，AI 助手保持关闭。';
    aiStatus.className = 'status ok';
  } catch (error) {
    if (error.status === 401) {
      showLogin();
      return;
    }
    aiStatus.textContent = error.message;
    aiStatus.className = 'status error';
  } finally {
    submit.disabled = false;
  }
});

async function loadServices() {
  servicesStatus.textContent = '';
  try {
    const rows = await api('/api/services');
    servicesBody.replaceChildren(...rows.map((row) => {
      const tr = document.createElement('tr');
      for (const value of [row.service, row.state, row.health || '—']) {
        const cell = document.createElement('td');
        cell.textContent = value;
        tr.append(cell);
      }
      return tr;
    }));
  } catch (error) {
    if (error.status === 401) {
      showLogin();
      return;
    }
    servicesStatus.textContent = error.message;
    servicesStatus.className = 'status error';
  }
}

document.getElementById('refresh-services').addEventListener('click', loadServices);

boot();
