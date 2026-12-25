'use strict';

/* ============================================================
   PrjMngBOM · views
   Everything that renders a screen lives here. All text goes
   through t(); stored values stay English and are translated
   only for display.
   ============================================================ */

/* ---------------------------------------------------------- dictionary helpers */

function dictList(kind) {
  return (state.dict[kind] || []).map((o) => (typeof o === 'string' ? { v: o, zh: o } : o));
}

/** {value -> Chinese label} index, rebuilt whenever the dictionary reloads. */
function rebuildDictIndex() {
  const idx = {};
  Object.keys(state.dict || {}).forEach((kind) => {
    dictList(kind).forEach((o) => { idx[o.v] = o.zh; });
  });
  state.dictIndex = idx;
}

/** Display label of a stored value: English key as-is, Chinese label when in Chinese. */
function valLabel(v) {
  if (v == null || v === '') return '';
  if (!isZh()) return v;
  const idx = state.dictIndex || {};
  return idx[v] || v;
}

function dictOptions(kind, selected) {
  return dictList(kind).map((o) =>
    `<option value="${esc(o.v)}"${o.v === selected ? ' selected' : ''}>${esc(valLabel(o.v))}</option>`).join('');
}

function kindLabel(kind) {
  return t('kind.' + kind);
}

/* ---------------------------------------------------------- small pieces */

function badge(text, kind) {
  return `<span class="badge ${kind || ''}">${esc(text == null || text === '' ? '-' : text)}</span>`;
}

function statusBadge(s) {
  return badge(valLabel(s), STATUS_KIND[s]);
}

function progressBar(v, kind) {
  const n = Math.max(0, Math.min(100, Number(v) || 0));
  return `<div class="progress-cell"><div class="bar ${kind || ''}"><i style="width:${n}%"></i></div><span>${n}%</span></div>`;
}

function emptyBox(text, hint) {
  return `<div class="empty"><b>${esc(text)}</b>${esc(hint || '')}</div>`;
}

/* Schedule health: progress vs time consumed */
const HEALTH_KIND = {
  'Ahead': 'ok', 'On Track': 'ok', 'Completed On Time': 'ok', 'Behind': 'warn', 'Completed Late': 'warn',
  'Critical Delay': 'danger', 'Overdue': 'danger', 'Unscheduled': 'muted'
};

function healthBadge(p) {
  if (!p || !p.health) return '';
  let extra = '';
  if (p.health === 'Overdue' || p.health === 'Completed Late') {
    extra = t('health.daysOver', int(p.delay_days));
  } else if (p.health === 'Behind' || p.health === 'Critical Delay') {
    // schedule_gap = progress - share of time used; negative when behind
    const gap = -Number(p.schedule_gap || 0);
    extra = gap > 0.5 ? t('health.ptsBehind', int(gap))
      : (p.remain_days >= 0 ? t('health.daysLeft', int(p.remain_days)) : '');
  } else if (p.health === 'Unscheduled') {
    extra = '';
  } else if (p.remain_days >= 0 && p.plan_days > 0) {
    extra = t('health.daysLeft', int(p.remain_days));
  }
  return `<span class="badge ${HEALTH_KIND[p.health] || 'muted'}">${esc(t('health.' + p.health))}${extra}</span>`;
}

/* Date helpers (yyyy-MM-dd only, everything at local midnight) */
const DAY_MS = 86400000;
const dnum = (s) => {
  if (!s) return null;
  const x = Date.parse(String(s).slice(0, 10) + 'T00:00:00');
  return isNaN(x) ? null : x;
};
const dspan = (a, b) => (a == null || b == null ? 0 : Math.round((b - a) / DAY_MS) + 1);
const ddiff = (a, b) => (a == null || b == null ? 0 : Math.round((b - a) / DAY_MS));
const todayMs = () => dnum(todayISO());

/* Task duration (inclusive): plan start ~ plan end */
function taskDays(t) {
  const a = dnum(t.plan_start), b = dnum(t.plan_end);
  return a != null && b != null ? Math.max(0, ddiff(a, b) + 1) : 0;
}

/* Actual duration (inclusive): actual start ~ actual finish */
function actDays(t) {
  const a = dnum(t.act_start), b = dnum(t.done_at);
  return a != null && b != null ? Math.max(0, ddiff(a, b) + 1) : 0;
}

/* Days finished late: actual finish - plan end; >0 means the delivery slipped */
function lateDoneDays(t) {
  const e = dnum(t.plan_end), d = dnum(t.done_at);
  return e != null && d != null && d > e ? ddiff(e, d) : 0;
}

/* Progress bar tone: when done it splits into on-time / late; otherwise no colour (overdue is flagged in red text) */
function taskProgressKind(t) {
  const done = t.status === 'Done' || (Number(t.progress) || 0) >= 100;
  if (!done) return '';
  return lateDoneDays(t) > 0 ? 'warn' : 'ok';
}

/* Physical ceiling on actual hours: 24 man-hours per actual day (parallel work can exceed it)
   when only the finish date is filled, count 1 day */
function hoursCap(t) {
  const d = actDays(t) || (t.done_at ? 1 : 0);
  return d > 0 ? d * 24 : 0;
}

/* Cell that can be edited by double-click */
function editCell(scope, id, field, value, opts = {}) {
  const type = opts.type || 'text';
  const shown = opts.label != null && opts.label !== ''
    ? opts.label
    : (type === 'select' ? valLabel(value) : value);
  let inner = esc(shown);
  if (!inner) inner = '<span class="muted">—</span>';
  let optionsAttr = '';
  if (type === 'select') {
    const list = opts.options || dictList(opts.dict).map((o) => o.v);
    optionsAttr = ` data-options="${esc(JSON.stringify(list))}"`;
  }
  const cls = 'edit' + (opts.num ? ' num' : '') + (opts.money ? ' money' : '');
  return `<td class="${cls}" data-scope="${scope}" data-id="${id}" data-field="${field}"
      data-type="${type}" data-value="${esc(value)}"${optionsAttr}${opts.style ? ` style="${opts.style}"` : ''}>${inner}</td>`;
}

const PALETTE = ['#2563eb', '#0d9488', '#7c3aed', '#d97706', '#dc2626', '#0891b2', '#65a30d', '#9333ea', '#475569'];
function palette(i) { return PALETTE[i % PALETTE.length]; }

/* ---------------------------------------------------------- dashboard */

/** Manual reorder buttons: samePhase=true keeps the swap inside one phase (phase-grouped list). */
function moveBtns(x, samePhase) {
  return `<div class="row-actions" style="gap:2px">
    <button class="btn sm ghost" data-act="move-task" data-id="${x.id}" data-dir="up"
      data-phase="${samePhase ? 1 : 0}" title="${esc(t('task.moveUp'))}">↑</button>
    <button class="btn sm ghost" data-act="move-task" data-id="${x.id}" data-dir="down"
      data-phase="${samePhase ? 1 : 0}" title="${esc(t('task.moveDown'))}">↓</button>
  </div>`;
}

