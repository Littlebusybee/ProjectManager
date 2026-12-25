# Changelog

The format follows [Keep a Changelog](https://keepachangelog.com/en/1.1.0/), and version numbers follow semantic versioning.

## [1.2.6] - 2026-12-24

### Added

- **Archived projects leave the active views**: once a project is archived, its tasks, milestones and BOM rows stop appearing in the task list, the BOM list, the dashboard and the cost analysis, and no longer count towards open tasks or material totals. Both lists carry an "include archived" toggle for looking back; the archived project's own detail page (overview / plan / tasks / BOM) stays complete
- **Manual task ordering**: the task list is ordered by project and then by hand, so one project's tasks always sit together; each row moves with ↑↓. In the project detail the ↑↓ moves a task inside its phase; on the global task page it can cross phases. A new task is appended to the end of its project instead of being inserted first
- **Editable task phase**: the phase in a task row opens an inline dropdown (both on the task page and in the project detail), and the table regroups as soon as it changes; the create form offers the same choice

### Online update (headline of this release)

- An installed instance discovers new releases on its own and upgrades with one click from the page, without logging in to the server
  - Checking is fully automatic (25 s after start-up, then hourly, cached for 10 minutes) and there is **no** "check now" button; a freshly found release produces one toast per browser session
  - An administrator sees "Update vX.Y.Z" in the top bar, and the **System update** card at the bottom of Settings gives the current and newest version, the check time, the download size and the release notes
  - **One release host per build**: a build only asks the site it was published on, so a GitHub package updates from GitHub only — the "update channel" selector is gone
  - "Download and update" makes the service download the jar, verify its SHA-256, confirm `Main-Class` is the Spring Boot loader, back up the old jar, swap it in and restart; when the new build does not answer within two minutes the previous jar is restored and the reason is recorded
  - A scheduled task is restarted with `schtasks /run`; a bare process is restarted from the command line recorded at start-up, `-D` options included
  - The outcome is written to `update/last-result.json` and `update/update.log` in the data directory, and the Settings card shows the last result
  - The restart replaces the process, so the session ends: the page says "Updated to vX.Y.Z" and the sign-in form keeps the notice

### Endpoints

- `GET /api/auth/version`: public, returns `{version}`, so the page can confirm the new build answered after a restart
- `GET /api/update/status`: current version, enabled flag, newest release, download progress, last result (plus the release-source and runtime fields the page no longer shows)
- `POST /api/update/apply`: run the update, administrator only (there is **no** manual check endpoint; checking belongs to the service)

### Fixed

- **Startup crashed when the data directory did not exist**: SQLite does not create parent folders, so `--pmb.data-dir` (or `PMB_DATA_DIR`) pointing at a folder that was not there yet failed with `path to '...\prjmngbom.db' does not exist`. The directory (including nested levels) is now created during startup. The installer and the script always created it; the affected case was Option A pointing at a fresh path
- **The app icon read as "PI"**: the letter P carried an extra vertical stroke that merged with the P at small sizes. It is now a single P, applied to the web favicon, the sign-in and sidebar logo, and the installer and shortcut icons
- **The docs described the two Windows installs as alternatives to a service**: the Option D heading read "run the installer, or install it as a background service", which suggested the service was optional. On Windows there is only one shape — a background service; the installer and the command-line script are two entry points to it. A comparison table now lists the service name, program location, data directory and uninstall path of each, and warns that the two must not coexist on one machine
- **The restart command line lost its parameters**: `ProcessHandle.Info.arguments()` returns empty on Windows, so restarting from it dropped `-Dpmb.update.*`, `-Dlogging.file.name` and friends (a test process ended up asking the real host instead of the configured mirror). The line is now rebuilt from `ManagementFactory.getRuntimeMXBean().getInputArguments()` plus `-jar <jar>`, quoting arguments that contain spaces
- **Rollback waited the full two minutes**: the old code only polled, so a dead process still cost the whole timeout. The new process id is recorded and the rollback starts the moment it exits (measured: 141 s down to 18 s)
- **100% was shown before the update had finished**: verification, swap and restart are not measurable, and jumping to 100 looked like completion. Those phases now show a sliding stripe without a number, and 100% appears only when the new build answers
- **"Updated to vv1.2.8" had a double v**: the result row and the completion notice both added a prefix
- **Redundant internals in the update card and dialog**: no release host and no runtime shape are shown; the release-page button is only offered when a release can only be installed by hand
- **The release page link was not filled in**: the `%s` in the `-Dpmb.update.page` template was left as is, so the dialog pointed at an address containing `%s`

### Notes

- Manual ordering endpoint: `POST /api/tasks/{id}/move` with `{"dir":"up|down","same_phase":true|false}`; returns `moved=false` at the edge
- List endpoints accept `include_archived=0|1` (default 0); an explicit `project_id` query is not filtered by the archive rule
- The release must carry a `.jar` asset to be applied automatically (a matching `.sha256` is verified when present); an installer-only release is linked instead
- Only an administrator can trigger an update; a read-only program folder, or Linux / macOS without a task entry point, only produces a notice
- A mirror or a test feed can be used with `-Dpmb.update.api` (plus `-Dpmb.update.host` and `-Dpmb.update.page`)

### Compatibility and documentation

- README "Quick Start" gained a table that places the four options: **Option A is a foreground run** (closing the window stops it, no boot start), **B / C / D install a service**; Option A is labelled as debug/trial use
- Windows support is stated as **Windows 10 1607+ / Windows 11**; the verification machine is Windows 10 Pro 22H2 build 19045, and earlier "Windows 11" labels in the log were corrected
- The three deployment scripts (`setup-service.ps1`, `uninstall-service.ps1`, `install-task.ps1`) parse under Windows PowerShell 5.1, so Windows 10 needs no PowerShell 7
- The installer bundles the trimmed JRE and `msvcp140 / vcruntime140 / ucrtbase`; a clean Windows 10 machine needs neither Java nor the VC++ redistributable
- The installer executable is not committed to git; it ships as a Release asset (`dist/ProjectManager-Setup-<version>.exe` is a local build product)
- The installer is split into a body plus optional variants: `ProjectManager.iss` carries everything and defaults its project links to this repository, while a small `ProjectManager-<name>.iss` overrides only `MyAppURL` and `OutputSuffix` to produce `ProjectManager-Setup-<version>-<name>.exe` for another mirror. `build.ps1` discovers variants automatically (`-Variant main` builds only the body), and every build shares the same AppId, service name, paths and data directory, so any build upgrades any other
- **Coming from 1.2.5 or older**: those builds cannot update themselves, so run this setup once over the old install (the data directory and the current password are kept); from 1.2.6 on, later versions arrive through "Download and update" in the page

## [1.2.5] - 2026-12-24

### Fixed

- **The bootstrap password could be bypassed**: the forced change used to be a UI-only prompt, so `admin123` still read data through the API. The server now answers only the account endpoints (password, language, sign-out, `me`) plus dictionary reads; everything else returns 403 "Change the bootstrap password before using the system"
- **Read-only accounts could not change their own password**: the read-only guard blocked every write, including the user's own password and language. Personal account actions are now allowed; writing business data stays blocked
- **Bulk completion left the progress bar behind**: bulk "Done" wrote the finish date but never set the progress to 100%, unlike a single edit; it now does
- **Unknown endpoints returned 500**: a non-existent `/api/...` path surfaced as a missing static resource, logging a stack trace and answering 500; it now returns 404
- **Bad path or query parameters returned 500**: `/api/projects/abc` answers 400 "Invalid request parameter" instead of looking like a server fault
- **Project dates were not validated**: plan and actual windows could run backwards; both are now checked like tasks, including partial updates merged with stored dates
- **The archive flag could be broken by an ordinary edit**: project create/update no longer accept `archived` or `prev_status`; archiving is owned by the archive action and the status change
- **Cost statistics failed on PostgreSQL**: the supplier and category groupings mixed the `SELECT` expression with a bare `GROUP BY` column, which PostgreSQL rejects and SQLite tolerates; both now use the same expression
- **A CSV overwrite import could lose data**: replace mode deleted first and inserted without a transaction; the whole import now runs in one
- **The last administrator could be demoted or deleted**: at least one administrator must remain
- **Any account could edit the dictionary**: global configuration writes are administrator-only, and the UI hides the controls accordingly
- **Dashboard counters disagreed**: projects and budgets excluded archived rows while tasks, materials and milestones included them, so archived projects kept "open tasks"; all counters now exclude archived projects
- **The data directory flag did not work**: `--pmb.data-dir` was ignored because the data source only honoured `PMB_DATA_DIR`, and the settings page could show a path that was not in use; both now work and point at the same place
- **Login failure records were unbounded**: the per-IP queue never shrank and spoofed sources could grow it forever; stale entries are now pruned past a threshold
- **The database path was visible to every account**: the settings page exposes the file path and the raw settings table to administrators only
- **The SQLite view used UTC for "today"**: `v_project_cost` treated early morning (UTC+8) as the previous day; it now uses the local date, and new databases get it directly
- **New databases lacked `prev_status`**: the column is now part of the schema instead of relying on a startup `ALTER TABLE`

### Documentation

- README "route D" explains the two ways to obtain `pmb.jar`, and `deploy/windows/README.md` carries the same note
- The installer wizard is bilingual: Chinese systems get Chinese text, everything else English, from one `ProjectManager.iss`

## [1.2.4] - 2026-12-23

### Fixed

- **Archived projects were not found by the status filter**: archiving used to set `archived = 1` only and left the status at In Progress, while the status filter has an Archived entry, so the two could never match
  - Archiving now also moves the status to Archived and remembers the previous one (new column `projects.prev_status`); restoring gives that status back instead of always falling back to In Progress
  - Picking the Archived status shows archived projects directly, no need to tick "Show archived" first
  - Setting the status to Archived in the project form is the same as archiving, and any other status un-archives it, so the two fields can no longer disagree
  - Existing databases are aligned on startup: rows with the flag but a different status get the status and keep the old value, rows with the status but no flag are restored; idempotent
  - The toast after archiving now explains where the project went (tick "Show archived", or pick the Archived status) instead of letting it disappear silently

## [1.2.3] - 2026-12-23

### Fixed

- **Planned hours against the planned window**: a plan whose start and finish are the same day can no longer carry 30 h of effort
  - Save-time validation: when `planned hours > planned days × 24 h` the request returns 400 and the message states the hours, the days and the allowed maximum, mirroring the v1.2.2 actual-hours rule
  - Existing rows are capped the same way on startup, with a log line per row (`task N planned hours capped from 30.0 h to 24.0 h (1 day(s))`); the actual window is still checked in the same pass, and both steps stay idempotent

## [1.2.2] - 2026-12-23

### Fixed

- **Contradictory actual hours**: a task whose actual start and actual finish fall on the same day can no longer store 30 h of work
  - Save-time validation: when `actual hours > actual days × 24 h` the request returns 400 and the message states the hours, the days and the allowed maximum, so the user fixes the dates or the hours
  - Existing rows are capped at that maximum on startup and logged one by one (e.g. `hours migration: task 2 capped from 30.0 h to 24.0 h (1 day(s))`); the step is idempotent
  - The ⚠ badge in the Actual Days column stays, so a heavy single-day load is still visible

## [1.2.1] - 2026-12-23

### Fixed

- **Chinese leftovers in the English UI**: three values written before 1.2.0 were not covered by the language switch. They are cleaned on startup, and each step is idempotent
  - Demo project: name, customer, owner and description plus 5 tasks, 5 milestones and 6 BOM rows translated to English; only rows whose text still matches the original seed are touched, so anything the user edited stays as it is
  - The built-in `admin` account now shows `Administrator`; its previous Chinese display name is rewritten on startup
  - Audit actions stored in the old Chinese form (23 kinds: sign-in, task update, task creation, settings change, password change, project archive and so on) are normalised to English keys, historical rows included; the bulk detail is rewritten from a Chinese row count to `N rows`

### Added

- **Recent Activity follows the interface language**: action names go through `tAct()` and the translation table, so the English UI shows `Sign in` while the Chinese UI shows its own wording. Before this, the Chinese UI displayed the stored English string
- **Currency symbol follows the language**: `¥` in Chinese, `$` in English, across the dashboard, project detail, task and BOM totals and the cost analysis summary (20 places); amounts are never converted
- CSV import accepts `$` and `USD` prefixes besides `¥`, `CNY` and the Chinese word for yuan

## [1.2.0] - 2026-12-23

### Added

- **Bilingual UI (English / Chinese)**: 400+ translation keys in `src/main/resources/static/i18n.js`, switched instantly by a button at the bottom of the sidebar without a reload
- **Per-user language preference**: new `users.lang` column plus `POST /api/auth/lang`; the choice is restored on the next sign-in and mirrored into `localStorage`
- **Localised API messages**: Spring `MessageSource` with `messages.properties` (English) and `messages_zh.properties` (Chinese), resolved from `Accept-Language`; a request without that header is answered in English
- **Bilingual dictionary labels**: the `dict` table gained a `label_zh` column, so stored values stay stable English keys while the UI shows the Chinese display name (user-added entries fall back to the key)
- **Bilingual CSV**: the template and export follow the request language, and the importer accepts 23 Chinese header aliases alongside the English ones, so older spreadsheets keep importing
- **Version reported from the build**: `pmb.version` is injected by Maven resource filtering, so `/api/settings` no longer shows a hand-written number

### Changed

- **Stored values are now English everywhere**: status, priority, phase, BOM category, purchase status and units are persisted as `Done` / `In Progress` / `To Do` / `High` / `Assembly` / `Electronics` / `pcs` and so on; Chinese is applied at the presentation layer only
- Frontend split into `i18n.js`, `views.js` and `app.js` instead of a single `app.js`
- All source comments, deployment scripts and documentation rewritten in English
- Version `1.1.1` → `1.2.0`

### Compatibility

- Old databases migrate automatically at startup in three steps: `ALTER TABLE dict ADD COLUMN label_zh`, `ALTER TABLE users ADD COLUMN lang`, and a rewrite of 82 dictionary rows from Chinese values to English keys. Row counts are unchanged and no data is lost
- The API stays backward compatible; `POST /api/auth/password` is the documented way to change a password

### Fixed

- Requests that carried no `Accept-Language` header were answered in the JVM's default language instead of English; the locale is now read explicitly from the HTTP header, with an `AcceptHeaderLocaleResolver` defaulting to English

## [1.1.1] - 2026-12-23

### Added

- **Manual actual finish date on tasks**: the field is available in the create form and editable in place in the task table, so back-filling historical work no longer forces a "finished today" entry
- **Actual duration column**: days from actual start to actual finish, both inclusive; when logged hours exceed duration × 24 h per person-day the cell shows an amber warning badge with the per-person comparison on hover, catching contradictions such as "1 day but 30 h"
- **Late completion distinguished from on-time completion**: a 100% bar is no longer always green; delivery after the planned deadline turns amber and states "finished N days late", and Gantt bars follow suit via `.gantt-bar.done-late`
- **Editable milestones**: every milestone row has an Edit button opening a pre-filled form for name, kind, status, planned/actual dates, owner and notes (previously only a double-click on the cell, which was easy to miss)

### Fixed

- Completed tasks could not accept a historical finish date, so the date was always stamped as today, which was the origin of "actual start equals actual finish, yet 30 h were logged"
- Every 100% progress bar was green, making late and on-time delivery visually identical
- The plan page's actual-progress KPI reported "100% elapsed, 0 points ahead" for a project delivered late; it now states "all done, delivered N days late"

### Changed

- API: `PUT /api/tasks/{id}` and `POST /api/tasks` accept `done_at`, which the `FIELDS` whitelist previously filtered out
- Validation: `plan_end < plan_start` and `done_at < act_start` return 400 with both concrete dates; a single-field PUT is merged with the stored row before validation

## [1.1.0] - 2026-12-23

### Added

- **Project plan view** (project detail → plan): a Gantt timeline plus a milestone list, implemented with plain CSS absolute positioning and no chart library
  - Bars carry a progress fill, today is drawn as a red line, and milestone diamonds are coloured by status (not started / in progress / achieved / overdue)
  - The milestone list shows planned date, actual date and variance in days; "achieve" stamps today's date
- **Milestones**: a `milestones` table with full CRUD (`/api/milestones`) covering design review, prototype, goods arrival, integration, shipment, acceptance and payment
- **Schedule health**: eight states derived from elapsed share vs. actual progress (ahead / on track / slipping / severely late / overdue / finished late / finished on time / unscheduled) with planned days, elapsed days, remaining days, overdue days and lag in percentage points
- **Effort-weighted project progress**: `Σ(estimated hours × task progress) ÷ Σ(estimated hours)`, falling back to a task-count average when no estimates exist; the API also returns `progress_by_count` for comparison
- **Task scheduling fields**: planned start, planned end, duration, actual start, actual finish; the task table grew from 11 to 14 columns and the global task ledger to 15
- Dashboard card for milestones achieved vs. overdue

### Fixed

- The task actual-finish column was always empty because `done_at` was missing from `TaskRepo.FIELDS` and from `insert()`; the column was added and seed data back-filled
- Old databases did not back-fill finish dates; `DataInitializer.migrate()` now back-fills `done_at` from `plan_end` (or today) for every row whose legacy status meant "Done" and whose `done_at` is empty
- The white percentage text inside Gantt bars was unreadable on a light grey fill; it is now a white capsule
- The health badge read "severely late · 8 days left", which was misleading; it now shows the lag in points
- The milestone variance column was computed as `today - plan_date`, marking future milestones as overdue; it now uses `actual - plan` when an actual date exists and otherwise shows how many days behind schedule the milestone is

### Changed

- README restructured with a technology table, naming note, security design and verification log
- Version `1.0.0` → `1.1.0`; the artifact is still `pmb.jar` (`finalName` is fixed)

### Compatibility

- Old databases migrate at startup: `ALTER TABLE` adds `act_start` / `act_end` / `done_at`, and the `milestones` table is created; no manual SQL
- The API is backward compatible; existing `/api/projects`, `/api/tasks` and `/api/bom` behaviour is unchanged

## [1.0.0] - 2026-12-20

### Added

- Project management: code, customer, owner, planned range, actual start/finish, budget, quote, labour rate; automatic material cost, labour cost, total cost and budget usage
- Task management: grouping by phase, status and priority, owner, planned/actual hours, progress, overdue highlighting, bulk status change
- BOM: 14 fields per line, automatic subtotal and total, bulk purchase-status change, CSV import/export with templates, in-place cell editing
- Cost analysis by category, supplier, project and purchase status
- Dashboard: KPI cards, cost composition, top projects by cost, recent activity
- Settings: users with three roles (admin / editor / viewer), data dictionary, system title, audit log, online backup download
- Two database backends: SQLite (default, zero external dependency) and PostgreSQL, with idempotent DDL at startup
- Four deployment paths: single jar, Docker Compose, one-command Linux systemd script, Windows Task Scheduler service
- Security baseline: BCrypt passwords, server-side sessions, login rate limiting, fully parameterised SQL, CSP, CSRF checks, role interception
