/* 管理台页面：Agent、采集策略、数据接入、Provider/模型/路由、工具、知识库与评测。 */
(function () {
  const P = window.PDA;
  const PAGES = window.PDA_PAGES;

  PAGES.agents = {
    title: 'Agent',
    async load(root) {
      root.innerHTML = '<h1>Agent 灰度与确认</h1>'
        + '<p class="muted">T12：逐 Agent 确认目标版本；健康检查连续失败自动回滚。</p>'
        + '<div class="panel"><div class="row"><label>Agent 列表（逗号分隔）</label>'
        + '<input id="ro-agents" size="42" placeholder="agent-1,agent-2">'
        + '<label>目标版本</label><input id="ro-version" size="16" placeholder="v1.2.0">'
        + '<button id="ro-create" class="primary" type="button">创建灰度</button></div>'
        + '<p id="ro-status" class="status" role="status"></p></div>'
        + '<div id="ro-list"></div><div id="ro-detail"></div>';
      const status = document.getElementById('ro-status');
      const list = document.getElementById('ro-list');
      const detail = document.getElementById('ro-detail');

      async function refresh() {
        try {
          const [rollouts, build] = await Promise.all([
            P.call('/diagnosis/gov/rollouts'), P.call('/diagnosis/gov/build-info')
          ]);
          list.innerHTML = '<h2>灰度发布单</h2>' + P.table(['发布单', '版本', '状态', '操作'],
            (rollouts || []).map((rollout) => [P.esc(rollout.rolloutId.slice(0, 8)),
              P.esc(rollout.configVersion), P.esc(rollout.status),
              '<button type="button" data-rollout="' + P.esc(rollout.rolloutId) + '">查看</button>']))
            + '<h2>构建信息</h2>' + P.json(build);
          list.querySelectorAll('button[data-rollout]').forEach((button) => {
            button.addEventListener('click', () => show(button.dataset.rollout));
          });
        } catch (error) {
          P.fail(status, error);
        }
      }

      async function show(rolloutId) {
        try {
          render(await P.call('/diagnosis/gov/rollouts/' + encodeURIComponent(rolloutId)));
        } catch (error) {
          P.fail(status, error);
        }
      }

      function render(rollout) {
        detail.innerHTML = '<div class="panel"><h3>发布单 ' + P.esc(rollout.rolloutId) + '</h3>'
          + '<p>目标版本 ' + P.esc(rollout.configVersion) + ' · 状态 '
          + P.badge(rollout.status, rollout.status === 'ROLLED_BACK' ? 'critical'
            : rollout.status === 'ACTIVE' ? 'ok' : 'warning') + '</p>'
          + (rollout.rollbackReason ? '<p class="error">' + P.esc(rollout.rollbackReason) + '</p>' : '')
          + P.table(['Agent', '应用版本', '已确认', '失败次数', '操作'],
            rollout.agents.map((agent) => [P.esc(agent.agentId), P.esc(agent.appliedVersion),
              agent.confirmed ? '是' : '否', agent.failureCount,
              '<button type="button" data-action="confirm" data-agent="' + P.esc(agent.agentId) + '">确认</button> '
              + '<button type="button" class="danger" data-action="failure" data-agent="'
              + P.esc(agent.agentId) + '">上报失败</button>']))
          + '</div>';
        detail.querySelectorAll('button[data-action]').forEach((button) => {
          button.addEventListener('click', async () => {
            try {
              const next = await P.call('/diagnosis/gov/rollouts/' + encodeURIComponent(rollout.rolloutId)
                + '/' + button.dataset.action + '/' + encodeURIComponent(button.dataset.agent),
              { method: 'POST' });
              render(next);
              await refresh();
            } catch (error) {
              P.fail(status, error);
            }
          });
        });
      }

      P.on('ro-create', 'click', async () => {
        const agentIds = P.text('ro-agents').split(',').map((value) => value.trim()).filter(Boolean);
        if (agentIds.length === 0) {
          P.setStatus(status, '请填写至少一个 Agent', true);
          return;
        }
        try {
          const rollout = await P.call('/diagnosis/gov/rollouts',
            { method: 'POST', body: { agentIds, configVersion: P.text('ro-version') || 'unversioned' } });
          P.setStatus(status, '已创建灰度 ' + rollout.rolloutId);
          render(rollout);
          await refresh();
        } catch (error) {
          P.fail(status, error);
        }
      });
      await refresh();
    }
  };

  PAGES.collect = {
    title: '采集策略',
    async load(root) {
      root.innerHTML = '<h1>采集策略</h1><p class="muted">当前生效的采集策略与接入计数。</p>'
        + '<div id="collect-body"></div><p id="collect-status" class="status" role="status"></p>';
      const status = document.getElementById('collect-status');
      try {
        const [config, stats] = await Promise.all([
          P.call('/diagnosis/gov/config'), P.call('/diagnosis/ingest/stats').catch(() => null)
        ]);
        document.getElementById('collect-body').innerHTML = '<div class="grid">'
          + '<div class="card"><span class="muted">采集策略版本</span><strong>'
          + P.esc(config.collectStrategy) + '</strong></div>'
          + '<div class="card"><span class="muted">接入事件</span><strong>'
          + (stats ? stats.receivedEventCount : '-') + '</strong></div>'
          + '<div class="card"><span class="muted">失败事件</span><strong>'
          + (stats ? stats.failedEventCount : '-') + '</strong></div>'
          + '<div class="card"><span class="muted">清理对象</span><strong>'
          + (stats ? stats.cleanedObjectCount : '-') + '</strong></div></div>'
          + '<div class="panel"><h3>采集开关（M1 采集 Agent 环境变量）</h3>'
          + P.table(['变量', '说明'], [
            ['PDA_PROBE_ENABLED', '总开关；关闭后停止生成新证据'],
            ['PDA_PROBE_FIXED_THRESHOLD_MS', '固定慢阈值（默认 3000）'],
            ['PDA_PROBE_BASELINE_FACTOR', '基线 P95 倍数（默认 3）'],
            ['PDA_PROBE_SCAN_INTERVAL_MS', '扫描周期（默认 500）'],
            ['PDA_PROBE_UNKNOWN_END_TIMEOUT_MS', '无结束事件的收敛超时（默认 600000）']
          ]) + '<p class="hint">采集策略由部署侧环境变量控制，诊断服务只读取生效版本，不远程改写 Agent。</p></div>';
        P.setStatus(status, '已加载');
      } catch (error) {
        P.fail(status, error);
      }
    }
  };

  PAGES.ingest = {
    title: '数据接入',
    async load(root) {
      root.innerHTML = '<h1>数据接入</h1><p class="muted">证据接入服务计数与最近事件（只读代理，令牌不外露）。</p>'
        + '<div class="row"><label>最近事件数</label><input id="ing-limit" type="number" min="1" max="200" value="50">'
        + '<button id="ing-refresh" class="primary" type="button">刷新</button></div>'
        + '<p id="ing-status" class="status" role="status"></p><div id="ing-body"></div>';
      const status = document.getElementById('ing-status');

      async function refresh() {
        try {
          const limit = Math.max(1, Math.min(Number(P.text('ing-limit')) || 50, 200));
          const [stats, events] = await Promise.all([
            P.call('/diagnosis/ingest/stats'), P.call('/diagnosis/ingest/events?limit=' + limit)
          ]);
          document.getElementById('ing-body').innerHTML = '<div class="grid">'
            + '<div class="card"><span class="muted">接收批次</span><strong>' + stats.receivedBatchCount + '</strong></div>'
            + '<div class="card"><span class="muted">接收事件</span><strong>' + stats.receivedEventCount + '</strong></div>'
            + '<div class="card"><span class="muted">失败事件</span><strong>' + stats.failedEventCount + '</strong></div>'
            + '<div class="card"><span class="muted">拒绝批次</span><strong>' + stats.rejectedBatchCount + '</strong></div>'
            + '<div class="card"><span class="muted">清理对象</span><strong>' + stats.cleanedObjectCount + '</strong></div></div>'
            + '<h2>最近事件</h2>' + P.table(['事件', '节点', '类型', '状态', '发生时间'],
              (events || []).map((event) => [P.esc(event.eventId), P.esc(event.nodeId),
                P.esc(event.eventType), P.esc(event.status), P.esc(P.fmtTime(event.occurredAt))]));
          P.setStatus(status, '已刷新 ' + P.fmtTime(Date.now()));
        } catch (error) {
          P.fail(status, error);
        }
      }

      P.on('ing-refresh', 'click', refresh);
      await refresh();
    }
  };

  PAGES.routing = {
    title: 'Provider/模型/路由',
    async load(root) {
      root.innerHTML = '<h1>Provider / 模型 / 路由</h1>'
        + '<p class="muted">配置变更须提交申请，管理员批准后生效；只影响后续新运行（T17）。</p>'
        + '<div id="route-config"></div><div class="panel"><h3>提交配置变更</h3>'
        + '<div class="row"><label>路由</label><input id="route-name" size="24">'
        + '<label>模型</label><input id="route-model" size="18">'
        + '<button id="route-submit" class="primary" type="button">提交申请</button></div>'
        + '<p id="route-status" class="status" role="status"></p></div>'
        + '<div id="route-requests"></div>'
        + '<div class="panel"><h3>密钥引用</h3>'
        + '<div class="row"><label>引用名</label><input id="key-ref" size="18">'
        + '<label>供应方</label><input id="key-provider" size="14">'
        + '<label>环境变量</label><input id="key-env" size="24" placeholder="PDA_MODEL_KEY">'
        + '<button id="key-save" class="primary" type="button">登记</button></div>'
        + '<p class="hint">只登记环境变量名与是否注入，不读取、不保存、不回显明文。</p>'
        + '<div id="key-list"></div></div>';
      const status = document.getElementById('route-status');

      async function refresh() {
        try {
          const [config, requests, keys] = await Promise.all([
            P.call('/diagnosis/gov/config'), P.call('/diagnosis/gov/config-requests'),
            P.call('/diagnosis/gov/keys')
          ]);
          document.getElementById('route-config').innerHTML = '<div class="grid">'
            + '<div class="card"><span class="muted">当前路由</span><strong>' + P.esc(config.route) + '</strong></div>'
            + '<div class="card"><span class="muted">当前模型</span><strong>' + P.esc(config.model) + '</strong></div>'
            + '<div class="card"><span class="muted">租户 / 环境</span><strong>'
            + P.esc(config.tenant + ' / ' + config.env) + '</strong></div></div>';
          document.getElementById('route-requests').innerHTML = '<h2>配置申请</h2>'
            + P.table(['申请', '路由', '模型', '状态', '申请人', '操作'], (requests || []).map((request) =>
              [P.esc(request.requestId.slice(0, 8)), P.esc(request.route || '-'),
                P.esc(request.model || '-'), P.esc(request.status), P.esc(request.requestedBy),
                request.status === 'PENDING'
                  ? '<button type="button" data-approve="' + P.esc(request.requestId) + '">批准</button> '
                    + '<button type="button" class="danger" data-reject="' + P.esc(request.requestId) + '">驳回</button>'
                  : P.esc(request.decidedBy || '-')]));
          document.querySelectorAll('button[data-approve],button[data-reject]').forEach((button) => {
            button.addEventListener('click', async () => {
              const approve = button.dataset.approve !== undefined;
              const requestId = approve ? button.dataset.approve : button.dataset.reject;
              try {
                await P.call('/diagnosis/gov/config-requests/' + encodeURIComponent(requestId)
                  + (approve ? '/approve' : '/reject'), { method: 'POST', body: approve ? undefined : { note: '管理台驳回' } });
                await refresh();
              } catch (error) {
                P.fail(status, error);
              }
            });
          });
          document.getElementById('key-list').innerHTML = P.table(['引用', '供应方', '环境变量', '已注入'],
            (keys || []).map((key) => [P.esc(key.refId), P.esc(key.provider), P.esc(key.envVar),
              P.badge(key.configured ? '是' : '否', key.configured ? 'ok' : 'warning')]));
        } catch (error) {
          P.fail(status, error);
        }
      }

      P.on('route-submit', 'click', async () => {
        try {
          await P.call('/diagnosis/gov/config-requests', {
            method: 'POST',
            body: { route: P.text('route-name'), model: P.text('route-model') }
          });
          P.setStatus(status, '申请已提交，等待管理员批准');
          await refresh();
        } catch (error) {
          P.fail(status, error);
        }
      });

      P.on('key-save', 'click', async () => {
        try {
          await P.call('/diagnosis/gov/keys', {
            method: 'POST',
            body: { refId: P.text('key-ref'), provider: P.text('key-provider'), envVar: P.text('key-env') }
          });
          P.setStatus(status, '密钥引用已登记');
          await refresh();
        } catch (error) {
          P.fail(status, error);
        }
      });
      await refresh();
    }
  };

  PAGES.tools = {
    title: 'Prompt/工作流/工具',
    async load(root) {
      root.innerHTML = '<h1>Prompt / 工作流 / 工具</h1>'
        + '<p class="muted">只读工具网关（T11）：证据文本不参与工具路由，无 Shell 与外发工具。</p>'
        + '<div id="tools-list"></div><div class="panel"><h3>调用工具</h3>'
        + '<div class="row"><label>工具</label><select id="tool-name"></select></div>'
        + '<textarea id="tool-params" placeholder=\'{"traceId":"..."}\'></textarea>'
        + '<div class="row"><button id="tool-invoke" class="primary" type="button">调用</button></div>'
        + '<p id="tool-status" class="status" role="status"></p><div id="tool-result"></div></div>'
        + '<div class="panel"><h3>受限模型调查边界</h3><ul>'
        + '<li>只送规则结论与脱敏 SQL 模板，不接原始证据包。</li>'
        + '<li>不提供工具调用能力，证据中的指令不改变权限。</li>'
        + '<li>模型不可用、配额用尽或熔断时跳过，规则报告照常产出。</li>'
        + '</ul></div>';
      const status = document.getElementById('tool-status');
      try {
        const tools = await P.call('/diagnosis/tools');
        document.getElementById('tools-list').innerHTML = '<h2>工具清单</h2>'
          + P.table(['名称', '说明', '必填参数'], (tools || []).map((tool) =>
            [P.esc(tool.name), P.esc(tool.description),
              P.esc(Array.from(tool.requiredParams || []).join('，') || '-')]));
        document.getElementById('tool-name').innerHTML = (tools || [])
          .map((tool) => '<option value="' + P.esc(tool.name) + '">' + P.esc(tool.name) + '</option>').join('');
      } catch (error) {
        P.fail(status, error);
      }

      P.on('tool-invoke', 'click', async () => {
        const tool = P.text('tool-name');
        let params = {};
        const raw = P.text('tool-params');
        if (raw) {
          try {
            params = JSON.parse(raw);
          } catch (error) {
            P.setStatus(status, '参数须为 JSON 对象', true);
            return;
          }
        }
        try {
          const body = { tool };
          Object.keys(params).forEach((key) => {
            body[key] = String(params[key]);
          });
          const result = await P.call('/diagnosis/tools/invoke', { method: 'POST', body });
          document.getElementById('tool-result').innerHTML = P.json(result);
          P.setStatus(status, result.ok ? '调用成功' : '调用被拒绝：' + result.error, !result.ok);
        } catch (error) {
          P.fail(status, error);
        }
      });
    }
  };

  PAGES.knowledge = {
    title: '知识库/评测',
    async load(root) {
      root.innerHTML = '<h1>知识库 / 评测</h1>'
        + '<p class="muted">内置黄金样本回归规则引擎：慢 SQL、连接池等待、重复 SQL、异步排队、锁等待。</p>'
        + '<div class="row"><button id="eval-run" class="primary" type="button">运行评测</button></div>'
        + '<p id="eval-status" class="status" role="status"></p><div id="eval-body"></div>';
      const status = document.getElementById('eval-status');
      P.on('eval-run', 'click', async () => {
        try {
          const report = await P.call('/diagnosis/eval/run', { method: 'POST' });
          document.getElementById('eval-body').innerHTML = '<div class="grid">'
            + '<div class="card"><span class="muted">样本数</span><strong>' + report.total + '</strong></div>'
            + '<div class="card"><span class="muted">通过</span><strong>' + report.passed + '</strong></div>'
            + '<div class="card"><span class="muted">通过率</span><strong>' + report.passRate + '%</strong></div>'
            + '<div class="card"><span class="muted">评测时间</span><strong>'
            + P.esc(P.fmtTime(report.evaluatedAtMs)) + '</strong></div></div>'
            + P.table(['样本', '预期规则', '命中', '说明'], report.cases.map((item) =>
              [P.esc(item.caseId), P.esc(item.expectedRule),
                P.badge(item.hit ? '命中' : '未命中', item.hit ? 'ok' : 'critical'), P.esc(item.note)]));
          P.setStatus(status, report.passed === report.total ? '评测全部通过' : '存在未命中样本', report.passed !== report.total);
        } catch (error) {
          P.fail(status, error);
        }
      });
    }
  };
})();
