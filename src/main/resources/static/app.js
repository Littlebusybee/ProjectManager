'use strict';

/* ============================================================
   PrjMngBOM · application shell
   Request layer, routing, modals, forms and events. Rendering
   lives in views.js, text in i18n.js.
   ============================================================ */

const $ = (sel, el = document) => el.querySelector(sel);
const $$ = (sel, el = document) => Array.from(el.querySelectorAll(sel));

const esc = (v) => String(v == null ? '' : v).replace(/[&<>"']/g,
  (c) => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' }[c]));

const money = (n) => (Number(n) || 0).toLocaleString(localeName(),
  { minimumFractionDigits: 2, maximumFractionDigits: 2 });
const int = (n) => (Number(n) || 0).toLocaleString(localeName());
const pct = (n) => (Number(n) || 0).toFixed(1) + '%';

const state = {
  me: null,
  dict: {},
  dictIndex: {},
  title: 'PrjMngBOM',   // comes from settings.domain_title, not translated
  project: null,
  tab: 'overview',
  data: {},
  filters: {},
  route: null
};

const SCOPE_PATH = {
  bom: '/api/bom/', task: '/api/tasks/', project: '/api/projects/', milestone: '/api/milestones/'
};

/* Tone per stored status value (values are always English keys) */
const STATUS_KIND = {
  'Done': 'ok', 'In Progress': 'info', 'To Do': 'muted', 'Blocked': 'danger',
  'Received': 'ok', 'In Stock': 'ok', 'Ordered': 'info', 'Quoted': 'warn',
  'To Quote': 'muted', 'Cancelled': 'muted', 'On Hold': 'warn', 'Initiated': 'info',
  'Archived': 'muted', 'High': 'danger', 'Medium': 'warn', 'Low': 'muted',
  'Achieved': 'ok', 'Delayed': 'warn', 'Overdue': 'danger', 'Not Started': 'muted'
};

/* ---------------------------------------------------------- requests */

class ApiErr extends Error { }

async function api(path, opts = {}) {
  const init = { method: opts.method || 'GET', credentials: 'same-origin', headers: {} };
  if (opts.body !== undefined) {
    init.headers['Content-Type'] = 'application/json';
    init.body = JSON.stringify(opts.body);
  }
  const res = await fetch(path, init);
  if (res.status === 401) {
    state.me = null;
    showLogin();
    throw new ApiErr(t('auth.notSignedIn'));
  }
  const ctype = res.headers.get('Content-Type') || '';
  if (!res.ok) {
    let msg = t('common.requestFailed', res.status);
    try {
      if (ctype.includes('json')) {
        const j = await res.json();
        if (j && j.error) msg = j.error;
      }
    } catch (e) { /* ignore */ }
    throw new ApiErr(msg);
  }
  if (ctype.includes('json')) return res.json();
  return res;
}

function toast(msg, kind) {
  const root = $('#toastRoot');
  const el = document.createElement('div');
  el.className = 'toast' + (kind === 'err' ? ' err' : kind === 'ok' ? ' ok' : '');
  el.textContent = msg;
  root.appendChild(el);
  setTimeout(() => {
    el.style.transition = 'opacity .2s';
    el.style.opacity = '0';
    setTimeout(() => el.remove(), 220);
  }, kind === 'err' ? 4200 : 2200);
}

/* ---------------------------------------------------------- session */

function showLogin() {
  $('#appView').classList.add('hidden');
  $('#loginView').classList.remove('hidden');
  $('#loginTitle').textContent = state.title;
  document.title = t('app.signInTitle', state.title);
  setTimeout(() => { const i = $('#loginForm input[name=username]'); if (i) i.focus(); }, 30);
}

function refreshMeBox() {
  if (!state.me) return;
  $('#meBox').innerHTML = '<b>' + esc(state.me.display_name) + '</b> · ' +
    esc(t('role.' + state.me.role));
}

function showApp() {
  $('#loginView').classList.add('hidden');
  $('#appView').classList.remove('hidden');
  refreshMeBox();
  $('#brandTitle').textContent = state.title;
  document.title = state.title;
}

async function boot() {
  applyStaticText();
  try {
    const me = await api('/api/auth/me');
    if (me.title) state.title = me.title;
    $('#loginTitle').textContent = state.title;
    if (me.user) {
      state.me = me.user;
      await afterLogin();
    } else {
      showLogin();
    }
  } catch (e) {
    showLogin();
  }
}

async function afterLogin() {
  /* stored preference wins only when this browser has never chosen a language */
  let saved = null;
  try { saved = localStorage.getItem(LANG_KEY); } catch (e) { /* private mode */ }
  if (!saved && state.me.lang) {
    LANG = langOf(state.me.lang);
    applyStaticText();
  }
  showApp();
  state.dict = await api('/api/dict');
  rebuildDictIndex();
  if (state.me.must_change) {
    askChangePassword(true);
    return;
  }
  if (!location.hash) location.hash = '#/dashboard';
  await route();
}

function askChangePassword(force) {
  modal({
    title: force ? t('auth.firstChange') : t('auth.changePassword'),
    closable: !force,
    fields: [
      { key: 'old_password', label: t('auth.oldPassword'), type: 'password', required: true },
      { key: 'new_password', label: t('auth.newPassword'), type: 'password', required: true },
      { key: 'confirm', label: t('auth.confirmPassword'), type: 'password', required: true }
    ],
    submitText: t('auth.confirmChange'),
    onSubmit: async (v) => {
      if (v.new_password !== v.confirm) throw new ApiErr(t('auth.mismatch'));
      await api('/api/auth/password', { method: 'POST', body: v });
      toast(t('auth.changed'), 'ok');
      state.me.must_change = false;
      if (!location.hash) location.hash = '#/dashboard';
      await route();
    }
  });
}

/* ---------------------------------------------------------- routing */

function parseHash() {
  const raw = (location.hash || '').replace(/^#\/?/, '');
  const idx = raw.indexOf('?');
  const path = idx >= 0 ? raw.slice(0, idx) : raw;
  const query = new URLSearchParams(idx >= 0 ? raw.slice(idx + 1) : '');
  return { parts: path.split('/').filter(Boolean), query };
}

async function route() {
  if (!state.me) return;
  const { parts, query } = parseHash();
  state.route = { parts, query };
  const view = parts[0] || 'dashboard';
  state.filters = {};

  $$('#nav a').forEach((a) => a.classList.toggle('active', a.dataset.view === view));

  try {
    if (view === 'dashboard') return await renderDashboard();
    if (view === 'projects') return await renderProjects();
    if (view === 'project') return await renderProject(Number(parts[1]), query);
    if (view === 'tasks') return await renderTasksAll();
    if (view === 'bom') return await renderBomAll();
    if (view === 'stats') return await renderStats();
    if (view === 'settings') return await renderSettings();
    location.hash = '#/dashboard';
  } catch (e) {
    if (e instanceof ApiErr) {
      $('#content').innerHTML =
        `<div class="card"><div class="empty"><b>${esc(t('common.loadFailed'))}</b>${esc(e.message)}</div></div>`;
    } else {
      console.error(e);
      toast(t('common.loadFailedDetail', e.message), 'err');
    }
  }
}

function reload() {
  const y = window.scrollY;
  return route().then(() => window.scrollTo(0, y)).catch(() => { });
}

function setHead(crumbHtml, actionsHtml) {
  $('#crumb').innerHTML = crumbHtml;
  $('#topActions').innerHTML = actionsHtml || '';
}

/* ---------------------------------------------------------- modal */

let modalClosable = true;

function closeModal() {
  const mask = $('.modal-mask');
  if (mask) mask.remove();
}

function modal({ title, fields, values = {}, wide, onSubmit, submitText, closable = true, hint }) {
  closeModal();
  modalClosable = closable;
  const fieldHtml = fields.map((f) => {
    const v = values[f.key] == null ? (f.value == null ? '' : f.value) : values[f.key];
    let ctrl;
    if (f.type === 'select') {
      const opts = (f.options || dictList(f.dict).map((o) => o.v)).map((o) =>
        `<option value="${esc(o)}"${String(o) === String(v) ? ' selected' : ''}>${esc(valLabel(o))}</option>`).join('');
      ctrl = `<select class="input" name="${f.key}">${f.placeholder ? `<option value="">${esc(f.placeholder)}</option>` : ''}${opts}</select>`;
    } else if (f.type === 'textarea') {
      ctrl = `<textarea class="input" name="${f.key}" rows="${f.rows || 3}" placeholder="${esc(f.placeholder || '')}">${esc(v)}</textarea>`;
    } else {
      ctrl = `<input class="input" type="${f.type || 'text'}" name="${f.key}" value="${esc(v)}"
        placeholder="${esc(f.placeholder || '')}"${f.step ? ` step="${f.step}"` : ''}>`;
    }
    return `<div class="field ${f.col === 'full' ? 'full' : ''}">
      <label>${esc(f.label)}${f.required ? ' <span style="color:var(--danger)">*</span>' : ''}</label>
      ${ctrl}${f.hint ? `<div class="hint">${esc(f.hint)}</div>` : ''}
    </div>`;
  }).join('');

  const root = $('#modalRoot');
  root.innerHTML = `
    <div class="modal-mask">
      <div class="modal ${wide ? 'wide' : ''}">
        <h3>${esc(title)}</h3>
        <form id="modalForm">
          <div class="modal-bd"><div class="form-grid">${fieldHtml}</div>
            ${hint ? `<div class="hint" style="margin-top:10px">${esc(hint)}</div>` : ''}
          </div>
          <div class="modal-ft">
            ${closable ? `<button type="button" class="btn" data-modal-close>${esc(t('common.cancel'))}</button>` : ''}
            <button type="submit" class="btn primary">${esc(submitText || t('common.save'))}</button>
          </div>
        </form>
      </div>
    </div>`;

  const form = $('#modalForm');
  form.onsubmit = async (e) => {
    e.preventDefault();
    const btn = form.querySelector('button[type=submit]');
    const data = {};
    fields.forEach((f) => {
      const el = form.elements[f.key];
      if (!el) return;
      let v = el.value;
      if (f.type === 'number') v = v === '' ? 0 : Number(v);
      data[f.key] = v;
    });
    btn.disabled = true;
    try {
      await onSubmit(data);
      closeModal();
      await reload();
    } catch (err) {
      toast(err.message || String(err), 'err');
      btn.disabled = false;
    }
  };

  const mask = $('.modal-mask');
  mask.addEventListener('mousedown', (e) => {
    if (e.target === mask && modalClosable) closeModal();
  });
  $$('[data-modal-close]', mask).forEach((b) => b.onclick = closeModal);
  setTimeout(() => {
    const first = form.querySelector('input,select,textarea');
    if (first) first.focus();
  }, 40);
}

/* ---------------------------------------------------------- forms */

function newProjectForm() {
  modal({
    title: t('title.newProject'), wide: true,
    fields: [
      { key: 'name', label: t('field.projectName'), required: true, col: 'full', placeholder: t('ph.projectName') },
      { key: 'code', label: t('field.projectCode'), placeholder: t('ph.projectCode') },
      { key: 'customer', label: t('field.customer') },
      { key: 'owner', label: t('field.owner') },
      { key: 'status', label: t('field.status'), type: 'select', dict: 'project_status', value: 'In Progress' },
      { key: 'priority', label: t('field.priority'), type: 'select', dict: 'priority', value: 'Medium' },
      { key: 'start_date', label: t('field.planStart'), type: 'date', value: todayISO() },
      { key: 'end_date', label: t('field.planEnd'), type: 'date' },
      { key: 'act_start', label: t('field.actStart'), type: 'date', hint: t('hint.actStartEmpty') },
      { key: 'act_end', label: t('field.actEnd'), type: 'date', hint: t('hint.actEndCounts') },
      { key: 'budget', label: t('field.budget'), type: 'number', value: 0 },
      { key: 'labor_rate', label: t('field.laborRate'), type: 'number', value: 0, hint: t('hint.laborRate') },
      { key: 'quote_price', label: t('field.quotePrice'), type: 'number', value: 0 },
      { key: 'description', label: t('field.description'), type: 'textarea', col: 'full' }
    ],
    onSubmit: async (v) => {
      const r = await api('/api/projects', { method: 'POST', body: v });
      toast(t('msg.projectCreated'), 'ok');
      location.hash = '#/project/' + r.id;
    }
  });
}

function editProjectForm(id) {
  const p = (state.data.projects || []).find((x) => x.id === id) || state.project;
  if (!p) return;
  modal({
    title: t('title.editProject'), wide: true,
    values: p,
    fields: [
      { key: 'name', label: t('field.projectName'), required: true, col: 'full' },
      { key: 'code', label: t('field.projectCode') },
      { key: 'customer', label: t('field.customer') },
      { key: 'owner', label: t('field.owner') },
      { key: 'status', label: t('field.status'), type: 'select', dict: 'project_status' },
      { key: 'priority', label: t('field.priority'), type: 'select', dict: 'priority' },
      { key: 'start_date', label: t('field.planStart'), type: 'date' },
      { key: 'end_date', label: t('field.planEnd'), type: 'date' },
      { key: 'act_start', label: t('field.actStart'), type: 'date' },
      { key: 'act_end', label: t('field.actEnd'), type: 'date' },
      { key: 'budget', label: t('field.budget'), type: 'number' },
      { key: 'labor_rate', label: t('field.laborRate'), type: 'number' },
      { key: 'quote_price', label: t('field.quotePrice'), type: 'number' },
      { key: 'description', label: t('field.description'), type: 'textarea', col: 'full' }
    ],
    onSubmit: async (v) => {
      await api('/api/projects/' + id, { method: 'PUT', body: v });
      toast(t('common.saved'), 'ok');
    }
  });
}

function newTaskForm(pid) {
  modal({
    title: t('title.newTask'), wide: true,
    fields: [
      { key: 'name', label: t('field.taskName'), required: true, col: 'full' },
      { key: 'phase', label: t('field.phase'), placeholder: t('ph.phaseSelect'), type: 'select', dict: 'phase' },
      { key: 'assignee', label: t('field.owner') },
      { key: 'status', label: t('field.status'), type: 'select', dict: 'task_status', value: 'To Do' },
      { key: 'priority', label: t('field.priority'), type: 'select', dict: 'priority', value: 'Medium' },
      { key: 'plan_start', label: t('field.planStart'), type: 'date', value: todayISO() },
      { key: 'plan_end', label: t('field.planEnd'), type: 'date' },
      { key: 'act_start', label: t('field.actStart'), type: 'date', hint: t('hint.taskActStart') },
      { key: 'done_at', label: t('field.actDone'), type: 'date', hint: t('hint.taskDoneAt') },
      { key: 'est_hours', label: t('field.estHours'), type: 'number', value: 0 },
      { key: 'act_hours', label: t('field.actHours'), type: 'number', value: 0, hint: t('hint.actHours') },
      { key: 'progress', label: t('field.progress'), type: 'number', value: 0, hint: t('hint.progress') },
      { key: 'notes', label: t('field.notes'), type: 'textarea', col: 'full' }
    ],
    onSubmit: async (v) => {
      await api('/api/tasks', { method: 'POST', body: Object.assign({ project_id: pid }, v) });
      toast(t('msg.taskAdded'), 'ok');
    }
  });
}

function newMilestoneForm(pid, m) {
  const edit = !!(m && m.id);
  modal({
    title: edit ? t('title.editMilestone') : t('title.newMilestone'), wide: true,
    values: edit ? m : {},
    fields: [
      { key: 'name', label: t('field.msName'), required: true, col: 'full', placeholder: t('ph.msName') },
      { key: 'kind', label: t('field.msKind'), type: 'select', dict: 'milestone_kind', value: 'Other' },
      { key: 'status', label: t('field.msStatus'), type: 'select', dict: 'milestone_status', value: 'Not Started' },
      { key: 'plan_date', label: t('field.planDate'), type: 'date' },
      { key: 'actual_date', label: t('field.actualDate'), type: 'date', hint: t('hint.msActual') },
      { key: 'owner', label: t('field.owner') },
      { key: 'notes', label: t('field.notes'), type: 'textarea', col: 'full' }
    ],
    submitText: edit ? t('common.saveChanges') : t('common.create'),
    onSubmit: async (v) => {
      if (edit) {
        await api('/api/milestones/' + m.id, { method: 'PUT', body: v });
        toast(t('msg.msUpdated'), 'ok');
      } else {
        await api('/api/milestones', { method: 'POST', body: Object.assign({ project_id: pid }, v) });
        toast(t('msg.msAdded'), 'ok');
      }
    }
  });
}

function newBomForm(pid) {
  modal({
    title: t('title.newItem'), wide: true,
    fields: [
      { key: 'name', label: t('field.itemName'), required: true },
      { key: 'code', label: t('field.itemCode') },
      { key: 'spec', label: t('field.spec'), col: 'full' },
      { key: 'category', label: t('field.category'), type: 'select', dict: 'bom_category' },
      { key: 'brand', label: t('field.brand') },
      { key: 'qty', label: t('field.qty'), type: 'number', value: 1 },
      { key: 'unit', label: t('field.unit'), type: 'select', dict: 'unit', value: 'pcs' },
      { key: 'unit_price', label: t('field.unitPrice'), type: 'number', value: 0 },
      { key: 'supplier', label: t('field.supplier') },
      { key: 'purchase_status', label: t('field.purchaseStatus'), type: 'select', dict: 'purchase_status', value: 'To Quote' },
      { key: 'lead_days', label: t('field.leadDays'), type: 'number', value: 0 },
      { key: 'notes', label: t('field.notes'), type: 'textarea', col: 'full' }
    ],
    onSubmit: async (v) => {
      await api('/api/bom', { method: 'POST', body: Object.assign({ project_id: pid }, v) });
      toast(t('msg.itemAdded'), 'ok');
    }
  });
}

function importBomModal(pid) {
  closeModal();
  const root = $('#modalRoot');
  root.innerHTML = `
    <div class="modal-mask">
      <div class="modal">
        <h3>${esc(t('imp.title'))}</h3>
        <form id="impForm">
          <div class="modal-bd">
            <div class="field">
              <label>${esc(t('imp.choose'))}</label>
              <input class="input" type="file" accept=".csv,text/csv" id="impFile" style="padding:6px">
              <div class="hint">${esc(t('imp.hint'))}</div>
            </div>
            <div class="field" style="margin-top:12px">
              <label>${esc(t('imp.mode'))}</label>
              <select class="input" id="impMode">
                <option value="append">${esc(t('imp.append'))}</option>
                <option value="replace">${esc(t('imp.replace'))}</option>
              </select>
            </div>
            <div id="impResult" class="hint"></div>
          </div>
          <div class="modal-ft">
            <button type="button" class="btn" data-modal-close>${esc(t('common.cancel'))}</button>
            <button type="submit" class="btn primary">${esc(t('imp.start'))}</button>
          </div>
        </form>
      </div>
    </div>`;
  $$('[data-modal-close]', root).forEach((b) => b.onclick = closeModal);
  $('#impForm').onsubmit = async (e) => {
    e.preventDefault();
    const file = $('#impFile').files[0];
    if (!file) { toast(t('imp.noFile'), 'err'); return; }
    const text = await file.text();
    try {
      const r = await api('/api/bom/import', {
        method: 'POST',
        body: { project_id: pid, csv: text, mode: $('#impMode').value }
      });
      $('#impResult').innerHTML = esc(t('imp.result', r.imported)) +
        (r.errors && r.errors.length ? '<br>' + r.errors.map(esc).join('<br>') : '');
      toast(t('imp.done', r.imported), 'ok');
      setTimeout(() => { closeModal(); reload(); }, 900);
    } catch (err) {
      $('#impResult').textContent = err.message;
      toast(err.message, 'err');
    }
  };
}

function todayISO() {
  const d = new Date();
  const off = d.getTimezoneOffset();
  return new Date(d.getTime() - off * 60000).toISOString().slice(0, 10);
}

/* ---------------------------------------------------------- actions */

const ACT = {
  'new-project': () => newProjectForm(),
  'edit-project': (el) => editProjectForm(Number(el.dataset.id)),
  'archive-project': async (el) => {
    try {
      const r = await api('/api/projects/' + el.dataset.id + '/archive', { method: 'POST' });
      toast(t(r && r.archived ? 'msg.archivedHint' : 'msg.unarchivedHint'), 'ok');
      reload();
    } catch (e) { toast(e.message, 'err'); }
  },
  'new-task': (el) => newTaskForm(Number(el.dataset.id || (state.project && state.project.id))),
  'del-task': async (el) => {
    if (!confirm(t('msg.confirmDelTask', el.dataset.name))) return;
    try {
      await api('/api/tasks/' + el.dataset.id, { method: 'DELETE' });
      toast(t('common.deleted'), 'ok');
      reload();
    } catch (e) { toast(e.message, 'err'); }
  },
  'quick-status': async (el) => {
    try {
      await api('/api/tasks/' + el.dataset.id, { method: 'PUT', body: { status: el.dataset.status } });
      toast(t('common.statusUpdated'), 'ok');
      reload();
    } catch (e) { toast(e.message, 'err'); }
  },
  'move-task': async (el) => {
    try {
      const r = await api('/api/tasks/' + el.dataset.id + '/move', {
        method: 'POST',
        body: { dir: el.dataset.dir, same_phase: el.dataset.phase === '1' }
      });
      if (!r.moved) { toast(t('task.moveEdge'), 'warn'); return; }
      await reload();
    } catch (e) { toast(e.message, 'err'); }
  },
  'new-bom': (el) => newBomForm(Number(el.dataset.id || (state.project && state.project.id))),
  'new-milestone': (el) => newMilestoneForm(Number(el.dataset.id || (state.project && state.project.id))),
  'edit-milestone': (el) => {
    const list = (state.data.plan && state.data.plan.milestones) || [];
    const m = list.find((x) => String(x.id) === String(el.dataset.id));
    if (!m) { toast(t('msg.msStale'), 'err'); return; }
    newMilestoneForm(m.project_id, m);
  },
  'del-milestone': async (el) => {
    if (!confirm(t('msg.confirmDelMs', el.dataset.name))) return;
    try {
      await api('/api/milestones/' + el.dataset.id, { method: 'DELETE' });
      toast(t('msg.msDeleted'), 'ok');
      reload();
    } catch (e) { toast(e.message, 'err'); }
  },
  'ms-done': async (el) => {
    try {
      await api('/api/milestones/' + el.dataset.id, { method: 'PUT', body: { status: 'Achieved' } });
      toast(t('msg.msAchieved'), 'ok');
      reload();
    } catch (e) { toast(e.message, 'err'); }
  },
  'del-bom': async (el) => {
    if (!confirm(t('msg.confirmDelItem', el.dataset.name))) return;
    try {
      await api('/api/bom/' + el.dataset.id, { method: 'DELETE' });
      toast(t('common.deleted'), 'ok');
      reload();
    } catch (e) { toast(e.message, 'err'); }
  },
  'import-bom': (el) => importBomModal(Number(el.dataset.id)),
  'tab': async (el) => {
    state.tab = el.dataset.tab;
    history.replaceState(null, '', '#/project/' + state.project.id + '?tab=' + state.tab);
    $$('.tabs a').forEach((a) => a.classList.toggle('active', a.dataset.tab === state.tab));
    await renderTabBody();
  },
  'change-password': () => askChangePassword(false),
  'backup': async () => {
    const res = await fetch('/api/backup', { credentials: 'same-origin' });
    if (!res.ok) { toast(t('set.backupFailed'), 'err'); return; }
    const blob = await res.blob();
    const a = document.createElement('a');
    a.href = URL.createObjectURL(blob);
    a.download = 'pmb-backup-' + todayISO() + '.db';
    a.click();
    setTimeout(() => URL.revokeObjectURL(a.href), 2000);
  },
  'save-settings': async () => {
    const body = {
      domain_title: $('#domainTitle').value.trim(),
      auth_disabled: $('#authOff') && $('#authOff').checked ? 1 : 0
    };
    try {
      await api('/api/settings', { method: 'PUT', body });
      state.title = body.domain_title || state.title;
      $('#brandTitle').textContent = state.title;
      document.title = state.title;
      toast(t('set.settingsSaved'), 'ok');
    } catch (e) { toast(e.message, 'err'); }
  },
  'new-user': () => modal({
    title: t('title.newUser'),
    hint: t('hint.roles'),
    fields: [
      { key: 'username', label: t('field.username'), required: true },
      { key: 'display_name', label: t('field.displayName') },
      { key: 'password', label: t('field.initPassword'), type: 'password', required: true },
      {
        key: 'role', label: t('set.colRole'), type: 'select', value: 'editor',
        options: ['editor', 'viewer', 'admin']
      }
    ],
    onSubmit: async (v) => {
      await api('/api/users', { method: 'POST', body: v });
      toast(t('set.userCreated'), 'ok');
    }
  }),
  'edit-user': (el) => modal({
    title: t('title.editUser'),
    values: { display_name: el.dataset.name, role: el.dataset.role },
    fields: [
      { key: 'display_name', label: t('field.displayName') },
      {
        key: 'role', label: t('set.colRole'), type: 'select', options: ['editor', 'viewer', 'admin']
      },
      { key: 'password', label: t('field.resetPassword'), type: 'password', placeholder: t('ph.passwordMin') }
    ],
    onSubmit: async (v) => {
      await api('/api/users/' + el.dataset.id, { method: 'PUT', body: v });
      toast(t('common.saved'), 'ok');
    }
  }),
  'del-user': async (el) => {
    if (!confirm(t('msg.confirmDelUser', el.dataset.name))) return;
    try {
      await api('/api/users/' + el.dataset.id, { method: 'DELETE' });
      toast(t('common.deleted'), 'ok');
      reload();
    } catch (e) { toast(e.message, 'err'); }
  },
  'del-dict': async (el) => {
    if (!confirm(t('msg.confirmDelDict', valLabel(el.dataset.value)))) return;
    try {
      await api('/api/dict?kind=' + encodeURIComponent(el.dataset.kind) +
        '&value=' + encodeURIComponent(el.dataset.value), { method: 'DELETE' });
      state.dict = await api('/api/dict');
      rebuildDictIndex();
      toast(t('common.deleted'), 'ok');
      reload();
    } catch (e) { toast(e.message, 'err'); }
  }
};

document.addEventListener('click', (e) => {
  const el = e.target.closest('[data-act]');
  if (!el) return;
  const fn = ACT[el.dataset.act];
  if (!fn) return;
  e.preventDefault();
  Promise.resolve(fn(el)).catch((err) => toast(err.message || String(err), 'err'));
});

/* ---------------------------------------------------------- inline editing */

document.addEventListener('dblclick', (e) => {
  const td = e.target.closest('td.edit');
  if (td) beginEdit(td);
});

function beginEdit(td) {
  if (td.querySelector('input,select')) return;
  const field = td.dataset.field;
  const id = td.dataset.id;
  const scope = td.dataset.scope;
  const type = td.dataset.type || 'text';
  const oldVal = td.dataset.value || '';
  let committed = false;

  const commit = async (value) => {
    if (committed) return;
    if (String(value) === String(oldVal)) { td.innerHTML = oldDisplay(td, oldVal); return; }
    committed = true;
    try {
      const body = {};
      body[field] = type === 'number' ? (value === '' ? 0 : Number(value)) : value;
      await api(SCOPE_PATH[scope] + id, { method: 'PUT', body });
      toast(t('common.saved'), 'ok');
      await reload();
    } catch (err) {
      toast(err.message, 'err');
      td.innerHTML = oldDisplay(td, oldVal);
    }
  };

  if (type === 'select') {
    const opts = JSON.parse(td.dataset.options || '[]');
    td.innerHTML = `<select>${opts.map((o) =>
      `<option value="${esc(o)}"${String(o) === oldVal ? ' selected' : ''}>${esc(valLabel(o))}</option>`).join('')}</select>`;
    const sel = td.querySelector('select');
    sel.focus();
    sel.onchange = () => commit(sel.value);
    sel.onblur = () => commit(sel.value);
  } else {
    const inputType = type === 'number' ? 'number' : type === 'date' ? 'date' : 'text';
    td.innerHTML = `<input type="${inputType}" value="${esc(oldVal)}"${type === 'number' ? ' step="0.01"' : ''}>`;
    const inp = td.querySelector('input');
    inp.focus();
    if (inp.select && inputType !== 'date') inp.select();
    inp.onkeydown = (ev) => {
      if (ev.key === 'Enter') { ev.preventDefault(); commit(inp.value); }
      if (ev.key === 'Escape') { committed = true; td.innerHTML = oldDisplay(td, oldVal); }
    };
    inp.onblur = () => commit(inp.value);
  }
}

function oldDisplay(td, v) {
  if (v === '' || v == null) return '<span class="muted">—</span>';
  if (td.dataset.type === 'select') return esc(valLabel(v));
  return esc(v);
}

/* ---------------------------------------------------------- startup */

$('#loginForm').onsubmit = async (e) => {
  e.preventDefault();
  const form = e.target;
  const btn = form.querySelector('button[type=submit]');
  $('#loginErr').textContent = '';
  btn.disabled = true;
  try {
    const r = await api('/api/auth/login', {
      method: 'POST',
      body: { username: form.username.value.trim(), password: form.password.value }
    });
    state.me = r.user;
    form.password.value = '';
    await afterLogin();
  } catch (err) {
    $('#loginErr').textContent = err.message;
  } finally {
    btn.disabled = false;
  }
};

$('#logoutBtn').onclick = async () => {
  try { await api('/api/auth/logout', { method: 'POST' }); } catch (e) { /* ignore */ }
  state.me = null;
  state.project = null;
  location.hash = '';
  showLogin();
};

/* Language switch: repaint everything and remember the choice on the server. */
$('#langBtn').onclick = async () => {
  setLanguage(isZh() ? 'en' : 'zh');
  if (!state.me) {
    $('#loginTitle').textContent = state.title;
    document.title = t('app.signInTitle', state.title);
    return;
  }
  refreshMeBox();
  document.title = state.title;
  state.dict = await api('/api/dict');
  rebuildDictIndex();
  try { await api('/api/auth/lang', { method: 'POST', body: { lang: LANG } }); } catch (e) { /* ignore */ }
  await reload();
};

window.addEventListener('hashchange', route);

boot();
