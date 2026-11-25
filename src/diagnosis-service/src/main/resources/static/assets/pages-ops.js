/* 管理台页面：告警、审计、系统管理。 */
(function () {
  const P = window.PDA;
  const PAGES = window.PDA_PAGES;

  PAGES.alerts = {
    title: '告警',
    async load(root) {
      root.innerHTML = '<h1>告警</h1><p class="muted">诊断报告中的 critical 结论自动转告警，可确认。</p>'
        + '<div class="row"><label>条数</label><input id="alert-limit" type="number" min="1" max="500" value="50">'
        + '<button id="alert-refresh" class="primary" type="button">刷新</button></div>'
        + '<p id="alert-status" class="status" role="status"></p><div id="alert-body"></div>';
      const status = document.getElementById('alert-status');

      async function refresh() {
        try {
          const limit = Math.max(1, Math.min(Number(P.text('alert-limit')) || 50, 500));
          const alerts = await P.call('/diagnosis/alerts?limit=' + limit);
          document.getElementById('alert-body').innerHTML = P.table(
            ['级别', '规则', 'Trace', '标题', '时间', '状态', '操作'],
            (alerts || []).map((alert) => [P.badge(alert.severity, P.severityLevel(alert.severity)),
              P.esc(alert.ruleId), P.esc(alert.traceId), P.esc(alert.title),
              P.esc(P.fmtTime(alert.createdAtMs)),
              P.badge(alert.acknowledged ? '已确认' : '未确认', alert.acknowledged ? 'ok' : 'warning'),
              alert.acknowledged ? '-' : '<button type="button" data-ack="'
                + P.esc(alert.alertId) + '">确认</button>']));
          document.querySelectorAll('button[data-ack]').forEach((button) => {
            button.addEventListener('click', async () => {
              try {
                await P.call('/diagnosis/alerts/' + encodeURIComponent(button.dataset.ack) + '/ack',
                  { method: 'POST' });
                await refresh();
              } catch (error) {
                P.fail(status, error);
              }
            });
          });
          P.setStatus(status, '已刷新 ' + P.fmtTime(Date.now()));
        } catch (error) {
          P.fail(status, error);
        }
      }

      P.on('alert-refresh', 'click', refresh);
      await refresh();
    }
  };

  PAGES.audit = {
    title: '审计',
    async load(root) {
      root.innerHTML = '<h1>审计</h1><p class="muted">记录每次诊断接口调用的主体、角色、租户、环境与结果（仅管理员）。</p>'
        + '<div class="row"><label>条数</label><input id="audit-limit" type="number" min="1" max="500" value="100">'
        + '<button id="audit-refresh" class="primary" type="button">刷新</button></div>'
        + '<p id="audit-status" class="status" role="status"></p><div id="audit-body"></div>';
      const status = document.getElementById('audit-status');

      async function refresh() {
        try {
          const limit = Math.max(1, Math.min(Number(P.text('audit-limit')) || 100, 500));
          const entries = await P.call('/diagnosis/gov/audit?limit=' + limit);
          document.getElementById('audit-body').innerHTML = P.table(
            ['时间', '方法', '路径', '主体', '角色', '租户', '环境', '状态', '耗时 ms'],
            (entries || []).map((entry) => [P.esc(P.fmtTime(entry.atMs)), P.esc(entry.method),
              P.esc(entry.path), P.esc(entry.principal), P.esc(entry.role), P.esc(entry.tenant),
              P.esc(entry.env), P.esc(entry.status), P.esc(entry.durationMs)]));
          P.setStatus(status, '已刷新 ' + P.fmtTime(Date.now()));
        } catch (error) {
          P.fail(status, error);
        }
      }

      P.on('audit-refresh', 'click', refresh);
      await refresh();
    }
  };

  PAGES.system = {
    title: '系统管理',
    async load(root) {
      root.innerHTML = '<h1>系统管理</h1><p class="muted">生效配置、配额、密钥引用、配置申请与冻结运行。</p>'
        + '<div class="row"><button id="sys-refresh" class="primary" type="button">刷新</button></div>'
        + '<p id="sys-status" class="status" role="status"></p><div id="sys-body"></div>';
      const status = document.getElementById('sys-status');

      async function refresh() {
        try {
          const results = await Promise.all([
            P.call('/diagnosis/gov/config'), P.call('/diagnosis/gov/quota'),
            P.call('/diagnosis/gov/quota/all').catch(() => null),
            P.call('/diagnosis/gov/keys').catch(() => null),
            P.call('/diagnosis/gov/config-requests').catch(() => null),
            P.call('/diagnosis/gov/runs').catch(() => null),
            P.call('/diagnosis/health').catch(() => null)
          ]);
          const config = results[0];
          const quota = results[1];
          const allQuotas = results[2];
          const keys = results[3] || [];
          const requests = results[4] || [];
          const runs = results[5] || [];
          const health = results[6];
          document.getElementById('sys-body').innerHTML = '<div class="grid">'
            + '<div class="card"><span class="muted">健康状态</span><strong>'
            + P.esc(health ? health.status : '不可用') + '</strong></div>'
            + '<div class="card"><span class="muted">鉴权模式</span><strong>' + P.esc(config.authMode) + '</strong></div>'
            + '<div class="card"><span class="muted">路由 / 模型</span><strong>'
            + P.esc(config.route + ' / ' + config.model) + '</strong></div>'
            + '<div class="card"><span class="muted">本租户配额</span><strong>'
            + P.esc(quota.runsUsed + '/' + quota.runsLimit + ' 运行 · '
              + quota.modelCallsUsed + '/' + quota.modelCallsLimit + ' 模型') + '</strong></div></div>'
            + '<h2>租户配额</h2>' + (allQuotas
              ? P.table(['租户', '运行', '模型调用', '熔断', '说明'], allQuotas.map((state) =>
                [P.esc(state.tenant), state.runsUsed + '/' + state.runsLimit,
                  state.modelCallsUsed + '/' + state.modelCallsLimit,
                  P.badge(state.circuitOpen ? '熔断中' : '正常', state.circuitOpen ? 'critical' : 'ok'),
                  P.esc(state.note)]))
              : '<p class="muted">需要管理员权限</p>')
            + '<h2>密钥引用</h2>' + P.table(['引用', '供应方', '环境变量', '已注入'], keys.map((key) =>
              [P.esc(key.refId), P.esc(key.provider), P.esc(key.envVar),
                P.badge(key.configured ? '是' : '否', key.configured ? 'ok' : 'warning')]))
            + '<h2>配置申请</h2>' + P.table(['申请', '路由', '模型', '状态', '申请人', '审批人'], requests.map((request) =>
              [P.esc(request.requestId.slice(0, 8)), P.esc(request.route || '-'), P.esc(request.model || '-'),
                P.esc(request.status), P.esc(request.requestedBy), P.esc(request.decidedBy || '-')]))
            + '<h2>冻结运行（T17）</h2>' + P.table(['运行', 'Trace', '路由', '模型', '策略', '冻结时间'],
              runs.map((run) => [P.esc(run.runId.slice(0, 8)), P.esc(run.traceId),
                P.esc(run.frozen.route), P.esc(run.frozen.model), P.esc(run.frozen.collectStrategy),
                P.esc(P.fmtTime(run.frozen.frozenAt))]));
          P.setStatus(status, '已刷新 ' + P.fmtTime(Date.now()));
        } catch (error) {
          P.fail(status, error);
        }
      }

      P.on('sys-refresh', 'click', refresh);
      await refresh();
    }
  };
})();