async function renderDashboard() {
  setHead(`<b>${esc(t('nav.dashboard'))}</b>`, '');
  const d = await api('/api/stats/overview');
  const catRows = (d.by_category || []).slice(0, 8);
  const maxCat = Math.max(1, ...catRows.map((r) => Number(r.amount) || 0));
  const totalCost = (Number(d.material_total) || 0) + (Number(d.labor_total) || 0);
  const usage = d.budget_total > 0 ? totalCost / d.budget_total * 100 : 0;

  const tasks = await api('/api/tasks');
  const open = tasks.filter((x) => x.status !== 'Done').slice(0, 8);

  $('#content').innerHTML = `
  <div class="kpi-grid">
    <div class="kpi">
      <div class="label">${esc(t('dash.activeProjects'))}</div>
      <div class="val">${int(d.project_active)}<small>/ ${int(d.project_total)}</small></div>
      <div class="sub">${esc(t('dash.doneCount', int(d.project_done)))}</div>
    </div>
    <div class="kpi">
      <div class="label">${esc(t('dash.openTasks'))}</div>
      <div class="val">${int(d.task_open)}</div>
      <div class="sub ${d.task_overdue > 0 ? 'danger' : 'ok'}">${esc(t('dash.overdueDoing', int(d.task_overdue), int(d.task_doing)))}</div>
      <div class="sub ${d.ms_late > 0 ? 'danger' : ''}">${esc(t('dash.milestonesLine', int(d.ms_done), int(d.ms_total)))}${d.ms_late > 0 ? esc(t('dash.milestonesLate', int(d.ms_late))) : ''}</div>
    </div>
    <div class="kpi">
      <div class="label">${esc(t('dash.materialCost'))}</div>
      <div class="val">${cur()}${money(d.material_total)}</div>
      <div class="sub">${esc(t('dash.bomRows', int(d.bom_count)))}</div>
    </div>
    <div class="kpi">
      <div class="label">${esc(t('dash.totalCost'))}</div>
      <div class="val">${cur()}${money(totalCost)}</div>
      <div class="sub ${usage > 100 ? 'danger' : usage > 80 ? 'warn' : ''}">${esc(t('dash.budgetUsed', pct(usage)))}</div>
    </div>
  </div>

  <div class="cols">
    <div class="card">
      <div class="card-hd">${esc(t('dash.materialBreakdown'))} <span class="sub">${esc(t('dash.byCategory'))}</span>
        <div class="right"><a class="btn sm ghost" href="#/stats">${esc(t('dash.details'))}</a></div>
      </div>
      <div class="card-bd">
        ${catRows.length ? `<div class="chart">${catRows.map((r, i) => `
          <div class="chart-row">
            <div class="label" title="${esc(r.category)}">${esc(r.category ? valLabel(r.category) : t('pd.emptyCategory'))}</div>
            <div class="track"><i style="width:${(Number(r.amount) || 0) / maxCat * 100}%;background:${palette(i)}"></i></div>
            <div class="val">${cur()}${money(r.amount)}</div>
          </div>`).join('')}</div>` : emptyBox(t('dash.emptyBom'), t('dash.emptyBomHint'))}
      </div>
    </div>

    <div class="card">
      <div class="card-hd">${esc(t('dash.topProjects'))} <span class="sub">${esc(t('dash.byTotalCost'))}</span></div>
      <div class="card-bd">
        ${(d.top_projects || []).length ? (d.top_projects || []).map((p) => `
          <div class="list-item">
            <a href="#/project/${p.id}">${esc(p.name)}</a>
            ${statusBadge(p.status)}
            <span class="t">${cur()}${money(p.total_cost)}</span>
          </div>`).join('') : emptyBox(t('dash.emptyProjects'), t('dash.emptyProjectsHint'))}
      </div>
    </div>
  </div>

  <div class="cols">
    <div class="card">
      <div class="card-hd">${esc(t('dash.openTasks'))} <span class="sub">${esc(t('dash.byStatusPriority'))}</span>
        <div class="right"><a class="btn sm ghost" href="#/tasks">${esc(t('dash.all'))}</a></div>
      </div>
      <div class="card-bd">
        ${open.length ? open.map((x) => {
          const late = x.plan_end && x.plan_end < todayISO() && x.status !== 'Done';
          return `<div class="list-item">
            ${statusBadge(x.status)}
            <span>${esc(x.name)}</span>
            <span class="who">${esc(x.assignee || t('dash.unassigned'))}</span>
            <span class="t" style="${late ? 'color:var(--danger)' : ''}">${late ? esc(t('dash.overduePrefix')) : ''}${esc(x.plan_end || '')}</span>
          </div>`;
        }).join('') : emptyBox(t('dash.emptyOpenTasks'), '')}
      </div>
    </div>

    <div class="card">
      <div class="card-hd">${esc(t('dash.recent'))}</div>
      <div class="card-bd">
        ${(d.recent || []).length ? (d.recent || []).slice(0, 10).map((a) => `
          <div class="list-item">
            <span class="who">${esc(a.username)}</span>
            <span>${esc(tAct(a.action))}</span>
            <span class="who">${esc(a.detail || '')}</span>
            <span class="t">${esc((a.ts || '').slice(5, 16))}</span>
          </div>`).join('') : emptyBox(t('dash.emptyRecent'), '')}
      </div>
    </div>
  </div>`;
}

/* ---------------------------------------------------------- project list */

async function renderProjects() {
  setHead(`<b>${esc(t('proj.title'))}</b>`,
    `<button class="btn primary" data-act="new-project">+ ${esc(t('proj.new'))}</button>`);
  const d = await api('/api/projects?archived=all');
  state.data.projects = d.items || [];
  state.filters = { q: '', status: '' };

  $('#content').innerHTML = `
    <div class="toolbar">
      <div class="search"><input class="input" id="pSearch" placeholder="${esc(t('proj.searchPh'))}"></div>
      <select class="input" id="pStatus">
        <option value="">${esc(t('proj.allStatuses'))}</option>
        ${dictOptions('project_status')}
      </select>
      <label class="hint" style="display:flex;gap:6px;align-items:center;margin:0">
        <input type="checkbox" id="pArchived"> ${esc(t('proj.showArchived'))}
      </label>
      <div class="spacer"></div>
      <span class="hint" id="pCount"></span>
    </div>
    <div class="card"><div class="table-wrap">
      <table class="grid">
        <thead><tr>
          <th>${esc(t('proj.colCode'))}</th><th>${esc(t('proj.colName'))}</th><th>${esc(t('proj.colCustomer'))}</th>
          <th>${esc(t('proj.colOwner'))}</th><th>${esc(t('proj.colStatus'))}</th>
          <th style="width:150px">${esc(t('proj.colProgress'))}</th><th class="num">${esc(t('proj.colBudget'))}</th>
          <th class="num">${esc(t('proj.colMaterial'))}</th>
          <th class="num">${esc(t('proj.colTotal'))}</th><th class="num">${esc(t('proj.colUsage'))}</th>
          <th>${esc(t('proj.colOverdue'))}</th><th></th>
        </tr></thead>
        <tbody id="pBody"></tbody>
      </table>
    </div></div>`;

  const apply = () => {
    const f = state.filters;
    // Pick the Archived status before anything else: it implies the archived rows are wanted
    const archivedView = f.status === 'Archived';
    const showArchived = $('#pArchived').checked || archivedView;
    const rows = (state.data.projects || []).filter((p) => {
      if (!showArchived && p.archived) return false;
      if (f.status) {
        if (archivedView) {
          if (!p.archived) return false;
        } else if (p.status !== f.status) {
          return false;
        }
      }
      if (f.q) {
        const s = (p.name + ' ' + (p.code || '') + ' ' + (p.customer || '') + ' ' + (p.owner || '')).toLowerCase();
        if (!s.includes(f.q.toLowerCase())) return false;
      }
      return true;
    });
    $('#pCount').textContent = t('proj.count', rows.length);
    $('#pBody').innerHTML = rows.length ? rows.map((p) => `
      <tr>
        <td class="muted">${esc(p.code || '')}</td>
        <td><a href="#/project/${p.id}"><b>${esc(p.name)}</b></a>${p.archived ? ' ' + badge(t('proj.archived'), 'muted') : ''}</td>
        <td>${esc(p.customer || '')}</td>
        <td>${esc(p.owner || '')}</td>
        <td>${statusBadge(p.status)}</td>
        <td>${progressBar(p.progress, p.progress >= 100 ? (p.health === 'Completed Late' ? 'warn' : 'ok') : '')}
          <div class="hint" style="margin-top:3px">${healthBadge(p)}</div></td>
        <td class="num money">${money(p.budget)}</td>
        <td class="num money">${money(p.material_cost)}</td>
        <td class="num money"><b>${money(p.total_cost)}</b></td>
        <td class="num"><span class="badge ${p.budget_usage > 100 ? 'danger' : p.budget_usage > 80 ? 'warn' : ''}">${pct(p.budget_usage)}</span></td>
        <td>${p.overdue > 0 ? badge(t('proj.overdueItems', p.overdue), 'danger') : '<span class="muted">—</span>'}</td>
        <td><div class="row-actions">
          <button class="btn sm ghost" data-act="edit-project" data-id="${p.id}">${esc(t('common.edit'))}</button>
          <button class="btn sm ghost" data-act="archive-project" data-id="${p.id}">${esc(p.archived ? t('proj.restore') : t('proj.archive'))}</button>
        </div></td>
      </tr>`).join('') : `<tr><td colspan="12">${emptyBox(t('proj.empty'), t('proj.emptyHint'))}</td></tr>`;
  };

  $('#pSearch').oninput = (e) => { state.filters.q = e.target.value.trim(); apply(); };
  $('#pStatus').onchange = (e) => { state.filters.status = e.target.value; apply(); };
  $('#pArchived').onchange = apply;
  apply();
}

/* ---------------------------------------------------------- project detail */

