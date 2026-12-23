-- PrjMngBOM SQLite schema (idempotent, safe to run on every start)
-- Stored dictionary values are English keys; Chinese labels live in dict.label_zh.

CREATE TABLE IF NOT EXISTS users (
    id            INTEGER PRIMARY KEY AUTOINCREMENT,
    username      TEXT UNIQUE NOT NULL,
    display_name  TEXT,
    pwd_hash      TEXT NOT NULL,
    role          TEXT NOT NULL DEFAULT 'editor',
    must_change   INTEGER NOT NULL DEFAULT 0,
    lang          TEXT DEFAULT 'en',
    created_at    TEXT,
    last_login    TEXT
);

CREATE TABLE IF NOT EXISTS projects (
    id          INTEGER PRIMARY KEY AUTOINCREMENT,
    code        TEXT,
    name        TEXT NOT NULL,
    customer    TEXT,
    owner       TEXT,
    status      TEXT DEFAULT 'In Progress',
    priority    TEXT DEFAULT 'Medium',
    start_date  TEXT,
    end_date    TEXT,
    act_start   TEXT,
    act_end     TEXT,
    budget      REAL DEFAULT 0,
    labor_rate  REAL DEFAULT 0,
    quote_price REAL DEFAULT 0,
    description TEXT,
    archived    INTEGER NOT NULL DEFAULT 0,
    prev_status TEXT,
    created_at  TEXT,
    updated_at  TEXT
);

CREATE TABLE IF NOT EXISTS tasks (
    id          INTEGER PRIMARY KEY AUTOINCREMENT,
    project_id  INTEGER NOT NULL REFERENCES projects(id) ON DELETE CASCADE,
    phase       TEXT DEFAULT 'Ungrouped',
    name        TEXT NOT NULL,
    assignee    TEXT,
    status      TEXT DEFAULT 'To Do',
    priority    TEXT DEFAULT 'Medium',
    plan_start  TEXT,
    plan_end    TEXT,
    act_start   TEXT,
    done_at     TEXT,
    est_hours   REAL DEFAULT 0,
    act_hours   REAL DEFAULT 0,
    progress    INTEGER DEFAULT 0,
    notes       TEXT,
    sort_order  INTEGER DEFAULT 0,
    created_at  TEXT,
    updated_at  TEXT
);
CREATE INDEX IF NOT EXISTS idx_tasks_project ON tasks(project_id);
CREATE INDEX IF NOT EXISTS idx_tasks_status ON tasks(status);

-- Milestones: design review / prototyping / arrival / integration / delivery / acceptance / payment
CREATE TABLE IF NOT EXISTS milestones (
    id          INTEGER PRIMARY KEY AUTOINCREMENT,
    project_id  INTEGER NOT NULL REFERENCES projects(id) ON DELETE CASCADE,
    name        TEXT NOT NULL,
    kind        TEXT DEFAULT 'Other',
    plan_date   TEXT,
    actual_date TEXT,
    status      TEXT DEFAULT 'Not Started',
    owner       TEXT,
    notes       TEXT,
    sort_order  INTEGER DEFAULT 0,
    created_at  TEXT,
    updated_at  TEXT
);
CREATE INDEX IF NOT EXISTS idx_milestones_project ON milestones(project_id);

CREATE TABLE IF NOT EXISTS bom_items (
    id              INTEGER PRIMARY KEY AUTOINCREMENT,
    project_id      INTEGER NOT NULL REFERENCES projects(id) ON DELETE CASCADE,
    code            TEXT,
    name            TEXT NOT NULL,
    spec            TEXT,
    category        TEXT DEFAULT 'Other',
    brand           TEXT,
    qty             REAL DEFAULT 1,
    unit            TEXT DEFAULT 'pcs',
    unit_price      REAL DEFAULT 0,
    supplier        TEXT,
    purchase_status TEXT DEFAULT 'To Quote',
    lead_days       INTEGER DEFAULT 0,
    quote_date      TEXT,
    notes           TEXT,
    sort_order      INTEGER DEFAULT 0,
    created_at      TEXT,
    updated_at      TEXT
);
CREATE INDEX IF NOT EXISTS idx_bom_project ON bom_items(project_id);
CREATE INDEX IF NOT EXISTS idx_bom_category ON bom_items(category);

-- value = stable English key used by data and the API; label_zh = Chinese display label
CREATE TABLE IF NOT EXISTS dict (
    kind       TEXT NOT NULL,
    value      TEXT NOT NULL,
    label_zh   TEXT,
    sort_order INTEGER DEFAULT 0,
    PRIMARY KEY (kind, value)
);

CREATE TABLE IF NOT EXISTS activity (
    id        INTEGER PRIMARY KEY AUTOINCREMENT,
    ts        TEXT,
    username  TEXT,
    action    TEXT,
    entity    TEXT,
    entity_id INTEGER,
    detail    TEXT
);
CREATE INDEX IF NOT EXISTS idx_activity_ts ON activity(ts);

CREATE TABLE IF NOT EXISTS settings (
    key   TEXT PRIMARY KEY,
    value TEXT
);

CREATE VIEW IF NOT EXISTS v_project_cost AS
SELECT p.id AS project_id,
       COALESCE((SELECT SUM(b.qty * b.unit_price) FROM bom_items b WHERE b.project_id = p.id), 0) AS material_cost,
       COALESCE((SELECT SUM(t.act_hours) FROM tasks t WHERE t.project_id = p.id), 0) AS act_hours,
       COALESCE((SELECT SUM(t.est_hours) FROM tasks t WHERE t.project_id = p.id), 0) AS est_hours,
       COALESCE((SELECT COUNT(*) FROM bom_items b WHERE b.project_id = p.id), 0) AS bom_count,
       COALESCE((SELECT COUNT(*) FROM tasks t WHERE t.project_id = p.id), 0) AS task_count,
       COALESCE((SELECT COUNT(*) FROM tasks t WHERE t.project_id = p.id
                 AND t.status <> 'Done' AND COALESCE(t.plan_end, '') <> ''
                 AND t.plan_end < date('now', 'localtime')), 0) AS overdue_tasks
FROM projects p;
