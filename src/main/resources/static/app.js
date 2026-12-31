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

/* Trailing debounce: keeps typing in a search box from re-rendering the table on every key */
function debounce(fn, ms) {
  let timer = null;
  return function (...args) {
    clearTimeout(timer);
    timer = setTimeout(() => fn.apply(this, args), ms);
  };
}

const state = {
  me: null,
  dict: {},
  dictIndex: {},
  title: 'PrjMngBOM',   // comes from settings.domain_title, not translated
  project: null,
  tab: 'overview',
  data: {},
  filters: {},
  route: null,
  update: null          // /api/update/status, refreshed after sign-in and from Settings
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
    /* A sign-in attempt, the silent session probe and a password change answer for themselves:
       their own message is more useful than "not signed in", and the form stays where it is. */
    const selfHandled = ['/api/auth/login', '/api/auth/me', '/api/auth/password']
      .some((p) => path.indexOf(p) === 0);
    if (!selfHandled) {
      state.me = null;
      showLogin();
      throw new ApiErr(t('auth.notSignedIn'));
    }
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
  showUpdateNoteOnLogin();
  setTimeout(() => { const i = $('#loginForm input[name=username]'); if (i) i.focus(); }, 30);
}

/* The service restart drops every session, so the result of an update has to survive a reload. */
const UPD_DONE_KEY = 'pmb.update.done';

function readUpdateNote() {
  try { return sessionStorage.getItem(UPD_DONE_KEY) || ''; } catch (e) { return ''; }
}

function showUpdateNoteOnLogin() {
  const note = $('#loginNote');
  if (!note) return;
  const ver = readUpdateNote();
  if (!ver) { note.classList.add('hidden'); note.textContent = ''; return; }
  note.textContent = t('upd.doneSignIn', ver);
  note.classList.remove('hidden');
}