async function renderProject(id, query) {
  if (!id) { location.hash = '#/projects'; return; }
  const p = await api('/api/projects/' + id);
  state.project = p;
  state.tab = query.get('tab') || 'overview';
  state.filters = { q: '' };

  setHead(`<a href="#/projects">${esc(t('proj.title'))}</a><span class="sep">/</span><b>${esc(p.name)}</b>`,
    `<button class="btn" data-act="edit-project" data-id="${p.id}">${esc(t('pd.editProject'))}</button>
     <button class="btn" data-act="new-milestone" data-id="${p.id}">${esc(t('pd.newMilestone'))}</button>
     <button class="btn primary" data-act="new-task" data-id="${p.id}">${esc(t('pd.newTask'))}</button>
     <button class="btn primary" data-act="new-bom" data-id="${p.id}">${esc(t('pd.newItem'))}</button>`);

  const tabs = [['overview', t('pd.tabOverview')], ['plan', t('pd.tabPlan')],
    ['tasks', t('pd.tabTasks')], ['bom', t('pd.tabBom')]];

  $('#content').innerHTML = `
    <div class="proj-head">
      <h2>${esc(p.name)} ${statusBadge(p.status)} ${p.archived ? badge(t('proj.archived'), 'muted') : ''}
        <span class="badge info">${esc(p.code || t('pd.noCode'))}</span> ${healthBadge(p)}</h2>
      <div class="proj-meta">
        <span>${esc(t('pd.customer'))} <b>${esc(p.customer || '—')}</b></span>
        <span>${esc(t('pd.owner'))} <b>${esc(p.owner || '—')}</b></span>
        <span>${esc(t('pd.planned'))} <b>${esc(p.start_date || '—')} ~ ${esc(p.end_date || '—')}</b></span>
        <span>${esc(t('pd.actual'))} <b>${esc(p.act_start || t('pd.notStarted'))} ~ ${esc(p.act_end || (p.act_start ? t('pd.inProgress') : '—'))}</b></span>
        <span>${esc(t('pd.progress'))} <b>${p.progress}%</b>${esc(t('pd.progressHint', int(p.task_done), int(p.task_count)))}</span>
        <span>${esc(t('pd.milestones'))} <b>${int(p.ms_done)}/${int(p.ms_total)}</b>${p.ms_late > 0 ? ` <span class="badge danger">${esc(t('plan.msOverdue', p.ms_late))}</span>` : ''}</span>
      </div>
      ${p.description ? `<div class="hint" style="margin-top:10px">${esc(p.description)}</div>` : ''}
    </div>

    <div class="tabs">
      ${tabs.map(([k, label]) => `<a href="javascript:void(0)" data-act="tab" data-tab="${k}"
        class="${state.tab === k ? 'active' : ''}">${esc(label)}</a>`).join('')}
    </div>
    <div id="tabBody"></div>`;

  await renderTabBody();
}

async function renderTabBody() {
  const p = state.project;
  if (!p) return;
  if (state.tab === 'tasks') return renderProjectTasks(p);
  if (state.tab === 'plan') return renderProjectPlan(p);
  if (state.tab === 'bom') return renderProjectBom(p);
  return renderProjectOverview(p);
}

function renderProjectOverview(p) {
  const s = p.stats || {};
  const cats = s.by_category || [];
  const maxCat = Math.max(1, ...cats.map((c) => Number(c.amount) || 0));
  const statuses = s.by_purchase_status || [];
  const totalMat = Number(p.material_cost) || 0;
  const total = Number(p.total_cost) || 0;
  const usage = Number(p.budget_usage) || 0;

  $('#tabBody').innerHTML = `
    <div class="kpi-grid">
      <div class="kpi"><div class="label">${esc(t('dash.materialCost'))}</div><div class="val">${cur()}${money(p.material_cost)}</div>
        <div class="sub">${esc(t('dash.bomRows', int(p.bom_count)))}</div></div>
      <div class="kpi"><div class="label">${esc(t('pd.laborCost'))}</div><div class="val">${cur()}${money(p.labor_cost)}</div>
        <div class="sub">${esc(t('pd.laborFormula', money(p.act_hours), money(p.labor_rate)))}</div></div>
      <div class="kpi"><div class="label">${esc(t('dash.totalCost'))}</div><div class="val">${cur()}${money(total)}</div>
        <div class="sub">${esc(t('pd.budget', money(p.budget)))}</div></div>
      <div class="kpi"><div class="label">${esc(t('pd.budgetUsed'))}</div>
        <div class="val">${pct(usage)}</div>
        <div class="sub ${usage > 100 ? 'danger' : usage > 80 ? 'warn' : 'ok'}">${esc(usage > 100 ? t('pd.overBudget') : t('pd.remaining', money(p.budget - total)))}</div></div>
      <div class="kpi"><div class="label">${esc(t('pd.quoteMargin'))}</div><div class="val">${cur()}${money(p.margin)}</div>
        <div class="sub">${esc(t('pd.quote', money(p.quote_price)))}</div></div>
    </div>

    <div class="cols">
      <div class="card">
        <div class="card-hd">${esc(t('pd.breakdown'))}</div>
        <div class="card-bd">
          ${cats.length ? `<div class="chart">${cats.map((c, i) => `
            <div class="chart-row">
              <div class="label">${esc(c.category ? valLabel(c.category) : t('pd.emptyCategory'))}</div>
              <div class="track"><i style="width:${(Number(c.amount) || 0) / maxCat * 100}%;background:${palette(i)}"></i></div>
              <div class="val">${cur()}${money(c.amount)}</div>
            </div>`).join('')}
            <div class="chart-row" style="border-top:1px solid var(--line-2);padding-top:9px">
              <div class="label"><b>${esc(t('common.total'))}</b></div><div></div><div class="val"><b>${cur()}${money(totalMat)}</b></div>
            </div></div>` : emptyBox(t('pd.emptyItems'), t('pd.emptyItemsHint'))}
        </div>
      </div>

      <div class="card">
        <div class="card-hd">${esc(t('pd.purchaseStatus'))}</div>
        <div class="card-bd">
          ${statuses.length ? `<div class="chart">${statuses.map((r, i) => `
            <div class="chart-row">
              <div class="label">${statusBadge(r.status)}</div>
              <div class="track"><i style="width:${(Number(r.amount) || 0) / Math.max(1, totalMat) * 100}%;background:${palette(i + 2)}"></i></div>
              <div class="val">${esc(t('common.items', int(r.cnt)))} · ${cur()}${money(r.amount)}</div>
            </div>`).join('')}</div>` : emptyBox(t('pd.emptyPurchase'), '')}
        </div>
      </div>
    </div>

    <div class="card">
      <div class="card-hd">${esc(t('pd.taskBreakdown'))}</div>
      <div class="card-bd">
        <div class="chart">
          ${(s.task_by_status || []).map((r, i) => `
            <div class="chart-row">
              <div class="label">${statusBadge(r.status)}</div>
              <div class="track"><i style="width:${(r.cnt / Math.max(1, p.task_count)) * 100}%;background:${palette(i)}"></i></div>
              <div class="val">${esc(t('common.items', int(r.cnt)))}</div>
            </div>`).join('') || emptyBox(t('pd.emptyTasks'), t('pd.emptyTasksHint'))}
        </div>
      </div>
    </div>`;
}

