/* 管理台公共工具：鉴权、请求、转义与渲染辅助。 */
window.PDA_PAGES = window.PDA_PAGES || {};
window.PDA = (function () {
  const TOKEN_KEY = 'pda-diag-token';
  const ESCAPES = { '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' };

  function token() {
    return sessionStorage.getItem(TOKEN_KEY) || '';
  }

  function setToken(value) {
    if (value) {
      sessionStorage.setItem(TOKEN_KEY, value);
    } else {
      sessionStorage.removeItem(TOKEN_KEY);
    }
  }

  function esc(value) {
    return String(value === null || value === undefined ? '' : value)
      .replace(/[&<>"']/g, (ch) => ESCAPES[ch]);
  }

  function fmtTime(ms) {
    if (!ms) {
      return '-';
    }
    return new Date(ms).toLocaleString('zh-CN', { hour12: false });
  }

  async function call(path, options) {
    const settings = options || {};
    const headers = { Accept: 'application/json' };
    if (settings.body !== undefined) {
      headers['Content-Type'] = 'application/json';
    }
    if (token()) {
      headers.Authorization = 'Bearer ' + token();
    }
    const response = await fetch(path, {
      method: settings.method || 'GET',
      headers,
      body: settings.body === undefined ? undefined : JSON.stringify(settings.body)
    });
    const text = await response.text();
    let data = null;
    try {
      data = text ? JSON.parse(text) : null;
    } catch (ignored) {
      data = text;
    }
    if (!response.ok) {
      const message = data && data.message ? data.message : 'HTTP ' + response.status;
      const error = new Error(message);
      error.status = response.status;
      throw error;
    }
    return data;
  }

  function setStatus(node, message, isError) {
    if (!node) {
      return;
    }
    node.textContent = message || '';
    node.className = 'status' + (isError ? ' error' : '');
  }

  function json(value) {
    return '<pre class="json">' + esc(JSON.stringify(value, null, 2)) + '</pre>';
  }

  /** columns 为表头文本；rows 为已转义的单元格 HTML 数组。 */
  function table(columns, rows) {
    if (!rows || rows.length === 0) {
      return '<p class="muted">暂无数据</p>';
    }
    const head = columns.map((column) => '<th>' + esc(column) + '</th>').join('');
    const body = rows.map((row) => '<tr>' + row.map((cell) => '<td>' + cell + '</td>').join('') + '</tr>').join('');
    return '<table><thead><tr>' + head + '</tr></thead><tbody>' + body + '</tbody></table>';
  }

  function badge(text, level) {
    return '<span class="badge ' + esc(level || '') + '">' + esc(text) + '</span>';
  }

  function severityLevel(severity) {
    if (severity === 'critical') {
      return 'critical';
    }
    if (severity === 'warning') {
      return 'warning';
    }
    return 'ok';
  }

  /** 绑定元素事件；元素不存在时静默跳过。 */
  function on(id, event, handler) {
    const node = document.getElementById(id);
    if (node) {
      node.addEventListener(event, handler);
    }
  }

  function text(id) {
    const node = document.getElementById(id);
    return node ? node.value.trim() : '';
  }

  function fail(node, error) {
    const suffix = error && error.status === 401 ? '（请填写访问令牌）' : '';
    setStatus(node, '请求失败：' + (error && error.message ? error.message : error) + suffix, true);
  }

  return { call, esc, fmtTime, setStatus, json, table, badge, severityLevel, on, text, fail, token, setToken };
})();
