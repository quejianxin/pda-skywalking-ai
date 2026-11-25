/* 管理台页面：总览、故障分析、关系图、证据校验。 */
(function () {
  const P = window.PDA;
  const PAGES = window.PDA_PAGES;

  PAGES.overview = {
    title: '总览',
    async load(root) {
      root.innerHTML = '<h1>总览</h1><p class="muted">诊断服务当前配置、任务、告警与接入计数。</p>'
        + '<div id="ov-cards" class="grid"></div>'
        + '<h2>最近分析任务</h2><div id="ov-runs"></div>'
        + '<h2>最近告警</h2><div id="ov-alerts"></div>'
        + '<p id="ov-status" class="status" role="status"></p>';
      const status = document.getElementById('ov-status');
      try {
        const results = await Promise.all([
          P.call('/diagnosis/gov/config'),
          P.call('/diagnosis/gov/quota'),
          P.call('/diagnosis/analysis/runs'),
          P.call('/diagnosis/alerts?limit=5'),
          P.call('/diagnosis/ingest/stats').catch(() => null)
        ]);
        const config = results[0];
        const quota = results[1];
        const runs = results[2] || [];
        const alerts = results[3] || [];
        const stats = results[4];
        const cards = [
          ['鉴权模式', config.authMode], ['当前路由', config.route], ['当前模型', config.model],
          ['采集策略', config.collectStrategy], ['租户 / 环境', config.tenant + ' / ' + config.env],
          ['运行配额', quota.runsUsed + ' / ' + quota.runsLimit],
          ['模型调用', quota.modelCallsUsed + ' / ' + quota.modelCallsLimit],
          ['接入事件', stats ? stats.receivedEventCount : '-'],
          ['接入批次', stats ? stats.receivedBatchCount : '-']
        ];
        document.getElementById('ov-cards').innerHTML = cards
          .map(([key, value]) => '<div class="card"><span class="muted">' + P.esc(key)
            + '</span><strong>' + P.esc(value) + '</strong></div>').join('');
        document.getElementById('ov-runs').innerHTML = P.table(['任务', 'Trace', '状态', '创建时间'],
          runs.slice(0, 5).map((job) => [P.esc(job.jobId.slice(0, 8)), P.esc(job.traceId),
            P.badge(job.status, job.status === 'FAILED' ? 'critical' : 'ok'), P.esc(P.fmtTime(job.createdAtMs))]));
        document.getElementById('ov-alerts').innerHTML = P.table(['级别', '规则', 'Trace', '时间'],
          alerts.map((alert) => [P.badge(alert.severity, P.severityLevel(alert.severity)),
            P.esc(alert.ruleId), P.esc(alert.traceId), P.esc(P.fmtTime(alert.createdAtMs))]));
        P.setStatus(status, '已刷新：' + P.fmtTime(Date.now()));
      } catch (error) {
        P.fail(status, error);
      }
    }
  };

  PAGES.incidents = {
    title: '故障',
    async load(root) {
      root.innerHTML = '<h1>故障分析</h1><p class="muted">提交异步诊断任务；模型不可用时仍产出规则报告。</p>'
        + '<div class="row"><label>Trace ID</label><input id="job-trace" size="42" placeholder="32~64 位 Trace ID">'
        + '<button id="job-submit" class="primary" type="button">提交分析</button>'
        + '<button id="job-refresh" type="button">刷新</button></div>'
        + '<p id="job-status" class="status" role="status"></p>'
        + '<div id="job-list"></div><div id="job-detail"></div>';
      const status = document.getElementById('job-status');
      const list = document.getElementById('job-list');
      const detail = document.getElementById('job-detail');

      async function refresh() {
        try {
          const jobs = await P.call('/diagnosis/analysis/runs');
          list.innerHTML = P.table(['任务', 'Trace', '状态', '创建', '操作'], jobs.map((job) =>
            [P.esc(job.jobId.slice(0, 8)), P.esc(job.traceId),
              P.badge(job.status, job.status === 'FAILED' ? 'critical' : 'ok'),
              P.esc(P.fmtTime(job.createdAtMs)),
              '<button type="button" data-job="' + P.esc(job.jobId) + '">查看</button>']));
          list.querySelectorAll('button[data-job]').forEach((button) => {
            button.addEventListener('click', () => show(button.dataset.job));
          });
        } catch (error) {
          P.fail(status, error);
        }
      }

      async function show(jobId) {
        try {
          const job = await P.call('/diagnosis/analysis/runs/' + encodeURIComponent(jobId));
          detail.innerHTML = renderJob(job);
          bindFeedback(jobId);
          await refresh();
        } catch (error) {
          P.fail(status, error);
        }
      }

      function bindFeedback(jobId) {
        ['useful', 'not_useful'].forEach((rating) => {
          const button = document.getElementById('fb-' + rating);
          if (button) {
            button.addEventListener('click', async () => {
              try {
                await P.call('/diagnosis/analysis/runs/' + encodeURIComponent(jobId) + '/feedback',
                  { method: 'POST', body: { rating } });
                P.setStatus(status, '反馈已登记：' + rating);
              } catch (error) {
                P.fail(status, error);
              }
            });
          }
        });
      }

      function renderJob(job) {
        if (job.status === 'FAILED') {
          return '<h2>任务 ' + P.esc(job.jobId) + '</h2><p class="error">' + P.esc(job.error) + '</p>';
        }
        if (!job.report) {
          return '<h2>任务 ' + P.esc(job.jobId) + '</h2><p class="muted">状态：' + P.esc(job.status) + '</p>';
        }
        const report = job.report;
        const findings = report.ruleReport ? report.ruleReport.findings : [];
        const investigation = report.investigation || {};
        return '<h2>任务 ' + P.esc(job.jobId) + ' · ' + P.esc(report.traceId) + '</h2>'
          + (report.note ? '<p class="error">' + P.esc(report.note) + '</p>' : '')
          + '<div class="grid"><div class="card"><span class="muted">入口 / 数据库 / 推断</span><strong>'
          + report.entryCount + ' / ' + report.databaseCount + ' / ' + report.inferredCount
          + '</strong></div><div class="card"><span class="muted">异步时段 / 锁等待</span><strong>'
          + (report.asyncPhases || []).length + ' / ' + (report.lockWaits || []).length
          + '</strong></div></div>'
          + '<h3>规则结论</h3>'
          + P.table(['级别', '规则', '标题', '细节'], findings.map((finding) =>
            [P.badge(finding.severity, P.severityLevel(finding.severity)), P.esc(finding.ruleId),
              P.esc(finding.title), P.esc(finding.detail)]))
          + '<h3>异步时段（T05）</h3>'
          + P.table(['服务', '入口', '入队 ms', '排队 ms', '执行 ms', '验证'], (report.asyncPhases || []).map((phase) =>
            [P.esc(phase.serviceCode), P.esc(phase.endpointName), phase.enqueueMs, phase.queueWaitMs,
              phase.executeMs, P.badge(phase.verified ? '已验证' : '未验证', phase.verified ? 'ok' : 'warning')]))
          + '<h3>锁等待（T04）</h3>'
          + P.table(['会话', '锁类型', '等待 ms', '验证'], (report.lockWaits || []).map((wait) =>
            [P.esc(wait.sessionId || '-'), P.esc(wait.lockType), wait.waitMs,
              P.badge(wait.verified ? '已验证' : '未验证', wait.verified ? 'ok' : 'warning')]))
          + '<h3>受限模型调查</h3><div class="panel"><p>模型：' + P.esc(investigation.model || '-')
          + '，路由：' + P.esc(investigation.route || '-') + '，可用：'
          + P.esc(investigation.available ? '是' : '否') + '</p>'
          + (investigation.summary ? '<p>' + P.esc(investigation.summary) + '</p>' : '')
          + '<p class="muted">' + P.esc(investigation.note || '') + '</p></div>'
          + '<div class="row"><button type="button" id="fb-useful">结论有用</button>'
          + '<button type="button" id="fb-not_useful">结论无用</button></div>';
      }

      P.on('job-submit', 'click', async () => {
        const traceId = P.text('job-trace');
        if (!traceId) {
          P.setStatus(status, '请填写 Trace ID', true);
          return;
        }
        try {
          const job = await P.call('/diagnosis/analysis/runs', { method: 'POST', body: { traceId } });
          P.setStatus(status, '已提交任务 ' + job.jobId);
          await refresh();
        } catch (error) {
          P.fail(status, error);
        }
      });
      P.on('job-refresh', 'click', refresh);
      await refresh();
    }
  };

  PAGES.graph = {
    title: '关系图',
    async load(root) {
      root.innerHTML = '<h1>关系图</h1><p class="muted">代码瀑布、SQL 聚合、锁等待、异步时段与线程关联。</p>'
        + '<div class="row"><label>Trace ID</label><input id="graph-trace" size="42">'
        + '<button id="graph-load" class="primary" type="button">查询</button></div>'
        + '<p id="graph-status" class="status" role="status"></p><div id="graph-body"></div>';
      const status = document.getElementById('graph-status');
      const body = document.getElementById('graph-body');

      async function load() {
        const traceId = P.text('graph-trace');
        if (!traceId) {
          P.setStatus(status, '请填写 Trace ID', true);
          return;
        }
        const base = '/diagnosis/traces/' + encodeURIComponent(traceId);
        try {
          const [waterfall, summary, sql, locks, async, threads] = await Promise.all([
            P.call(base + '/waterfall'), P.call(base + '/summary'), P.call(base + '/sql'),
            P.call(base + '/locks'), P.call(base + '/async'), P.call(base + '/threads')
          ]);
          body.innerHTML = (summary.traceMissing
            ? '<p class="error">' + P.esc(summary.note || 'Trace 缺失') + '</p>' : '')
            + '<div class="grid"><div class="card"><span class="muted">入口 / 数据库 / 推断</span><strong>'
            + summary.entryCount + ' / ' + summary.databaseCount + ' / ' + summary.inferredCount
            + '</strong></div><div class="card"><span class="muted">锁等待 / 异步</span><strong>'
            + summary.lockWaitCount + ' / ' + summary.asyncCount + '</strong></div></div>'
            + '<h2>代码瀑布</h2><div class="tree">' + renderTree(waterfall.roots) + '</div>'
            + '<h2>SQL 聚合（T13）</h2>'
            + P.table(['模板', '次数', '合计 ms', '最小/最大 ms'], (sql.aggregates || []).map((item) =>
              [P.esc(item.template), item.count, item.totalMs, item.minMs + ' / ' + item.maxMs]))
            + '<h2>锁等待（T04）</h2>'
            + P.table(['会话', '锁类型', '等待 ms', '验证', '说明'], (locks.waits || []).map((wait) =>
              [P.esc(wait.sessionId || '-'), P.esc(wait.lockType), wait.waitMs,
                P.badge(wait.verified ? '已验证' : '未验证', wait.verified ? 'ok' : 'warning'),
                P.esc(wait.note)]))
            + '<h2>异步时段（T05）</h2>'
            + P.table(['服务', '入口', '入队 ms', '排队 ms', '执行 ms', '验证'], (async.phases || []).map((phase) =>
              [P.esc(phase.serviceCode), P.esc(phase.endpointName), phase.enqueueMs, phase.queueWaitMs,
                phase.executeMs, P.badge(phase.verified ? '已验证' : '未验证', phase.verified ? 'ok' : 'warning')]))
            + '<h2>线程关联（T15）</h2>'
            + P.table(['线程键', '线程名', 'Span 数', '合计 ms', '最大 ms'], (threads.threads || []).map((group) =>
              [P.esc(group.threadKey), P.esc(group.threadName || '-'), group.spanCount,
                group.totalMs, group.maxMs]));
          P.setStatus(status, '已加载 ' + P.fmtTime(Date.now()));
        } catch (error) {
          P.fail(status, error);
        }
      }

      P.on('graph-load', 'click', load);
    }
  };

  function renderTree(nodes) {
    if (!nodes || nodes.length === 0) {
      return '<p class="muted">无节点</p>';
    }
    return '<ul>' + nodes.map((node) => {
      const flags = [];
      if (node.criticalPath) {
        flags.push('关键路径');
      }
      if (node.confidence === 'inferred') {
        flags.push('推断');
      }
      if (node.lockWait) {
        flags.push('锁等待 ' + node.lockWait.waitMs + 'ms' + (node.lockWait.verified ? '' : '(未验证)'));
      }
      if (node.asyncPhases) {
        flags.push('排队 ' + node.asyncPhases.queueWaitMs + 'ms' + (node.asyncPhases.verified ? '' : '(未验证)'));
      }
      const label = P.esc(node.serviceCode) + ' · ' + P.esc(node.endpointName)
        + ' [' + P.esc(node.kind) + '] self ' + node.selfTimeMs + 'ms';
      const suffix = flags.length ? ' <span class="muted">(' + P.esc(flags.join('，')) + ')</span>' : '';
      return '<li><span class="node' + (node.criticalPath ? ' critical-path' : '') + '">'
        + label + suffix + '</span>' + renderTree(node.children) + '</li>';
    }).join('') + '</ul>';
  }

  PAGES.evidence = {
    title: '证据校验',
    async load(root) {
      root.innerHTML = '<h1>证据校验</h1>'
        + '<p class="muted">T10：拒绝不存在或越界的证据 ID；T16：SQL 敏感参数脱敏校验。</p>'
        + '<div class="panel"><h3>事件 ID 校验</h3>'
        + '<div class="row"><input id="ev-id" size="42" placeholder="事件 ID（十六进制/连字符）">'
        + '<button id="ev-check" class="primary" type="button">校验</button></div>'
        + '<p id="ev-status" class="status" role="status"></p><div id="ev-result"></div></div>'
        + '<div class="panel"><h3>SQL 脱敏样本验证</h3>'
        + '<div class="row"><input id="ev-trace" size="42" placeholder="Trace ID">'
        + '<button id="ev-sanitize" type="button">验证</button></div>'
        + '<p id="ev-sanitize-status" class="status" role="status"></p><div id="ev-sanitize-result"></div></div>';
      const status = document.getElementById('ev-status');
      const sanitizeStatus = document.getElementById('ev-sanitize-status');

      P.on('ev-check', 'click', async () => {
        const eventId = P.text('ev-id');
        if (!eventId) {
          P.setStatus(status, '请填写事件 ID', true);
          return;
        }
        try {
          const result = await P.call('/diagnosis/evidence/' + encodeURIComponent(eventId) + '/check');
          document.getElementById('ev-result').innerHTML = '<p>结果：'
            + P.badge(result.valid ? '通过' : '拒绝', result.valid ? 'ok' : 'critical') + '</p>'
            + (result.reason ? '<p class="error">' + P.esc(result.reason) + '</p>' : '')
            + '<p class="muted">事件类型：' + P.esc(result.eventType || '-') + '</p>'
            + P.json(result);
          P.setStatus(status, '校验完成');
        } catch (error) {
          P.fail(status, error);
        }
      });

      P.on('ev-sanitize', 'click', async () => {
        const traceId = P.text('ev-trace');
        if (!traceId) {
          P.setStatus(sanitizeStatus, '请填写 Trace ID', true);
          return;
        }
        try {
          const results = await P.call('/diagnosis/gov/sql-sanitize/' + encodeURIComponent(traceId));
          document.getElementById('ev-sanitize-result').innerHTML = P.table(
            ['原文', '脱敏后', '是否变化', '移除字面量'],
            (results || []).map((item) => [P.esc(item.original), P.esc(item.sanitized),
              item.changed ? '是' : '否', P.esc((item.removedLiterals || []).join('，'))]));
          P.setStatus(sanitizeStatus, '验证完成');
        } catch (error) {
          P.fail(sanitizeStatus, error);
        }
      });
    }
  };
})();