async function renderProjectTasks(p) {
  const tasks = await api('/api/tasks?project_id=' + p.id);
  state.data.tasks = tasks;
  const phases = dictList('phase').map((o) => o.v);
  const order = (x) => {
    const i = phases.indexOf(x.phase);
    return i < 0 ? 99 : i;
  };
  const sorted = [...tasks].sort((a, b) => order(a) - order(b) || (a.sort_order || 0) - (b.sort_order || 0));

  const groups = {};
  sorted.forEach((x) => {
    const k = x.phase || 'Ungrouped';
    (groups[k] = groups[k] || []).push(x);
  });

  const est = tasks.reduce((s, x) => s + (Number(x.est_hours) || 0), 0);
  const act = tasks.reduce((s, x) => s + (Number(x.act_hours) || 0), 0);

  $('#tabBody').innerHTML = `
    <div class="card">
      <div class="card-hd">${esc(t('task.list'))} <span class="sub">${esc(t('task.listSub'))}</span>
        <div class="right"><span class="sub">${esc(t('task.hoursSummary', money(est), money(act)))}</span></div>
      </div>
      <div class="table-wrap">
        <table class="grid">
          <thead><tr>
            <th style="width:72px"></th><th>${esc(t('task.colTask'))}</th><th>${esc(t('task.colPhase'))}</th>
            <th>${esc(t('task.colOwner'))}</th><th>${esc(t('task.colStatus'))}</th>
            <th>${esc(t('task.colPriority'))}</th>
            <th>${esc(t('task.colPlanStart'))}</th><th>${esc(t('task.colPlanEnd'))}</th>
            <th class="num">${esc(t('task.colPlanDays'))}</th>
            <th>${esc(t('task.colActStart'))}</th><th>${esc(t('task.colActDone'))}</th>
            <th class="num">${esc(t('task.colActDays'))}</th>
            <th class="num">${esc(t('task.colEst'))}</th><th class="num">${esc(t('task.colAct'))}</th>
            <th style="width:120px">${esc(t('task.colProgress'))}</th><th>${esc(t('task.colNotes'))}</th><th></th>
          </tr></thead>
          <tbody>
          ${Object.keys(groups).length ? Object.entries(groups).map(([phase, list]) => `
            <tr><td colspan="17" style="background:#f8fafc;font-weight:600;color:var(--ink-2)">
              ${esc(valLabel(phase))} <span class="muted" style="font-weight:400">${esc(t('plan.groupItems', list.length))}</span>
            </td></tr>
            ${list.map((x) => {
              const late = x.status !== 'Done' && x.plan_end && x.plan_end < todayISO();
              const days = taskDays(x);
              const ad = actDays(x);
              const cap = hoursCap(x);
              const actH = Number(x.act_hours) || 0;
              const overCap = cap > 0 && actH > cap;
              const ldd = lateDoneDays(x);
              return `<tr>
                <td>${moveBtns(x, true)}</td>
                ${editCell('task', x.id, 'name', x.name, { style: 'min-width:200px;font-weight:500' })}
                ${editCell('task', x.id, 'phase', x.phase, { type: 'select', dict: 'phase' })}
                ${editCell('task', x.id, 'assignee', x.assignee)}
                ${editCell('task', x.id, 'status', x.status, { type: 'select', dict: 'task_status' })}
                ${editCell('task', x.id, 'priority', x.priority, { type: 'select', dict: 'priority' })}
                ${editCell('task', x.id, 'plan_start', x.plan_start, { type: 'date' })}
                ${editCell('task', x.id, 'plan_end', x.plan_end, { type: 'date', style: late ? 'color:var(--danger)' : '' })}
                <td class="num">${days ? esc(t('common.days', days)) : '<span class="muted">—</span>'}</td>
                ${editCell('task', x.id, 'act_start', x.act_start, { type: 'date' })}
                ${editCell('task', x.id, 'done_at', x.done_at ? String(x.done_at).slice(0, 10) : '', { type: 'date' })}
                <td class="num">${cap > 0 ? (overCap
                  ? `<span class="badge warn" title="${esc(t('task.capTip', money(actH), ad || 1, (actH / (ad || 1)).toFixed(1))) + (ad ? '' : esc(t('task.capTipNoStart')))}">${esc(t('common.days', ad || 1))} ⚠</span>`
                  : (ad ? esc(t('common.days', ad)) : `<span class="muted" title="${esc(t('task.oneDayTip'))}">${esc(t('task.oneDay'))}</span>`)) : '<span class="muted">—</span>'}</td>
                ${editCell('task', x.id, 'est_hours', x.est_hours, { type: 'number', num: true })}
                ${editCell('task', x.id, 'act_hours', x.act_hours, { type: 'number', num: true })}
                <td>${progressBar(x.progress, taskProgressKind(x))}${ldd > 0
                  ? `<div class="hint" style="color:var(--warn)">${esc(t('task.lateFinish', ldd))}</div>` : ''}</td>
                ${editCell('task', x.id, 'notes', x.notes)}
                <td><div class="row-actions">
                  <button class="btn sm ghost" data-act="del-task" data-id="${x.id}" data-name="${esc(x.name)}">${esc(t('common.delete'))}</button>
                </div></td>
              </tr>`;
            }).join('')}`).join('') : `<tr><td colspan="17">${emptyBox(t('task.empty'), t('task.emptyHint'))}</td></tr>`}
          </tbody>
        </table>
      </div>
    </div>`;
}

/* ---------------------------------------------------------- plan (Gantt + milestones) */

const GANTT_KIND = { 'Done': 'done', 'In Progress': 'doing', 'Blocked': 'blocked', 'To Do': 'todo' };
const MS_KIND = { 'Achieved': 'done', 'In Progress': 'doing', 'Delayed': 'late', 'Not Started': 'todo', 'Cancelled': 'todo' };

function ganttHtml(d) {
  const range = d.range || {};
  const tasks = d.tasks || [];
  const ms = d.milestones || [];
  const from = dnum(range.from);
  const total = Math.max(1, Number(range.days) || 1);
  if (from == null) return emptyBox(t('plan.noDates'), t('plan.noDatesHint'));
  const today = dnum(range.today);
  const ratio = (offset) => (offset / total) * 100;
  const off = (ms0) => (ms0 - from) / DAY_MS;

  // Top scale: adapts to 7/14/28 days, starting on a Monday or the 1st
  const step = total > 150 ? 28 : total > 70 ? 14 : 7;
  let cursor = from;
  const firstDow = (new Date(cursor).getDay() + 6) % 7;
  if (firstDow) cursor = cursor + (7 - firstDow) * DAY_MS;
  const marks = [];
  while (cursor <= from + (total - 1) * DAY_MS) {
    const o = off(cursor);
    if (o >= 0) {
      const dt = new Date(cursor);
      marks.push(`<div class="gantt-tick" style="left:${ratio(o)}%">
        <span>${String(dt.getMonth() + 1).padStart(2, '0')}-${String(dt.getDate()).padStart(2, '0')}</span></div>`);
    }
    cursor += step * DAY_MS;
  }

  const todayLine = today != null && off(today) >= 0 && off(today) <= total
    ? `<div class="gantt-today" style="left:${ratio(off(today))}%" title="${esc(t('plan.today', range.today))}"></div>` : '';

  // Milestone row
  const msRow = ms.length ? `
    <div class="gantt-row">
      <div class="gantt-name"><span class="badge info">${esc(t('plan.msBadge'))}</span></div>
      <div class="gantt-track" style="height:34px">
        ${ms.map((m) => {
          const x = dnum(m.plan_date);
          if (x == null) return '';
          const kind = MS_KIND[m.status] || 'todo';
          const late = m.status !== 'Achieved' && m.status !== 'Cancelled' && x < today;
          const tip = t('plan.tipMs', m.name, valLabel(m.kind || ''), m.plan_date,
            m.actual_date ? t('plan.actualSuffix', m.actual_date) : '', valLabel(m.status || ''));
          return `<div class="gantt-ms ${late ? 'late' : kind}" style="left:${ratio(off(x))}%"
            title="${esc(tip)}">
            <i></i><span>${esc(m.name)}</span></div>`;
        }).join('')}
      </div>
    </div>` : '';

  // Task rows, grouped by phase
  const phases = dictList('phase').map((o) => o.v);
  const order = (x) => { const i = phases.indexOf(x.phase); return i < 0 ? 99 : i; };
  const sorted = [...tasks].sort((a, b) => order(a) - order(b) || (a.sort_order || 0) - (b.sort_order || 0));
  const groups = {};
  sorted.forEach((x) => {
    const k = x.phase || 'Ungrouped';
    (groups[k] = groups[k] || []).push(x);
  });

  const taskRows = Object.entries(groups).map(([phase, list]) => `
    <div class="gantt-phase">${esc(valLabel(phase))} <span class="muted">${esc(t('plan.groupItems', list.length))}</span></div>
    ${list.map((x) => {
      const a = dnum(x.plan_start), b = dnum(x.plan_end);
      const kind = GANTT_KIND[x.status] || 'todo';
      const late = x.status !== 'Done' && b != null && b < today;
      const ldd = lateDoneDays(x);
      const barKind = ldd > 0 ? 'done-late' : (late ? 'late' : kind);
      let bar = `<span class="gantt-noplan">${esc(t('plan.unscheduled'))}</span>`;
      if (a != null && b != null) {
        const left = ratio(off(a));
        const w = Math.max(0.4, ratio(Math.max(1, off(b) - off(a) + 1)));
        const pr = Math.max(0, Math.min(100, Number(x.progress) || 0));
        const tip = t('plan.tipBar', x.name, x.plan_start, x.plan_end, valLabel(x.status), pr,
          x.act_start ? t('plan.actualStartSuffix', x.act_start) : '',
          x.done_at ? t('plan.actualFinishSuffix', String(x.done_at).slice(0, 10)) : '',
          ldd > 0 ? t('plan.lateSuffix', ldd) : '');
        bar = `<div class="gantt-bar ${barKind}" style="left:${left}%;width:${w}%"
          title="${esc(tip)}">
          <i style="width:${pr}%"></i><b>${pr}%</b></div>`;
      }
      return `<div class="gantt-row">
        <div class="gantt-name" title="${esc(x.name)}">
          <a href="javascript:void(0)" data-act="tab" data-tab="tasks">${esc(x.name)}</a>
          <div class="hint">${esc(x.assignee || t('dash.unassigned'))}${taskDays(x) ? ' · ' + esc(t('common.days', taskDays(x))) : ''}</div>
        </div>
        <div class="gantt-track">${bar}</div>
      </div>`;
    }).join('')}`).join('');

  return `<div class="gantt">
    <div class="gantt-row gantt-axis">
      <div class="gantt-name"><span class="hint">${esc(t('plan.range', range.from, range.to, total))}</span></div>
      <div class="gantt-track">${marks.join('')}${todayLine}</div>
    </div>
    ${msRow}
    ${taskRows || `<div class="gantt-row"><div class="gantt-name"></div>
      <div class="gantt-track">${emptyBox(t('task.empty'), t('task.emptyHint'))}</div></div>`}
  </div>`;
}

