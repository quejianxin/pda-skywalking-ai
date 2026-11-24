const loginView = document.getElementById('login-view');
const appView = document.getElementById('app-view');
const loginError = document.getElementById('login-error');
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

let servicesRevision = 0;

function showLogin() {
  servicesRevision++;
  servicesBody.replaceChildren();
  servicesStatus.textContent = '';
  appView.hidden = true;
  loginView.hidden = false;
}

function showApp(username) {
  document.getElementById('account-name').textContent = username;
  loginView.hidden = true;
  appView.hidden = false;
  if (!document.getElementById('view-services').hidden) void loadServices();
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

async function loadServices() {
  const revision = ++servicesRevision;
  servicesStatus.textContent = '';
  try {
    const rows = await api('/api/services');
    if (revision !== servicesRevision) return;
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
    if (revision !== servicesRevision) return;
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