function clearUpdateNote() {
  try { sessionStorage.removeItem(UPD_DONE_KEY); } catch (e) { /* private mode */ }
  const note = $('#loginNote');
  if (note) { note.classList.add('hidden'); note.textContent = ''; }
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
  clearUpdateNote();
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
  refreshUpdateStatus();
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
let modalKeyHandler = null;

function closeModal() {
  const mask = $('.modal-mask');
  if (mask) mask.remove();
  if (modalKeyHandler) {
    document.removeEventListener('keydown', modalKeyHandler);
    modalKeyHandler = null;
  }
}

/* Styled confirmation for destructive actions; resolves true when confirmed */
function confirmDlg(message, { title, okText, danger = true } = {}) {
  return new Promise((resolve) => {
    closeModal();
    modalClosable = false;
    const root = $('#modalRoot');
    root.innerHTML = `
      <div class="modal-mask">
        <div class="modal confirm">
          <h3>${esc(title || t('common.confirm'))}</h3>
          <div class="modal-bd"><div class="confirm-msg">${esc(message)}</div></div>
          <div class="modal-ft">
            <button type="button" class="btn" data-modal-close>${esc(t('common.cancel'))}</button>
            <button type="button" class="btn ${danger ? 'danger' : 'primary'}" data-ok>${esc(okText || t('common.delete'))}</button>
          </div>
        </div>
      </div>`;
    const mask = $('.modal-mask');
    let settled = false;
    const done = (val) => {
      if (settled) return;
      settled = true;
      document.removeEventListener('keydown', onKey);
      closeModal();
      modalClosable = true;
      resolve(val);
    };
    const onKey = (e) => {
      if (e.key === 'Escape') { e.preventDefault(); done(false); }
      if (e.key === 'Enter') { e.preventDefault(); done(true); }
    };
    document.addEventListener('keydown', onKey);
    mask.addEventListener('mousedown', (e) => { if (e.target === mask) done(false); });
    $('[data-modal-close]', mask).onclick = () => done(false);
    $('[data-ok]', mask).onclick = () => done(true);
    setTimeout(() => { const b = $('[data-ok]', mask); if (b) b.focus(); }, 40);
  });
}

/* One question dialog: the finish date of a task. Resolves the picked day, or null when cancelled. */
function askDoneDate(value) {
  return new Promise((resolve) => {
    closeModal();
    modalClosable = false;
    const root = $('#modalRoot');
    root.innerHTML = `
      <div class="modal-mask">
        <div class="modal confirm">
          <h3>${esc(t('title.finishTask'))}</h3>
          <div class="modal-bd">
            <div class="field">
              <label>${esc(t('field.actDone'))}</label>
              <input class="input" type="date" id="doneDateInput" value="${esc(value || todayISO())}">
              <div class="hint">${esc(t('hint.finishDate'))}</div>
            </div>
          </div>
          <div class="modal-ft">
            <button type="button" class="btn" data-modal-close>${esc(t('common.cancel'))}</button>
            <button type="button" class="btn primary" data-ok>${esc(t('task.complete'))}</button>
          </div>
        </div>
      </div>`;
    const mask = $('.modal-mask');
    if (!mask) { resolve(null); return; }
    const input = $('#doneDateInput', mask);
    let settled = false;
    const done = (val) => {
      if (settled) return;
      settled = true;
      document.removeEventListener('keydown', onKey);
      closeModal();
      modalClosable = true;
      resolve(val);
    };
    const onKey = (e) => {
      if (e.key === 'Escape') { e.preventDefault(); done(null); }
      if (e.key === 'Enter') { e.preventDefault(); done(input.value || todayISO()); }
    };
    /* Listen one tick later: the key that opened this dialog must not also confirm it */
    setTimeout(() => { document.addEventListener('keydown', onKey); }, 0);
    mask.addEventListener('mousedown', (e) => { if (e.target === mask) done(null); });
    $('[data-modal-close]', mask).onclick = () => done(null);
    $('[data-ok]', mask).onclick = () => done(input.value || todayISO());
    setTimeout(() => { if (input) input.focus(); }, 40);
  });
}

/* The finish date is never guessed: the person completing the task says which day it really finished. */
async function finishTask(id, currentDone) {
  const date = await askDoneDate(String(currentDone || '').slice(0, 10) || todayISO());
  if (!date) return false;
  await api('/api/tasks/' + id, { method: 'PUT', body: { status: 'Done', done_at: date } });
  return true;
}

function modal({ title, fields, values = {}, wide, onSubmit, submitText, closable = true, hint }) {
  closeModal();
  modalClosable = closable;
  const datalists = [];
  const fieldHtml = fields.map((f) => {
    const v = values[f.key] == null ? (f.value == null ? '' : f.value) : values[f.key];
    let ctrl;
    if (f.type === 'select') {
      const opts = (f.options || dictList(f.dict).map((o) => o.v)).map((o) => {
        /* An option is either a bare value or {value, label} when it is not a dictionary entry */
        const val = (o && typeof o === 'object') ? o.value : o;
        const lab = (o && typeof o === 'object' && o.label) ? o.label : valLabel(val);
        return `<option value="${esc(val)}"${String(val) === String(v) ? ' selected' : ''}>${esc(lab)}</option>`;
      }).join('');
      ctrl = `<select class="input" name="${f.key}">${f.placeholder ? `<option value="">${esc(f.placeholder)}</option>` : ''}${opts}</select>`;
    } else if (f.type === 'textarea') {
      ctrl = `<textarea class="input" name="${f.key}" rows="${f.rows || 3}" placeholder="${esc(f.placeholder || '')}">${esc(v)}</textarea>`;
    } else {
      /* Numbers accept cents by default: a bare <input type=number> has step=1 and the browser
         then rejects 12.34 as an invalid value. Fields that must stay whole say step: '1'. */
      const stepAttr = f.step ? ` step="${f.step}"` : (f.type === 'number' ? ' step="0.01"' : '');
      /* Free text that already exists elsewhere gets a native pick list: you can still type a new
         value, but the ones you saved before are one click away. */
      let listAttr = '';
      if (Array.isArray(f.suggest) && f.suggest.length) {
        const listId = 'sug_' + f.key;
        listAttr = ` list="${listId}" autocomplete="off"`;
        datalists.push(`<datalist id="${listId}">${f.suggest
          .map((s) => `<option value="${esc(s)}"></option>`).join('')}</datalist>`);
      }
      ctrl = `<input class="input" type="${f.type || 'text'}" name="${f.key}" value="${esc(v)}"
        placeholder="${esc(f.placeholder || '')}"${stepAttr}${listAttr}>`;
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
            ${datalists.join('')}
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
  modalKeyHandler = (e) => {
    if (e.key === 'Escape' && modalClosable) { e.preventDefault(); closeModal(); }
  };
  document.addEventListener('keydown', modalKeyHandler);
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
      { key: 'progress', label: t('field.progress'), type: 'number', value: 0, step: '1', hint: t('hint.progress') },
      { key: 'notes', label: t('field.notes'), type: 'textarea', col: 'full' }
    ],
    onSubmit: async (v) => {
      // Finishing needs the finish date, and 100% is a finish
      if (!v.done_at && (v.status === 'Done' || Number(v.progress) >= 100)) {
        throw new Error(t('msg.doneDateNeeded'));
      }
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
      { key: 'plan_date', label: t('field.planDate'), type: 'date', required: true },
      { key: 'actual_date', label: t('field.actualDate'), type: 'date', hint: t('hint.msActual') },
      { key: 'owner', label: t('field.owner') },
      { key: 'notes', label: t('field.notes'), type: 'textarea', col: 'full' }
    ],
    submitText: edit ? t('common.saveChanges') : t('common.create'),
    onSubmit: async (v) => {
      if (!v.plan_date) throw new Error(t('msg.msDateNeeded'));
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

async function newBomForm(pid) {
  /* Values already saved on other lines (any project) are offered as pick lists, so a repeated
     supplier or spec does not have to be retyped. A failed lookup just means no suggestions. */
  let sug = {};
  try {
    sug = await api('/api/bom/suggestions');
  } catch (e) {
    sug = {};
  }
  const pick = (k) => (Array.isArray(sug[k]) ? sug[k] : []);
  modal({
    title: t('title.newItem'), wide: true,
    fields: [
      { key: 'name', label: t('field.itemName'), required: true, suggest: pick('name'), hint: t('hint.pickSaved') },
      { key: 'code', label: t('field.itemCode'), suggest: pick('code') },
      { key: 'spec', label: t('field.spec'), col: 'full', suggest: pick('spec') },
      { key: 'category', label: t('field.category'), type: 'select', dict: 'bom_category' },
      { key: 'brand', label: t('field.brand'), suggest: pick('brand') },
      { key: 'qty', label: t('field.qty'), type: 'number', value: 1 },
      { key: 'unit', label: t('field.unit'), type: 'select', dict: 'unit', value: 'pcs' },
      { key: 'unit_price', label: t('field.unitPrice'), type: 'number', value: 0 },
      { key: 'supplier', label: t('field.supplier'), suggest: pick('supplier') },
      { key: 'purchase_status', label: t('field.purchaseStatus'), type: 'select', dict: 'purchase_status', value: 'To Quote' },
      { key: 'lead_days', label: t('field.leadDays'), type: 'number', value: 0, step: '1' },
      { key: 'notes', label: t('field.notes'), type: 'textarea', col: 'full' }
    ],
    onSubmit: async (v) => {
      await api('/api/bom', { method: 'POST', body: Object.assign({ project_id: pid }, v) });
      toast(t('msg.itemAdded'), 'ok');
    }
  });

  /* Picking a name that was used before copies that line's details into the fields still holding
     their starting value (or nothing), so a repeat purchase is a two-click job, not a full re-type.
     Anything already typed or chosen by hand is left alone. */
  const form = $('#modalForm');
  const nameEl = form && form.elements['name'];
  if (!nameEl) {
    return;
  }
  const fillable = ['code', 'spec', 'category', 'brand', 'unit', 'unit_price', 'supplier',
    'purchase_status', 'lead_days'];
  const initial = {};
  fillable.forEach((k) => {
    if (form.elements[k]) {
      initial[k] = String(form.elements[k].value == null ? '' : form.elements[k].value).trim();
    }
  });
  nameEl.addEventListener('change', async () => {
    const typed = nameEl.value.trim();
    if (!typed) {
      return;
    }
    let h = {};
    try {
      h = await api('/api/bom/history?name=' + encodeURIComponent(typed));
    } catch (e) {
      return;
    }
    fillable.forEach((k) => {
      const el = form.elements[k];
      if (!el || h[k] == null || String(h[k]) === '') {
        return;
      }
      const cur = String(el.value == null ? '' : el.value).trim();
      if (cur !== '' && cur !== initial[k]) {
        return;
      }
      el.value = h[k];
    });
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
    if (!(await confirmDlg(t('msg.confirmDelTask', el.dataset.name)))) return;
    try {
      await api('/api/tasks/' + el.dataset.id, { method: 'DELETE' });
      toast(t('common.deleted'), 'ok');
      reload();
    } catch (e) { toast(e.message, 'err'); }
  },
  'quick-status': async (el) => {
    const id = el.dataset.id;
    const target = el.dataset.status;
    const row = (state.data.tasks || []).find((x) => String(x.id) === String(id));
    try {
      if (target === 'Done') {
        if (!(await finishTask(id, row && row.done_at))) return;
      } else {
        await api('/api/tasks/' + id, { method: 'PUT', body: { status: target } });
      }
      toast(t('common.statusUpdated'), 'ok');
      reload();
    } catch (e) { toast(e.message, 'err'); }
  },
  'del-project': async (el) => {
    const p = (state.data.projects || []).find((x) => String(x.id) === String(el.dataset.id)) || state.project;
    const name = el.dataset.name || (p && p.name) || '';
    const msg = t('msg.confirmDelProject', name, int(p ? p.task_count : 0),
      int(p ? p.bom_count : 0), int(p ? p.ms_total : 0));
    if (!(await confirmDlg(msg, { okText: t('common.delete') }))) return;
    try {
      await api('/api/projects/' + el.dataset.id, { method: 'DELETE' });
      toast(t('common.deleted'), 'ok');
      state.project = null;
      location.hash = '#/projects';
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
    if (!(await confirmDlg(t('msg.confirmDelMs', el.dataset.name)))) return;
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
    if (!(await confirmDlg(t('msg.confirmDelItem', el.dataset.name)))) return;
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
        options: ['editor', 'viewer', 'admin'].map((r) => ({ value: r, label: t('role.' + r) }))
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
        key: 'role', label: t('set.colRole'), type: 'select',
        options: ['editor', 'viewer', 'admin'].map((r) => ({ value: r, label: t('role.' + r) }))
      },
      { key: 'password', label: t('field.resetPassword'), type: 'password', placeholder: t('ph.passwordMin') }
    ],
    onSubmit: async (v) => {
      await api('/api/users/' + el.dataset.id, { method: 'PUT', body: v });
      toast(t('common.saved'), 'ok');
    }
  }),
  'del-user': async (el) => {
    if (!(await confirmDlg(t('msg.confirmDelUser', el.dataset.name)))) return;
    try {
      await api('/api/users/' + el.dataset.id, { method: 'DELETE' });
      toast(t('common.deleted'), 'ok');
      reload();
    } catch (e) { toast(e.message, 'err'); }
  },
  'del-dict': async (el) => {
    if (!(await confirmDlg(t('msg.confirmDelDict', valLabel(el.dataset.value))))) return;
    try {
      await api('/api/dict?kind=' + encodeURIComponent(el.dataset.kind) +
        '&value=' + encodeURIComponent(el.dataset.value), { method: 'DELETE' });
      state.dict = await api('/api/dict');
      rebuildDictIndex();
      toast(t('common.deleted'), 'ok');
      reload();
    } catch (e) { toast(e.message, 'err'); }
  },
  'update-open': () => openUpdateModal()
};

/* Closing by the marker attribute works for dialogs built outside modal() as well */
document.addEventListener('click', (e) => {
  if (e.target.closest('[data-modal-close]')) closeModal();
});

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

/* Cells are edited by double-click; label them so the affordance is not a secret. */
function markEditableCells() {
  $$('#content td.edit').forEach((td) => {
    if (!td.title) td.title = t('common.dblclickEdit');
  });
}

/* One scan per frame at most: a re-render fires many mutations, and each scan walks every cell */
let markQueued = false;
function queueMarkEditable() {
  if (markQueued) return;
  markQueued = true;
  requestAnimationFrame(() => { markQueued = false; markEditableCells(); });
}

const editableObserver = new MutationObserver(queueMarkEditable);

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
    if (String(value) === String(oldVal)) {
      /* A select cell may hold markup beyond plain text (a status badge), so re-render instead */
      if (td.dataset.type === 'select' || td.dataset.bar === '1') reload();
      else td.innerHTML = oldDisplay(td, oldVal);
      return;
    }
    committed = true;
    /* Finishing a task asks for the real finish date instead of assuming today */
    const finishing = scope === 'task' && (
      (field === 'status' && value === 'Done') || (field === 'progress' && Number(value) >= 100));
    if (finishing) {
      const row = (state.data.tasks || []).find((x) => String(x.id) === String(id));
      try {
        if (!(await finishTask(id, row && row.done_at))) { restoreCell(td, oldVal); return; }
        toast(t('common.saved'), 'ok');
        await reload();
      } catch (err) {
        toast(err.message, 'err');
        restoreCell(td, oldVal);
      }
      return;
    }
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
    /* A cell can state its own step and range (the progress cell is whole numbers 0-100) */
    const step = td.dataset.step || (type === 'number' ? '0.01' : '');
    const range = (td.dataset.min != null ? ` min="${td.dataset.min}"` : '')
      + (td.dataset.max != null ? ` max="${td.dataset.max}"` : '');
    td.innerHTML = `<input type="${inputType}" value="${esc(oldVal)}"${step && inputType === 'number' ? ` step="${step}"` : ''}${range}>`;
    const inp = td.querySelector('input');
    inp.focus();
    if (inp.select && inputType !== 'date') inp.select();
    inp.onkeydown = (ev) => {
      if (ev.key === 'Enter') { ev.preventDefault(); commit(inp.value); }
      if (ev.key === 'Escape') { committed = true; restoreCell(td, oldVal); }
    };
    inp.onblur = () => commit(inp.value);
  }
}

/* Put a cell back the way it was drawn: cells that hold a bar or a badge re-render from data,
   because their display is more than the stored value. */
function restoreCell(td, oldVal) {
  if (td.dataset.bar === '1') {
    reload();
    return;
  }
  td.innerHTML = oldDisplay(td, oldVal);
}

function oldDisplay(td, v) {
  if (v === '' || v == null) return '<span class="muted">—</span>';
  if (td.dataset.type === 'select') return esc(valLabel(v));
  return esc(v);
}

/* ---------------------------------------------------------- updates */

let updRetries = 0;
let updAnnounced = '';

async function refreshUpdateStatus() {
  try {
    state.update = await api('/api/update/status');
  } catch (e) {
    state.update = null;
  }
  renderUpdateSlot();
  /* announce a new release once per browser session, the check itself is automatic */
  if (state.update && state.update.update_available && state.update.latest) {
    const ver = String(state.update.latest.version);
    if (updAnnounced !== ver) {
      updAnnounced = ver;
      toast(t('upd.available', 'v' + ver), 'ok');
    }
  }
  /* the first automatic check runs a while after start-up: look again before giving up */
  if (state.update && state.update.enabled && !state.update.latest) {
    updRetries += 1;
    if (updRetries <= 2) {
      setTimeout(() => { if (state.me) refreshUpdateStatus(); }, updRetries === 1 ? 20000 : 60000);
    }
  }
  return state.update;
}

/* Top-bar prompt, drawn outside the routed actions so navigation never wipes it. */
function renderUpdateSlot() {
  const slot = $('#updateSlot');
  if (!slot) return;
  const u = state.update;
  const admin = !!(state.me && state.me.role === 'admin');
  if (!u || !u.update_available || !u.latest || !admin) {
    slot.innerHTML = '';
    return;
  }
  slot.innerHTML = `<button class="btn sm update" data-act="update-open">`
    + esc(t('upd.badge', 'v' + u.latest.version)) + '</button>';
}

function fmtWhen(iso) {
  if (!iso) return t('upd.never');
  const d = new Date(String(iso).replace(' ', 'T'));
  return isNaN(d.getTime()) ? String(iso) : d.toLocaleString(localeName());
}

function fmtBytes(n) {
  const v = Number(n) || 0;
  if (v <= 0) return '—';
  if (v >= 1073741824) return (v / 1073741824).toFixed(1) + ' GB';
  if (v >= 1048576) return (v / 1048576).toFixed(1) + ' MB';
  if (v >= 1024) return Math.round(v / 1024) + ' KB';
  return v + ' B';
}

/** Why an automatic update is impossible here, as an i18n key; empty when it can run. */
function updateBlocker(u, r) {
  if (!r) return 'upd.checkFailed';
  if (!u.runtime || u.runtime.mode === 'unsupported') return 'upd.manual';
  if (r.kind !== 'jar') return 'upd.noJar';
  if (!u.runtime.writable) return 'upd.notWritable';
  return '';
}

function openUpdateModal() {
  const u = state.update;
  if (!u || !u.latest) return;
  const r = u.latest;
  const admin = state.me.role === 'admin';
  const blocker = updateBlocker(u, r);
  /* the release page is only offered when the program cannot replace itself */
  const needPage = blocker === 'upd.noJar' || blocker === 'upd.manual' || r.kind !== 'jar';
  modalClosable = true;
  const root = $('#modalRoot');
  root.innerHTML = `
    <div class="modal-mask">
      <div class="modal wide">
        <h3>${esc(t('upd.title', r.version))}</h3>
        <div class="modal-bd">
          <div class="list-item"><span>${esc(t('upd.current'))}</span>
            <b style="margin-left:auto">v${esc(u.current)} → v${esc(r.version)}</b></div>
          <div class="list-item"><span>${esc(t('upd.published'))}</span>
            <span class="who" style="margin-left:auto">${esc(fmtWhen(r.published_at))}</span></div>
          <div class="list-item"><span>${esc(t('upd.size'))}</span>
            <span class="who" style="margin-left:auto">${esc(fmtBytes(r.asset_size))}</span></div>
          ${r.notes ? `<div style="margin-top:10px"><div class="hint">${esc(t('upd.notes'))}</div>
            <div class="upd-notes">${esc(r.notes)}</div></div>` : ''}
          <div class="hint" style="margin-top:10px${blocker ? ';color:var(--warn)' : ''}">
            ${esc(t(blocker || 'upd.startHint'))}</div>
          ${blocker ? '' : `<div class="hint">${esc(t('upd.whatHappens'))}</div>`}
        </div>
        <div class="modal-ft">
          <button type="button" class="btn" data-modal-close>${esc(t('common.cancel'))}</button>
          ${needPage ? `<a class="btn" href="${esc(r.page_url)}" target="_blank" rel="noopener">${esc(t('upd.openPage'))}</a>` : ''}
          ${admin && !blocker ? `<button type="button" class="btn primary" id="updStart">${esc(t('upd.start'))}</button>` : ''}
        </div>
      </div>
    </div>`;
  const mask = $('.modal-mask');
  $$('[data-modal-close]', mask).forEach((b) => b.onclick = closeModal);
  mask.addEventListener('mousedown', (e) => { if (e.target === mask) closeModal(); });
  const start = $('#updStart');
  if (start) start.onclick = () => startUpdate(r.version);
}

function showUpdateProgress(version) {
  const mask = $('.modal-mask');
  if (!mask) return;
  modalClosable = false;
  mask.innerHTML = `
    <div class="modal">
      <h3>${esc(t('upd.inProgress'))}</h3>
      <div class="modal-bd">
        <div class="upd-bar"><i id="updBar"></i></div>
        <div class="list-item" style="border:none">
          <span id="updState">${esc(t('upd.downloading'))}</span>
          <b id="updPct" style="margin-left:auto"></b></div>
        <div class="hint" id="updDetail">v${esc(version)}</div>
        <div class="hint" id="updHint">${esc(t('upd.startHint'))}</div>
      </div>
      <div class="modal-ft" id="updFoot"></div>
    </div>`;
}

/* A null percentage means "work in progress, exact share unknown" — the bar slides instead of
   claiming 100% while the file is still being checked, swapped or the service is starting. */
function setUpdateProgress(stateKey, percent, detail) {
  const bar = $('#updBar');
  const st = $('#updState');
  const pc = $('#updPct');
  const dt = $('#updDetail');
  if (bar) {
    bar.classList.toggle('indeterminate', percent == null);
    if (percent != null) bar.style.width = Math.max(0, Math.min(100, percent)) + '%';
    else bar.style.width = '';
  }
  if (st && stateKey) st.textContent = t(stateKey);
  if (pc) pc.textContent = percent == null ? '' : percent + '%';
  if (dt && detail) dt.textContent = detail;
}

function finishUpdate(ok, info) {
  const mask = $('.modal-mask');
  const title = mask ? mask.querySelector('h3') : null;
  const foot = $('#updFoot');
  if (ok) {
    if (title) title.textContent = t('upd.done', info);
    setUpdateProgress('upd.completed', 100, '');
    const dt = $('#updDetail');
    if (dt) dt.textContent = t('upd.doneHint');
    const hint = $('#updHint');
    if (hint) hint.textContent = '';
    const bar = $('#updBar');
    if (bar) bar.classList.add('done');
    if (foot) foot.innerHTML = `<button type="button" class="btn primary" id="updReload">`
      + esc(t('upd.reload')) + '</button>';
    const reloadBtn = $('#updReload');
    if (reloadBtn) reloadBtn.onclick = () => location.reload();
    modalClosable = true;
    /* the old session is gone with the old process: leave a note on the sign-in form */
    try { sessionStorage.setItem(UPD_DONE_KEY, String(info)); } catch (e) { /* private mode */ }
  } else {
    if (title) title.textContent = t('upd.failed');
    setUpdateProgress('upd.failed', 0, info || '');
    const hint = $('#updHint');
    if (hint) hint.textContent = '';
    const bar = $('#updBar');
    if (bar) bar.classList.add('bad');
    modalClosable = true;
    if (foot) foot.innerHTML = `<button type="button" class="btn" data-modal-close>`
      + esc(t('common.close')) + '</button>';
    const closeBtn = foot ? foot.querySelector('[data-modal-close]') : null;
    if (closeBtn) closeBtn.onclick = closeModal;
    toast(t('upd.failed'), 'err');
  }
}

async function startUpdate(version) {
  const startBtn = $('#updStart');
  if (startBtn) startBtn.disabled = true;
  try {
    await api('/api/update/apply', { method: 'POST', body: {} });
  } catch (e) {
    toast(e.message, 'err');
    if (startBtn) startBtn.disabled = false;
    return;
  }
  showUpdateProgress(version);
  pollUpdate(version);
}

/**
 * Follows the update to the end. The status endpoint answers while this build still runs;
 * once it stops, the public version endpoint tells us which build came back.
 */
async function pollUpdate(version) {
  const started = Date.now();
  let phase = 'apply';
  let down = false;
  let stale = 0;
  while (Date.now() - started < 8 * 60 * 1000) {
    await new Promise((r) => setTimeout(r, 1200));
    if (phase === 'apply') {
      try {
        const res = await fetch('/api/update/status', { credentials: 'same-origin', cache: 'no-store' });
        if (res.ok) {
          const s = await res.json();
          const p = s.progress || {};
          if (p.state === 'failed') { finishUpdate(false, p.message); return; }
          if (p.state === 'downloading') {
            setUpdateProgress('upd.downloading', p.percent || 0,
              fmtBytes(p.done) + ' / ' + fmtBytes(p.total));
          } else if (p.state === 'verifying') {
            setUpdateProgress('upd.verifying', null, fmtBytes(p.total));
          } else if (p.state === 'installing') {
            setUpdateProgress('upd.installing', null, '');
          } else if (p.state === 'restarting') {
            phase = 'restart';
            down = true;
            setUpdateProgress('upd.restarting', null, '');
          }
          continue;
        }
        phase = 'restart';
        down = true;
      } catch (e) {
        phase = 'restart';
        down = true;
      }
    }
    try {
      const res = await fetch('/api/auth/version', { credentials: 'same-origin', cache: 'no-store' });
      if (res.ok) {
        const v = await res.json();
        if (String(v.version) === String(version)) { finishUpdate(true, String(v.version)); return; }
        if (down) {
          stale += 1;
          if (stale >= 5) { finishUpdate(false, t('upd.restored')); return; }
        }
      }
    } catch (e) {
      down = true;
      setUpdateProgress('upd.restarting', null, '');
    }
  }
  finishUpdate(false, t('upd.timeoutHint'));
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

editableObserver.observe(document.body, { childList: true, subtree: true });
boot();