async function renderProjectPlan(p) {
  const d = await api('/api/projects/' + p.id + '/plan');
  state.data.plan = d;
  const ms = d.milestones || [];
  const sum = d.milestone_summary || {};
  const today = todayMs();

  const overDone = p.health === 'Completed Late';
  const gap = Number(p.schedule_gap) || 0;

  $('#tabBody').innerHTML = `
    <div class="kpi-grid">
      <div class="kpi"><div class="label">${esc(t('plan.progress'))}</div>
        <div class="val ${overDone ? 'warn' : ''}">${int(p.progress)}<small>%</small></div>
        ${overDone
          ? `<div class="sub warn">${esc(t('plan.allDoneLate', int(p.delay_days)))}</div>`
          : `<div class="sub ${gap >= 5 ? 'ok' : gap <= -20 ? 'danger' : gap <= -8 ? 'warn' : ''}">
          ${esc(t('plan.timeUsed', int(p.time_used_pct), gap >= 0 ? t('plan.ahead') : t('plan.behind'), Math.abs(gap)))}</div>`}</div>
      <div class="kpi"><div class="label">${esc(t('plan.plannedDuration'))}</div>
        <div class="val">${int(p.plan_days)}<small>${esc(t('common.day'))}</small></div>
        <div class="sub">${esc(t('plan.usedDays', int(p.used_days)))}</div></div>
      <div class="kpi"><div class="label">${esc(t('plan.remainingDelay'))}</div>
        <div class="val">${p.remain_days >= 0 ? int(p.remain_days) : '—'}<small>${p.remain_days >= 0 ? esc(t('common.day')) : ''}</small></div>
        <div class="sub ${p.delay_days > 0 ? 'danger' : 'ok'}">
          ${esc(p.delay_days > 0 ? t('plan.daysOverdue', int(p.delay_days)) : t('plan.notOverdue'))}</div></div>
      <div class="kpi"><div class="label">${esc(t('plan.milestones'))}</div>
        <div class="val">${int(sum.done || 0)}/${int(sum.total || 0)}</div>
        <div class="sub ${(sum.late || 0) > 0 ? 'danger' : 'ok'}">
          ${esc((sum.late || 0) > 0 ? t('plan.msOverdue', int(sum.late)) : t('plan.msOnSchedule'))}</div></div>
      <div class="kpi"><div class="label">${esc(t('plan.taskCompletion'))}</div>
        <div class="val">${int(p.task_done)}/${int(p.task_count)}</div>
        <div class="sub">${esc(t('plan.byCount', int(p.progress_by_count), int(p.progress)))}</div></div>
    </div>

    <div class="card">
      <div class="card-hd">${esc(t('plan.timeline'))}
        <span class="sub">${esc(t('plan.timelineSub'))}</span>
        <div class="right">
          <button class="btn sm" data-act="new-task" data-id="${p.id}">${esc(t('pd.newTask'))}</button>
          <button class="btn sm primary" data-act="new-milestone" data-id="${p.id}">${esc(t('pd.newMilestone'))}</button>
        </div>
      </div>
      <div class="card-bd flush">${ganttHtml(d)}</div>
    </div>

    <div class="card">
      <div class="card-hd">${esc(t('plan.milestones'))} <span class="sub">${esc(t('plan.msListSub'))}</span>
        <div class="right"><span class="hint">${esc(t('plan.achieved', int(sum.rate || 0)))}</span></div>
      </div>
      <div class="table-wrap">
        <table class="grid">
          <thead><tr>
            <th>${esc(t('plan.colMilestone'))}</th><th>${esc(t('plan.colType'))}</th>
            <th>${esc(t('plan.colPlanDate'))}</th><th>${esc(t('plan.colActualDate'))}</th>
            <th>${esc(t('plan.colDeviation'))}</th>
            <th>${esc(t('task.colStatus'))}</th><th>${esc(t('task.colOwner'))}</th>
            <th>${esc(t('task.colNotes'))}</th><th></th>
          </tr></thead>
          <tbody>
          ${ms.length ? ms.map((m) => {
            const plan = dnum(m.plan_date), act = dnum(m.actual_date);
            let dev = '<span class="muted">—</span>';
            if (plan != null && act != null && m.status !== 'Cancelled') {
              // Actual date known: deviation = actual - plan (a fact that already happened)
              const dd = ddiff(plan, act);
              dev = dd > 0 ? `<span style="color:var(--danger)">${esc(t('plan.devLate', dd))}</span>`
                : dd < 0 ? `<span style="color:var(--ok)">${esc(t('plan.devEarly', -dd))}</span>` : `<span class="muted">${esc(t('plan.devOnTime'))}</span>`;
            } else if (m.status !== 'Achieved' && m.status !== 'Cancelled' && plan != null && plan < today) {
              dev = `<span style="color:var(--danger)">${esc(t('plan.devOverdue', ddiff(plan, today)))}</span>`;
            }
            return `<tr>
              ${editCell('milestone', m.id, 'name', m.name, { style: 'min-width:180px;font-weight:500' })}
              ${editCell('milestone', m.id, 'kind', m.kind, { type: 'select', dict: 'milestone_kind' })}
              ${editCell('milestone', m.id, 'plan_date', m.plan_date, { type: 'date' })}
              ${editCell('milestone', m.id, 'actual_date', m.actual_date, { type: 'date' })}
              <td>${dev}</td>
              ${editCell('milestone', m.id, 'status', m.status, { type: 'select', dict: 'milestone_status' })}
              ${editCell('milestone', m.id, 'owner', m.owner)}
              ${editCell('milestone', m.id, 'notes', m.notes)}
              <td><div class="row-actions">
                <button class="btn sm ghost" data-act="edit-milestone" data-id="${m.id}">${esc(t('common.edit'))}</button>
                ${m.status !== 'Achieved' ? `<button class="btn sm ghost" data-act="ms-done" data-id="${m.id}">${esc(t('plan.achieve'))}</button>` : ''}
                <button class="btn sm ghost" data-act="del-milestone" data-id="${m.id}" data-name="${esc(m.name)}">${esc(t('common.delete'))}</button>
              </div></td>
            </tr>`;
          }).join('') : `<tr><td colspan="9">${emptyBox(t('plan.emptyMs'), t('plan.emptyMsHint'))}</td></tr>`}
          </tbody>
        </table>
      </div>
    </div>`;
}

