/* 管理台入口：导航、令牌与哈希路由。 */
(function () {
  const NAV = [
    ['overview', '总览'],
    ['incidents', '故障'],
    ['graph', '关系图'],
    ['agents', 'Agent'],
    ['collect', '采集策略'],
    ['ingest', '数据接入'],
    ['routing', 'Provider/模型/路由'],
    ['tools', 'Prompt/工作流/工具'],
    ['knowledge', '知识库/评测'],
    ['alerts', '告警'],
    ['audit', '审计'],
    ['system', '系统管理'],
    ['evidence', '证据校验']
  ];

  const nav = document.getElementById('nav');
  nav.innerHTML = NAV.map(([id, title]) =>
    '<button type="button" class="nav-item" data-page="' + id + '">' + title + '</button>').join('');

  function currentId() {
    const id = location.hash.replace('#', '');
    return NAV.some(([pageId]) => pageId === id) ? id : 'overview';
  }

  async function show(id) {
    nav.querySelectorAll('.nav-item').forEach((button) => {
      button.classList.toggle('active', button.dataset.page === id);
    });
    const page = window.PDA_PAGES[id];
    const root = document.getElementById('content');
    document.title = '苍穹性能诊断平台 · ' + (page ? page.title : id);
    root.innerHTML = '<p class="muted">加载中…</p>';
    if (!page) {
      root.innerHTML = '<p class="error">页面不存在：' + window.PDA.esc(id) + '</p>';
      return;
    }
    try {
      await page.load(root);
    } catch (error) {
      root.innerHTML = '<p class="error">页面加载失败：'
        + window.PDA.esc(error && error.message ? error.message : error) + '</p>';
    }
  }

  nav.addEventListener('click', (event) => {
    const button = event.target.closest('button[data-page]');
    if (button) {
      location.hash = button.dataset.page;
    }
  });
  window.addEventListener('hashchange', () => show(currentId()));

  const tokenInput = document.getElementById('token');
  const tokenState = document.getElementById('token-state');
  tokenInput.value = window.PDA.token();
  tokenState.textContent = tokenInput.value ? '已保存' : '未保存';
  document.getElementById('save-token').addEventListener('click', () => {
    window.PDA.setToken(tokenInput.value.trim());
    tokenState.textContent = window.PDA.token() ? '已保存' : '已清除';
    show(currentId());
  });

  show(currentId());
})();