async function renderProjectBom(p) {
  const d = await api('/api/bom?project_id=' + p.id);
  state.data.bom = d.items || [];
  state.filters = { q: '', category: '', status: '' };

  $('#tabBody').innerHTML = `
    <div class="toolbar">
      <div class="search"><input class="input" id="bSearch" placeholder="${esc(t('bom.searchPhFull'))}"></div>
      <select class="input" id="bCategory"><option value="">${esc(t('bom.allCategories'))}</option>
        ${dictOptions('bom_category')}</select>
      <select class="input" id="bStatus"><option value="">${esc(t('bom.allStatuses'))}</option>
        ${dictOptions('purchase_status')}</select>
      <div class="spacer"></div>
      <span class="hint" id="bSelected"></span>
      <select class="input" id="bBulk"><option value="">${esc(t('bom.bulk'))}</option>
        ${dictOptions('purchase_status')}</select>
      <button class="btn" data-act="import-bom" data-id="${p.id}">${esc(t('bom.import'))}</button>
      <a class="btn" href="/api/bom/template">${esc(t('bom.template'))}</a>
      <a class="btn" href="/api/bom/export?project_id=${p.id}">${esc(t('bom.export'))}</a>
      <button class="btn primary" data-act="new-bom" data-id="${p.id}">${esc(t('bom.new'))}</button>
    </div>

    <div class="card"><div class="table-wrap">
      <table class="grid">
        <thead><tr>
          <th style="width:28px"><input type="checkbox" id="bAll"></th>
          <th>${esc(t('bom.colCode'))}</th><th>${esc(t('bom.colName'))}</th><th>${esc(t('bom.colSpec'))}</th>
          <th>${esc(t('bom.colCategory'))}</th><th>${esc(t('bom.colBrand'))}</th>
          <th class="num">${esc(t('bom.colQty'))}</th><th>${esc(t('bom.colUnit'))}</th>
          <th class="num">${esc(t('bom.colUnitPrice'))}</th><th class="num">${esc(t('bom.colSubtotal'))}</th>
          <th>${esc(t('bom.colSupplier'))}</th><th>${esc(t('bom.colStatus'))}</th>
          <th class="num">${esc(t('bom.colLead'))}</th><th>${esc(t('bom.colNotes'))}</th><th></th>
        </tr></thead>
        <tbody id="bBody"></tbody>
        <tfoot id="bFoot"></tfoot>
      </table>
    </div></div>`;

  const apply = () => {
    const f = state.filters;
    const rows = (state.data.bom || []).filter((it) => {
      if (f.category && it.category !== f.category) return false;
      if (f.status && it.purchase_status !== f.status) return false;
      if (f.q) {
        const s = [it.name, it.code, it.spec, it.supplier, it.notes].join(' ').toLowerCase();
        if (!s.includes(f.q.toLowerCase())) return false;
      }
      return true;
    });
    const total = rows.reduce((s, it) => s + (Number(it.amount) || 0), 0);

    $('#bBody').innerHTML = rows.length ? rows.map((it) => `
      <tr>
        <td><input type="checkbox" class="bPick" value="${it.id}"></td>
        ${editCell('bom', it.id, 'code', it.code)}
        ${editCell('bom', it.id, 'name', it.name, { style: 'min-width:150px;font-weight:500' })}
        ${editCell('bom', it.id, 'spec', it.spec, { style: 'min-width:150px' })}
        ${editCell('bom', it.id, 'category', it.category, { type: 'select', dict: 'bom_category' })}
        ${editCell('bom', it.id, 'brand', it.brand)}
        ${editCell('bom', it.id, 'qty', it.qty, { type: 'number', num: true })}
        ${editCell('bom', it.id, 'unit', it.unit, { type: 'select', dict: 'unit' })}
        ${editCell('bom', it.id, 'unit_price', it.unit_price, { type: 'number', num: true, money: true })}
        <td class="num money"><b>${money(it.amount)}</b></td>
        ${editCell('bom', it.id, 'supplier', it.supplier)}
        ${editCell('bom', it.id, 'purchase_status', it.purchase_status, { type: 'select', dict: 'purchase_status' })}
        ${editCell('bom', it.id, 'lead_days', it.lead_days, { type: 'number', num: true })}
        ${editCell('bom', it.id, 'notes', it.notes)}
        <td><div class="row-actions">
          <button class="btn sm ghost" data-act="del-bom" data-id="${it.id}" data-name="${esc(it.name)}">${esc(t('common.delete'))}</button>
        </div></td>
      </tr>`).join('') : `<tr><td colspan="15">${emptyBox(t('bom.empty'), t('bom.emptyHint'))}</td></tr>`;

    $('#bFoot').innerHTML = `<tr>
      <td colspan="9">${esc(t('bom.totalFiltered', rows.length))}</td>
      <td class="num money"><b>${cur()}${money(total)}</b></td>
      <td colspan="5"></td></tr>`;

    const picks = $$('.bPick').filter((c) => c.checked).length;
    $('#bSelected').textContent = picks ? t('bom.selected', picks) : '';
  };

  $('#bSearch').oninput = (e) => { state.filters.q = e.target.value.trim(); apply(); };
  $('#bCategory').onchange = (e) => { state.filters.category = e.target.value; apply(); };
  $('#bStatus').onchange = (e) => { state.filters.status = e.target.value; apply(); };
  $('#bAll').onchange = (e) => {
    $$('.bPick').forEach((c) => { c.checked = e.target.checked; });
    apply();
  };
  $('#bBulk').onchange = async (e) => {
    const v = e.target.value;
    if (!v) return;
    const ids = $$('.bPick').filter((c) => c.checked).map((c) => Number(c.value));
    if (!ids.length) { toast(t('common.selectRowsFirst'), 'err'); e.target.value = ''; return; }
    try {
      await api('/api/bom/bulk', { method: 'POST', body: { ids, purchase_status: v } });
      toast(t('bom.rowsUpdated', ids.length), 'ok');
      await reload();
    } catch (err) { toast(err.message, 'err'); }
  };
  document.getElementById('tabBody').addEventListener('change', (e) => {
    if (e.target.classList.contains('bPick')) apply();
  });
  apply();
}

/* ---------------------------------------------------------- global tasks / BOM */

async function renderTasksAll() {
  setHead(`<b>${esc(t('task.title'))}</b>`, '');
  // Keep the archived switch across a re-render caused by a reorder or an inline edit
  state.filters = { q: '', status: '', incArch: !!state.tasksIncArch };
  state.data.tasks = await api('/api/tasks?include_archived=' + (state.filters.incArch ? 1 : 0));
  const projects = {};
  const d = await api('/api/projects?archived=all');
  (d.items || []).forEach((p) => { projects[p.id] = p; });

  $('#content').innerHTML = `
    <div class="toolbar">
      <div class="search"><input class="input" id="tSearch" placeholder="${esc(t('task.searchPh'))}"></div>
      <select class="input" id="tStatus"><option value="">${esc(t('task.allStatuses'))}</option>
        ${dictOptions('task_status')}</select>
      <label class="hint" style="display:flex;gap:6px;align-items:center;margin:0">
        <input type="checkbox" id="tArch"${state.filters.incArch ? ' checked' : ''}> ${esc(t('task.includeArchived'))}</label>
      <div class="spacer"></div><span class="hint" id="tCount"></span>
    </div>
    <div class="card"><div class="table-wrap">
      <table class="grid">
        <thead><tr><th style="width:72px"></th><th>${esc(t('task.colTask'))}</th><th>${esc(t('task.colProject'))}</th>
          <th>${esc(t('task.colPhase'))}</th><th>${esc(t('task.colOwner'))}</th><th>${esc(t('task.colStatus'))}</th>
          <th>${esc(t('task.colPriority'))}</th><th>${esc(t('task.colPlanStart'))}</th><th>${esc(t('task.colPlanEnd'))}</th>
          <th class="num">${esc(t('task.colPlanDays'))}</th><th>${esc(t('task.colActStart'))}</th>
          <th>${esc(t('task.colActDone'))}</th><th class="num">${esc(t('task.colActDays'))}</th>
          <th class="num">${esc(t('task.colEst'))}</th><th class="num">${esc(t('task.colAct'))}</th>
          <th style="width:120px">${esc(t('task.colProgress'))}</th><th></th></tr></thead>
        <tbody id="tBody"></tbody>
      </table>
    </div></div>`;

  const load = async () => {
    state.data.tasks = await api('/api/tasks?include_archived=' + (state.filters.incArch ? 1 : 0));
  };

  const apply = () => {
    const f = state.filters;
    const rows = (state.data.tasks || []).filter((x) => {
      if (f.status && x.status !== f.status) return false;
      if (f.q) {
        const s = [x.name, x.assignee, x.phase, x.notes].join(' ').toLowerCase();
        if (!s.includes(f.q.toLowerCase())) return false;
      }
      return true;
    });
    $('#tCount').textContent = t('task.count', rows.length);
    // Same project stays on adjacent rows: rows arrive ordered by project id + manual sort_order
    const groups = [];
    rows.forEach((x) => {
      const last = groups[groups.length - 1];
      if (last && last.pid === x.project_id) last.items.push(x);
      else groups.push({ pid: x.project_id, items: [x] });
    });
    $('#tBody').innerHTML = groups.length ? groups.map((g) => {
      const p = projects[g.pid];
      const head = `<tr><td colspan="17" style="background:#f8fafc;font-weight:600;color:var(--ink-2)">
          ${p ? `<a href="#/project/${p.id}?tab=tasks">${esc(p.name)}</a> ${statusBadge(p.status)}` : `<span class="muted">—</span>`}
          <span class="muted" style="font-weight:400">${esc(t('task.count', g.items.length))}</span>
        </td></tr>`;
      return head + g.items.map((x) => {
        const late = x.status !== 'Done' && x.plan_end && x.plan_end < todayISO();
        const days = taskDays(x);
        const ad = actDays(x);
        const ldd = lateDoneDays(x);
        const doing = x.status === 'In Progress' && !x.act_start;
        return `<tr>
          <td>${moveBtns(x, false)}</td>
          <td><b>${esc(x.name)}</b></td>
          <td>${p ? `<a href="#/project/${p.id}?tab=tasks">${esc(p.name)}</a>` : '<span class="muted">—</span>'}</td>
          ${editCell('task', x.id, 'phase', x.phase, { type: 'select', dict: 'phase' })}
          ${editCell('task', x.id, 'assignee', x.assignee)}
          <td>${statusBadge(x.status)}</td>
          <td>${statusBadge(x.priority)}</td>
          <td>${esc(x.plan_start || '—')}</td>
          <td style="${late ? 'color:var(--danger)' : ''}">${esc(x.plan_end || '—')}</td>
          <td class="num">${days ? esc(t('common.days', days)) : '<span class="muted">—</span>'}</td>
          <td style="${doing ? 'color:var(--warn)' : ''}">${esc(x.act_start || (doing ? t('common.missing') : '—'))}</td>
          <td>${x.done_at ? esc(String(x.done_at).slice(0, 10)) : '<span class="muted">—</span>'}</td>
          <td class="num">${ad ? esc(t('common.days', ad)) : (x.done_at ? `<span class="muted" title="${esc(t('task.oneDayTip'))}">${esc(t('task.oneDay'))}</span>` : '<span class="muted">—</span>')}</td>
          <td class="num">${money(x.est_hours)}</td>
          <td class="num">${money(x.act_hours)}</td>
          <td>${progressBar(x.progress, taskProgressKind(x))}${ldd > 0
            ? `<div class="hint" style="color:var(--warn)">${esc(t('task.lateFinish', ldd))}</div>` : ''}</td>
          <td><div class="row-actions">
            <button class="btn sm ghost" data-act="quick-status" data-id="${x.id}"
              data-status="${x.status === 'Done' ? 'In Progress' : 'Done'}">${esc(x.status === 'Done' ? t('task.reopen') : t('task.complete'))}</button>
          </div></td>
        </tr>`;
      }).join('');
    }).join('') : `<tr><td colspan="17">${emptyBox(t('task.emptyFiltered'), '')}</td></tr>`;
  };
  $('#tSearch').oninput = (e) => { state.filters.q = e.target.value.trim(); apply(); };
  $('#tStatus').onchange = (e) => { state.filters.status = e.target.value; apply(); };
  $('#tArch').onchange = async (e) => {
    state.filters.incArch = e.target.checked;
    state.tasksIncArch = state.filters.incArch;
    await load();
    apply();
  };
  apply();
}

async function renderBomAll() {
  setHead(`<b>${esc(t('bom.allTitle'))}</b>`,
    `<a class="btn" href="/api/bom/export">${esc(t('bom.exportAll'))}</a>`);
  const wantArch = state.bomIncArch ? 1 : 0;
  const [d, pd] = await Promise.all([
    api('/api/bom?include_archived=' + wantArch), api('/api/projects?archived=all')]);
  state.data.bomAll = d.items || [];
  const projects = {};
  (pd.items || []).forEach((p) => { projects[p.id] = p; });
  state.filters = { q: '', category: '', status: '', incArch: !!state.bomIncArch };

  $('#content').innerHTML = `
    <div class="toolbar">
      <div class="search"><input class="input" id="aSearch" placeholder="${esc(t('bom.searchPh'))}"></div>
      <select class="input" id="aCategory"><option value="">${esc(t('bom.allCategories'))}</option>
        ${dictOptions('bom_category')}</select>
      <select class="input" id="aStatus"><option value="">${esc(t('bom.allStatuses'))}</option>
        ${dictOptions('purchase_status')}</select>
      <label class="hint" style="display:flex;gap:6px;align-items:center;margin:0">
        <input type="checkbox" id="aArch"${state.filters.incArch ? ' checked' : ''}> ${esc(t('bom.includeArchived'))}</label>
      <div class="spacer"></div><span class="hint" id="aCount"></span>
    </div>
    <div class="card"><div class="table-wrap">
      <table class="grid">
        <thead><tr><th>${esc(t('bom.colProject'))}</th><th>${esc(t('bom.colCode'))}</th>
          <th>${esc(t('bom.colName'))}</th><th>${esc(t('bom.colSpec'))}</th><th>${esc(t('bom.colCategory'))}</th>
          <th class="num">${esc(t('bom.colQty'))}</th><th>${esc(t('bom.colUnit'))}</th>
          <th class="num">${esc(t('bom.colUnitPrice'))}</th><th class="num">${esc(t('bom.colSubtotal'))}</th>
          <th>${esc(t('bom.colSupplier'))}</th><th>${esc(t('bom.colStatus'))}</th></tr></thead>
        <tbody id="aBody"></tbody>
        <tfoot id="aFoot"></tfoot>
      </table>
    </div></div>`;

  const apply = () => {
    const f = state.filters;
    const rows = (state.data.bomAll || []).filter((it) => {
      if (f.category && it.category !== f.category) return false;
      if (f.status && it.purchase_status !== f.status) return false;
      if (f.q) {
        const s = [it.name, it.code, it.spec, it.supplier].join(' ').toLowerCase();
        if (!s.includes(f.q.toLowerCase())) return false;
      }
      return true;
    });
    const total = rows.reduce((s, it) => s + (Number(it.amount) || 0), 0);
    $('#aCount').textContent = t('bom.count', rows.length);
    $('#aBody').innerHTML = rows.length ? rows.map((it) => {
      const p = projects[it.project_id];
      return `<tr>
        <td>${p ? `<a href="#/project/${p.id}?tab=bom">${esc(p.name)}</a>` : '<span class="muted">—</span>'}</td>
        <td class="muted">${esc(it.code || '')}</td>
        <td><b>${esc(it.name)}</b></td>
        <td>${esc(it.spec || '')}</td>
        <td>${esc(valLabel(it.category || ''))}</td>
        <td class="num">${money(it.qty)}</td>
        <td>${esc(valLabel(it.unit || ''))}</td>
        <td class="num">${money(it.unit_price)}</td>
        <td class="num money"><b>${money(it.amount)}</b></td>
        <td>${esc(it.supplier || '')}</td>
        <td>${statusBadge(it.purchase_status)}</td>
      </tr>`;
    }).join('') : `<tr><td colspan="11">${emptyBox(t('bom.emptyFiltered'), '')}</td></tr>`;
    $('#aFoot').innerHTML = `<tr><td colspan="8">${esc(t('bom.totalRows', rows.length))}</td>
      <td class="num money"><b>${cur()}${money(total)}</b></td><td colspan="2"></td></tr>`;
  };
  $('#aSearch').oninput = (e) => { state.filters.q = e.target.value.trim(); apply(); };
  $('#aCategory').onchange = (e) => { state.filters.category = e.target.value; apply(); };
  $('#aStatus').onchange = (e) => { state.filters.status = e.target.value; apply(); };
  $('#aArch').onchange = async (e) => {
    state.filters.incArch = e.target.checked;
    state.bomIncArch = state.filters.incArch;
    const nd = await api('/api/bom?include_archived=' + (state.filters.incArch ? 1 : 0));
    state.data.bomAll = nd.items || [];
    apply();
  };
  apply();
}

/* ---------------------------------------------------------- cost analysis */

async function renderStats() {
  const group = (state.route.query.get('g')) || 'category';
  setHead(`<b>${esc(t('stats.title'))}</b>`, '');
  const d = await api('/api/stats/cost?group=' + encodeURIComponent(group));
  const max = Math.max(1, ...(d.items || []).map((r) => Number(r.amount) || 0));
  const names = {
    category: t('stats.byCategory'), supplier: t('stats.bySupplier'),
    project: t('stats.byProject'), status: t('stats.byStatus')
  };

  $('#content').innerHTML = `
    <div class="tabs">
      ${Object.entries(names).map(([k, v]) =>
    `<a href="#/stats?g=${k}" class="${group === k ? 'active' : ''}">${esc(v)}</a>`).join('')}
    </div>
    <div class="card">
      <div class="card-hd">${esc(t('stats.breakdown'))} <span class="sub">${esc(t('stats.summary', names[group], money(d.total)))}</span></div>
      <div class="card-bd">
        ${(d.items || []).length ? `<div class="chart">${d.items.map((r, i) => `
          <div class="chart-row">
            <div class="label" title="${esc(r.name)}">${esc(valLabel(r.name))}</div>
            <div class="track"><i style="width:${(Number(r.amount) || 0) / max * 100}%;background:${palette(i)}"></i></div>
            <div class="val">${cur()}${money(r.amount)}</div>
          </div>`).join('')}</div>` : emptyBox(t('stats.empty'), t('stats.emptyHint'))}
      </div>
    </div>

    <div class="card">
      <div class="table-wrap">
        <table class="grid">
          <thead><tr><th>${esc(t('stats.colName'))}</th><th class="num" style="width:120px">${esc(t('stats.colItems'))}</th>
            <th class="num" style="width:160px">${esc(t('stats.colAmount'))}</th><th class="num" style="width:110px">${esc(t('stats.colShare'))}</th></tr></thead>
          <tbody>
            ${(d.items || []).map((r) => `
              <tr><td>${esc(valLabel(r.name))}</td><td class="num">${int(r.cnt)}</td>
              <td class="num money">${cur()}${money(r.amount)}</td>
              <td class="num">${d.total ? pct((Number(r.amount) || 0) / d.total * 100) : '0.0%'}</td></tr>`).join('')}
          </tbody>
          <tfoot><tr><td>${esc(t('common.total'))}</td><td class="num">${int((d.items || []).reduce((s, r) => s + (Number(r.cnt) || 0), 0))}</td>
            <td class="num money">${cur()}${money(d.total)}</td><td class="num">100.0%</td></tr></tfoot>
        </table>
      </div>
    </div>`;
}

/* ---------------------------------------------------------- settings */

async function renderSettings() {
  setHead(`<b>${esc(t('set.title'))}</b>`, '');
  const s = await api('/api/settings');
  const isAdmin = state.me.role === 'admin';
  const users = isAdmin ? await api('/api/users') : [];
  const dicts = state.dict;
  try {
    state.update = await api('/api/update/status');
  } catch (e) {
    state.update = null;
  }
  renderUpdateSlot();

  $('#content').innerHTML = `
    <div class="cols">
      <div class="card">
        <div class="card-hd">${esc(t('set.account'))}</div>
        <div class="card-bd">
          <div class="list-item"><span>${esc(t('set.signedInAs'))}</span><b style="margin-left:auto">${esc(state.me.display_name)} (${esc(state.me.username)})</b></div>
          <div class="list-item"><span>${esc(t('set.role'))}</span>${badge(t('role.' + state.me.role), 'info')}</div>
          <div style="margin-top:12px">
            <button class="btn" data-act="change-password">${esc(t('auth.changePassword'))}</button>
          </div>
        </div>
      </div>

      <div class="card">
        <div class="card-hd">${esc(t('set.runtime'))}</div>
        <div class="card-bd">
          <div class="list-item"><span>${esc(t('set.version'))}</span><b style="margin-left:auto">v${esc(s.app_version)}</b></div>
          <div class="list-item"><span>${esc(t('set.database'))}</span><b style="margin-left:auto">${esc(s.backend)}</b></div>
          ${isAdmin ? `<div class="list-item"><span>${esc(t('set.dataLocation'))}</span><span class="who" style="margin-left:auto;word-break:break-all;text-align:right">${esc(s.db_path)}</span></div>` : ''}
          ${isAdmin ? `<div style="margin-top:12px">
            <button class="btn" data-act="backup">${esc(t('set.backup'))}</button>
          </div>` : ''}
        </div>
      </div>
    </div>

    ${isAdmin ? `
    <div class="card">
      <div class="card-hd">${esc(t('set.users'))}
        <div class="right"><button class="btn primary sm" data-act="new-user">${esc(t('set.addUser'))}</button></div>
      </div>
      <div class="table-wrap">
        <table class="grid">
          <thead><tr><th>${esc(t('set.colUsername'))}</th><th>${esc(t('set.colDisplayName'))}</th>
            <th>${esc(t('set.colRole'))}</th><th>${esc(t('set.colStatus'))}</th>
            <th>${esc(t('set.colLastLogin'))}</th><th></th></tr></thead>
          <tbody>
            ${users.map((u) => `<tr>
              <td><b>${esc(u.username)}</b></td>
              <td>${esc(u.display_name || '')}</td>
              <td>${badge(t('role.' + u.role), u.role === 'admin' ? 'info' : '')}</td>
              <td>${u.must_change ? badge(t('set.pwdPending'), 'warn') : badge(t('set.active'), 'ok')}</td>
              <td class="muted">${esc(u.last_login || '—')}</td>
              <td><div class="row-actions">
                <button class="btn sm ghost" data-act="edit-user" data-id="${u.id}"
                  data-name="${esc(u.display_name || '')}" data-role="${esc(u.role)}">${esc(t('common.edit'))}</button>
                ${u.username === 'admin' ? '' : `<button class="btn sm ghost" data-act="del-user"
                  data-id="${u.id}" data-name="${esc(u.username)}">${esc(t('common.delete'))}</button>`}
              </div></td>
            </tr>`).join('')}
          </tbody>
        </table>
      </div>
    </div>` : ''}

    <div class="card">
      <div class="card-hd">${esc(t('set.dicts'))} <span class="sub">${esc(t('set.dictsSub'))}</span></div>
      <div class="card-bd">
        ${Object.entries(dicts).map(([kind, list]) => `
          <div style="margin-bottom:14px">
            <div class="hint" style="margin-bottom:6px">${esc(kindLabel(kind))}
              <span style="color:var(--ink-3)">(${esc(kind)})</span></div>
            <div style="display:flex;gap:6px;flex-wrap:wrap;align-items:center">
              ${dictList(kind).map((o) => `<span class="badge info">${esc(valLabel(o.v))}
                ${isAdmin ? `<a href="javascript:void(0)" data-act="del-dict" data-kind="${esc(kind)}"
                  data-value="${esc(o.v)}" style="color:inherit;opacity:.55;margin-left:4px">×</a>` : ''}</span>`).join('')}
              ${isAdmin ? `<input class="input w-md" placeholder="${esc(t('set.addOptionPh'))}" data-dict-add="${esc(kind)}">` : ''}
            </div>
          </div>`).join('')}
      </div>
    </div>

    ${isAdmin ? `
    <div class="card">
      <div class="card-hd">${esc(t('set.access'))}</div>
      <div class="card-bd">
        <label style="display:flex;align-items:center;gap:8px">
          <input type="checkbox" id="authOff" ${s.auth_disabled ? 'checked' : ''}>
          ${esc(t('set.disableAuth'))}
        </label>
        <div class="hint">${esc(t('set.disableAuthHint'))}</div>
        <div style="margin-top:12px">
          <label class="hint">${esc(t('set.systemName'))}</label>
          <input class="input w-lg" id="domainTitle" value="${esc(s.domain_title)}">
          <button class="btn sm" data-act="save-settings" style="margin-left:8px">${esc(t('common.save'))}</button>
        </div>
      </div>
    </div>` : ''}

    ${updateCardHtml(isAdmin)}`;

  $$('input[data-dict-add]').forEach((inp) => {
    inp.onkeydown = async (e) => {
      if (e.key !== 'Enter') return;
      const value = inp.value.trim();
      if (!value) return;
      try {
        await api('/api/dict', {
          method: 'POST',
          body: { kind: inp.dataset.dictAdd, value, label_zh: isZh() ? value : '' }
        });
        state.dict = await api('/api/dict');
        rebuildDictIndex();
        toast(t('common.added'), 'ok');
        await reload();
      } catch (err) { toast(err.message, 'err'); }
    };
  });
}

/* ---------- settings · system update card ---------- */

function updateResultHtml(u) {
  const lr = u.last_result;
  if (!lr || !lr.applied) return '';
  const color = lr.ok ? 'var(--ok, #15803d)' : 'var(--danger)';
  return `<div class="list-item" style="border-top:1px solid var(--line);margin-top:12px;padding-top:8px">
      <span>${esc(t('upd.lastResult'))}</span>
      <b style="margin-left:auto;color:${color}">${esc(lr.ok ? t('upd.done', lr.version) : t('upd.failed'))}</b>
    </div>
    <div class="hint">${esc((lr.at || '') + ' · ' + (lr.message || ''))}</div>`;
}

function updateCardHtml(isAdmin) {
  const u = state.update;
  const head = `<div class="card-hd">${esc(t('upd.card'))}</div>`;

  if (!u) {
    return `<div class="card">${head}<div class="card-bd">
      <div class="hint">${esc(t('upd.checkFailed'))}</div></div></div>`;
  }

  const r = u.latest;
  const avail = !!u.update_available && !!r;
  const blocker = r ? updateBlocker(u, r) : '';
  const statusLine = avail
    ? `<div class="upd-line">
         <b style="color:var(--warn)">${esc(t('upd.available', 'v' + r.version))}</b>
         ${isAdmin ? `<button class="btn primary sm" data-act="update-open">${esc(t('upd.start'))}</button>` : ''}
       </div>
       <div class="hint">${esc(t(blocker || 'upd.startHint'))}</div>
       ${r.notes ? `<div class="upd-notes">${esc(r.notes)}</div>` : ''}`
    : `<div class="hint" style="margin-top:10px">
         ${esc(u.error ? t('upd.checkFailed') : (u.checked_at ? t('upd.upToDate') : t('upd.pending')))}</div>`;

  return `<div class="card">${head}
    <div class="card-bd">
      <div class="list-item"><span>${esc(t('upd.current'))}</span>
        <b style="margin-left:auto">v${esc(u.current)}</b></div>
      ${r ? `<div class="list-item"><span>${esc(t('upd.latest'))}</span>
        <b style="margin-left:auto">v${esc(r.version)}</b></div>` : ''}
      <div class="list-item"><span>${esc(t('upd.checkedAt'))}</span>
        <span class="who" style="margin-left:auto">${esc(fmtWhen(u.checked_at))}</span></div>
      ${statusLine}
      ${updateResultHtml(u)}
    </div>
  </div>`;
}
