# ProjectManager · Project & BOM Cost Management

A self-hosted, single-jar project management and BOM (bill of materials) costing system. It follows Kanboard's spirit but **drops the kanban board**, keeping only what engineering and manufacturing work actually needs: schedules, milestones, real progress, and material cost roll-ups.

- **Zero-build frontend**: plain HTML/CSS/JS, no CDN, no npm, works fully offline on an intranet
- **Single-file deployment**: `java -jar pmb.jar`, roughly 110–180 MB resident
- **Two database backends**: SQLite (default, no external dependency) or PostgreSQL (concurrent users, off-site standby)
- **Bilingual UI**: English and Chinese, switchable at runtime; the API answers in the caller's language too

| Item | Value |
| --- | --- |
| Current version | 1.2.6 (bilingual, with online update) |
| Language / runtime | Java 17+ (JRE is enough, no JDK needed) |
| Framework | Spring Boot 3.4.5 + Spring JDBC (hand-written SQL, no JPA/MyBatis) |
| Database | SQLite 3.47 (default) / PostgreSQL 12+ |
| Frontend | Plain HTML + CSS + JavaScript, no build step |
| License | MIT |

> Naming: the repository is `ProjectManager`; internal identifiers stay `PrjMngBOM` (package `com.bcb.pmb`, artifact `pmb.jar`, data directory `pmb`).

> Since v1.2.1: Recent Activity is rendered through `tAct()`, so action names follow the interface language; the currency symbol follows it too (`¥` in Chinese, `$` in English, no conversion); Chinese demo data, the admin display name and audit actions written before 1.2.0 are translated to English on startup.

> Since v1.2.2: actual hours may not exceed actual days × 24 h; a save that exceeds it returns 400 with the allowed maximum, and existing rows beyond it are capped on startup with a log line.

> Since v1.2.3: planned hours obey the same rule (`planned hours ≤ planned days × 24 h`), so a plan squeezed into a single day cannot carry 30 h; both windows are capped on startup.

> Since v1.2.4: archiving and the project status move together. Archiving sets the status to Archived and keeps the previous one, restoring brings it back, and picking the Archived status in the filter lists archived projects directly.

> Since v1.2.5: the bootstrap password is enforced server-side — until it is changed only the account endpoints and dictionary reads answer, so `admin123` can no longer be used to read data. Read-only accounts may still change their own password and language. Bulk-completing tasks sets the progress to 100%, project dates are validated, unknown paths return 404 instead of 500, CSV overwrite imports run in one transaction, at least one administrator is always kept, the data directory flag and variable now agree, and the dashboard task and material counters follow the same archived-project rule as the project counter.

> Since v1.2.6: an archived project takes its tasks, milestones and BOM rows out of the task list, the BOM list, the dashboard and the cost analysis (both lists carry an "include archived" toggle for history, and the archived project's own detail page stays complete). Tasks are ordered by project and then by hand, so one project's tasks stay together, with ↑↓ to move a row; a new task is appended at the end of its project. The task phase is editable from the list with an inline dropdown. A data directory that does not exist yet is created on startup instead of failing. The app icon is now a single **P** (the old mark had an extra stroke that read as "PI" at small sizes). The same release adds the **online update**: an installed instance finds a new release by itself (automatic check, no "check now" button) and the page offers a one-click download, verify, swap and restart, rolling back when the new build does not answer. Every build updates only from the site it was published on — a GitHub build never asks any other host. See "3. Configuration · Online update".

**Contents**: Features · Quick Start · Configuration (incl. online update) · Backup & Restore · Security · Layout · API · Verification Log · FAQ · Contributing & License

---

## 1. Features

| Module | Capability |
| --- | --- |
| Dashboard | Active projects, open tasks (overdue highlighted in red), milestone attainment, material cost total, total cost vs. budget; cost composition bars, top projects by cost, recent activity |
| Projects | Create/edit/archive/delete; code, customer, owner, planned range, **actual start/finish**, budget, quote, labour rate (CNY/hour); auto-computed material cost, labour cost, total cost, budget usage, **effort-weighted actual progress**, schedule health |
| Project plan | **Gantt timeline** (bars with progress fill, today line, milestone diamonds coloured by status; **on-time = green, late but done = amber, overdue and open = red outline**); **milestone list** (design review / prototype / delivery of goods / integration / shipment / acceptance / payment) with planned vs. actual dates, variance in days, one-click "achieve", per-row edit |
| Tasks | Grouped by phase (requirements/design/procurement/assembly/commissioning/delivery), **phase editable inline from the list**; status, priority, owner, **planned range, duration, actual start, actual finish, actual duration**, planned and actual hours, progress; **ordered by project, then by hand, with ↑↓ to move a row**; overdue highlighting; **finish date editable in place**; **late delivery turns the bar amber and states the number of days late**; **more than 24 h of work per person per day raises a ⚠ data check**; bulk status change |
| BOM | Code, name, spec, category, brand, quantity, unit, unit price (tax included), supplier, purchase status, lead time, quote date, notes; auto subtotal and total; bulk purchase-status change; CSV import/export with templates; in-place cell editing |
| Cost analysis | Amount, line count and share grouped by category / supplier / project / purchase status |
| Settings | Users and roles (admin / editor / viewer), data dictionary, system title, audit log, database backup download |
| Language | Per-user preference stored in `localStorage` and in the `users.lang` column; one button in the sidebar switches the whole UI instantly |

Cost model: **total cost = sum of BOM subtotals + actual hours × labour rate**; budget usage = total cost ÷ budget.

Progress model (since v1.1):

- **Task progress** = status + manually entered percentage (marking "Done" forces 100% and stamps the finish date; switching to "In Progress" fills the actual start date)
- **Project actual progress** = Σ(estimated hours × task progress) ÷ Σ(estimated hours), falling back to a task-count average when no estimates exist (the API also returns `progress_by_count` for comparison)
- **Schedule health** = elapsed share vs. progress: ahead / on track / slipping / severely late / overdue / finished late / finished on time / unscheduled, with remaining days, overdue days and lag in percentage points

---

## 2. Quick Start

All four options run the **same jar**; they differ only in who starts it and whether it comes back by itself:

| Option | Use it for | Process shape | Starts at boot | Prerequisites |
| --- | --- | --- | --- | --- |
| **A** run locally | trying it out, development, a quick look | **foreground process**: closing the window or `Ctrl+C` stops it | no | JDK 17 + Maven (you build the jar) |
| **B** Docker | a server, isolated environment | long-running container (`restart: unless-stopped`) | yes | Docker |
| **C** Linux + systemd | bare-metal Linux | systemd service | yes | JRE 17 |
| **D** Windows installer / script | everyday use on a Windows machine | scheduled task running as SYSTEM | yes | the installer needs nothing; the script needs JRE 17 |

In one line: **A is "start it by hand and look", B / C / D are "install it as a service"**. Data directory, port and API behave identically in all four.

### Option A: run locally (build once)

Requires JDK 17+ and Maven 3.8+.

```bash
mvn -DskipTests package
java -jar target/pmb.jar          # or ./start.sh / start.bat
```

> Option A **registers no service and does not start at boot**: closing the console window stops it. It is meant for debugging and quick trials; for everyday use go to Option D (Windows) or B / C (server) — the data directory carries over unchanged.

Open <http://127.0.0.1:8080>. Default account **admin / admin123**; the first login forces a password change.

### Option B: Docker (recommended on a server)

```bash
# SQLite (default)
docker compose up -d --build

# PostgreSQL
PMB_PG_PASS='choose-a-strong-one' docker compose --profile pg up -d --build
```

- Listens on `127.0.0.1:8080` only; put nginx in front for public access (see `deploy/nginx.conf`)
- Data lives in `./data` and survives container removal
- To expose it directly, change the compose port mapping to `"8080:8080"`

### Option C: Linux + systemd (bare metal, lowest memory)

**One command** (Ubuntu / Debian / CentOS / Rocky; creates the user, writes the unit, opens the firewall, runs a health check):

```bash
sudo apt update && sudo apt install -y openjdk-17-jre-headless
sudo ./deploy/install-linux.sh --jar target/pmb.jar
```

Common flags:

| Flag | Effect |
| --- | --- |
| `--port 9090` | Change the port (default 8080; the script warns if it is taken) |
| `--host 127.0.0.1` | Loopback only, for use behind nginx (default `0.0.0.0`) |
| `--xmx 512m` | Heap ceiling (default 320m, fine on a 4 GB box) |
| `--no-demo` | Create an empty database without sample data |
| `--profile postgres --pg-url ... --pg-user ... --pg-pass ...` | Switch to PostgreSQL |
| `--uninstall` / `--uninstall --remove-data` | Remove the service (keeping or deleting data) |

The script is idempotent: to upgrade, run it again with the new jar and the data directory is untouched.

Manual install works too:

```bash
sudo useradd -r -s /usr/sbin/nologin pmb
sudo mkdir -p /opt/pmb /var/lib/pmb; sudo chown pmb:pmb /var/lib/pmb
sudo cp target/pmb.jar /opt/pmb/; sudo cp deploy/pmb.service /etc/systemd/system/
sudo systemctl daemon-reload && sudo systemctl enable --now pmb
journalctl -u pmb -f
```

The unit is already hardened: it may write only to `/var/lib/pmb` (`ProtectSystem=strict`), with `NoNewPrivileges` and `PrivateTmp` enabled.

### Option D: Windows (installed as a background service — two entry points, pick one)

On Windows there is only **one shape**: a **background service** — a scheduled task that runs as SYSTEM, starts at boot and retries every minute if it crashes. The two entries below produce the **same kind of service**; they differ only in the tool used, so **pick one and don't run both**:

- **Entry 1 · the installer**: use this when you have the setup executable. Nothing needs to be installed on the target machine, not even Java.
- **Entry 2 · the script**: use this when you only have the source tree or a jar. A JRE 17+ must be present on the target machine.

**Entry 1: the installer.** Run `ProjectManager-Setup-<version>.exe` (the executable is never committed to git; it ships as a **Release** asset, and local builds land in `dist/`). Accept the UAC prompt, choose the port and the administrator password in the wizard, and it finishes in about 30 seconds. The bundled trimmed JRE means the target machine needs **no Java and no command line**; the setup registers the boot-time service and opens the firewall for you. Details: [`deploy/windows/installer/README.md`](deploy/windows/installer/README.md).

`ProjectManager.iss` is the shared installer body, and its project links default to this repository. A variant is a tiny `ProjectManager-<name>.iss` beside it that overrides only `MyAppURL` and `OutputSuffix`, producing `ProjectManager-Setup-<version>-<name>.exe` — useful when the same source is published on another mirror. Every build shares the same AppId, service name, paths and data directory, so any one upgrades any other. `build.ps1` discovers variants automatically; `-Variant main` builds only the body.

**System requirements (identical for both entries)**:

- **Windows 10 1607 or newer, or Windows 10 22H2 (19045)**, 64-bit (developed and verified on **Windows 10 Pro 22H2, build 19045**); Windows 7 / 8.1 are not supported (neither Inno Setup 6 nor JRE 17 supports them)
- Only the built-in **Windows PowerShell 5.1** (`C:\Windows\System32\WindowsPowerShell\v1.0`) — PowerShell 7 is not required; all three deployment scripts are validated against 5.1 syntax
- The installer bundles the trimmed JRE plus `msvcp140 / vcruntime140 / ucrtbase`, so **no separate Java install and no VC++ redistributable** are needed
- The service is registered through the built-in Task Scheduler (SYSTEM account, start at boot) — no WinSW / NSSM

**Entry 2: the script.** The only prerequisite is a **JRE 17+** (17/21/23 all work; no JDK):

```powershell
winget install EclipseAdoptium.Temurin.17.JRE
```

Then open PowerShell **as administrator**:

```powershell
cd '<project folder>\deploy\windows'
powershell -ExecutionPolicy Bypass -File .\install-task.ps1
```

The service starts at boot, runs as SYSTEM in the background, retries every minute if it crashes, and opens the firewall automatically. When the script finishes, open <http://127.0.0.1:8080>. No third-party components are involved (the built-in Task Scheduler is used instead of WinSW/NSSM). Details: [`deploy/windows/README.md`](deploy/windows/README.md).

**The two entries are two separate installations — don't keep both on one machine.** Both listen on 8080 by default:

| | Entry 1 · installer | Entry 2 · script |
| --- | --- | --- |
| Service name (Task Scheduler) | `ProjectManager` | `PrjMngBOM` |
| Program location | `C:\Program Files\ProjectManager` | `C:\ProgramData\pmb\pmb.jar` |
| Data directory | `C:\ProgramData\ProjectManager\data` | `C:\ProgramData\pmb\data` |
| Uninstall | Programs and Features | `uninstall-task.ps1` (keeps data unless `-RemoveData`) |
| Prerequisites | none (bundled JRE) | JRE 17+ plus the source tree or a jar |

To switch from one to the other: uninstall the old one, install the new one, then copy `prjmngbom.db` from the old data directory into the new one (the schemas are identical).

**Upgrade (entry 1 · installer)**: just run the newer setup over the old one. The wizard stops the old service, replaces the program and keeps `C:\ProgramData\ProjectManager\data`; an older database migrates itself on startup.

**Coming from 1.2.5 or older to 1.2.6**: those builds cannot update themselves, so run the new setup once over the old install (your data and password are kept). From 1.2.6 on, later versions arrive through "Download and update" in the page and no installer is needed again.

**Upgrade (entry 2 · script)**: the service runs the copy made at install time, `C:\ProgramData\pmb\pmb.jar`, not `target\pmb.jar`, so upgrading takes three steps in an elevated PowerShell:

```powershell
schtasks /End /TN PrjMngBOM                                   # stop, releasing the jar lock
Copy-Item '<project folder>\target\pmb.jar' 'C:\ProgramData\pmb\pmb.jar' -Force
schtasks /Run  /TN PrjMngBOM                                  # start; an old database migrates itself
```

Overwriting only `target\pmb.jar` and restarting the service changes nothing, because the service still runs the old copy. Re-running `install-task.ps1` also works: it re-copies the jar and preserves `C:\ProgramData\pmb\data`.

---

## 3. Configuration

Everything is configured through environment variables (or `-D` system properties in Windows service mode, which are equivalent); nothing inside the jar needs editing.

| Variable | Default | Meaning |
| --- | --- | --- |
| `PMB_PORT` | `8080` | Listen port |
| `PMB_HOST` | `0.0.0.0` | Listen address; use `127.0.0.1` behind a reverse proxy |
| `PMB_DATA_DIR` | `./data` | Data directory (SQLite database, backups) |
| `PMB_PROFILE` | `sqlite` | `sqlite` or `postgres` |
| `PMB_DEMO` | `true` | Seed sample data into an empty database (use `false` in production) |
| `PMB_PG_URL` | — | e.g. `jdbc:postgresql://127.0.0.1:5432/pmb` |
| `PMB_PG_USER` | — | Database user |
| `PMB_PG_PASS` | — | Database password |

> **Java 17+ is required** (the hard baseline of Spring Boot 3.4); 17, 21 and 23 are verified. A JRE is sufficient. Java 11 and older fail at startup with `Unsupported class file major version 61`.

### Switching to PostgreSQL

```bash
export PMB_PROFILE=postgres
export PMB_PG_URL='jdbc:postgresql://127.0.0.1:5432/pmb'
export PMB_PG_USER=pmb
export PMB_PG_PASS='a-strong-password'
java -jar target/pmb.jar
```

Both DDL scripts are idempotent and run at startup. **SQLite and PostgreSQL data are not interchangeable**: switching means a fresh database, so move BOM data with the CSV export/import available in both backends.

### Language and locale

- The UI language follows the `lang` stored for the signed-in user (`en` by default) and is remembered in `localStorage`.
- API messages are localised from the `Accept-Language` header; **a request without that header is answered in English**.
- `messages.properties` holds the English bundle and `messages_zh.properties` the Chinese one.
- Stored values (status, priority, phase, category, unit…) are always English keys; Chinese is a presentation label from the dictionary's `label_zh` column, so the database stays consistent regardless of UI language.

### Online update (v1.2.6+)

An installed instance finds new releases by itself: one check 25 s after start-up, then once an hour (results cached for 10 minutes). An administrator sees an "Update vX.Y.Z" button in the top bar (announced once per browser session) and a **System update** card in Settings that lists the current and newest version, the check time, the download size and the release notes. "Download and update" makes the service download the jar, verify it, swap it in and restart — no server login needed. **There is no "check now" button**; checking is automatic.

**One release host per build.** A build only asks the site it was published on, so a package from GitHub only ever updates from GitHub.

| Build from | Version lookup |
| --- | --- |
| GitHub release | `https://api.github.com/repos/Littlebusybee/ProjectManager/releases/latest` |

**Release requirements**: the release must carry a **`.jar` asset** (any file name, matched by suffix); otherwise the page only offers a manual install. A matching `.sha256` asset (`<hash>  <file name>`) is verified when present.

**What happens** (helper script `data/update/apply-update.ps1`, launched by the service, pure ASCII):

1. Download the new jar to `data/update/pmb-<version>.jar`, check the SHA-256, then open the jar and confirm `Main-Class` is the Spring Boot loader (a broken download is never swapped in)
2. Record the current command line, including `-D` options, into `relaunch.json`, then wait for the old process to exit
3. Back the old jar up as `pmb.jar.previous` and put the new one in place
4. Restart with the recorded command line (`schtasks /run` for a scheduled task, plain java for a bare process)
5. Poll `/api/auth/version` until the new version answers; **if it does not answer within two minutes the old jar is restored and restarted**, and the outcome is written to `last-result.json`

**Reading the progress bar**: the download shows a real percentage. Verification, swap and restart are not measurable, so the bar shows a sliding stripe without a number, and **100% appears only once the new build actually answers**.

**You have to sign in again afterwards**, because the process — and with it the in-memory session — is replaced. The page says "Updated to vX.Y.Z" (a single `v`) and the sign-in form keeps the notice.

**Requirements and limits**

- Only an administrator can trigger an update; other accounts just see the notice
- The application folder must be writable for the service account (automatic with the Windows scheduled task running as SYSTEM; a bare process in a read-only folder is told to update as administrator)
- A release that only ships an installer is not swapped in — the page links to the release page instead
- On Linux / macOS the service is not restarted automatically (there is no task entry point), so the page asks for a manual install
- Everything lives in `update/` inside the data directory: `update.log` (timestamped steps), `last-result.json`, `relaunch.json`, `apply-update.ps1`. Read `update.log` first when an update fails

**Mirrors and offline testing**: `-Dpmb.update.api` points at another release API (`%s` is replaced by the repository name, or give a fixed JSON URL) together with `-Dpmb.update.host` (display name) and `-Dpmb.update.page` (release page template); `-Dpmb.update.repo` changes the repository, `-Dpmb.update.enabled=false` turns checking off, `-Dpmb.update.mode=task|process|unsupported` forces the restart strategy, `-Dpmb.update.jar` / `PMB_JAR_PATH` sets the jar to replace, and `-Dpmb.update.task` / `PMB_TASK_NAME` sets the scheduled task name.

---

## 4. Backup & Restore

### From the UI

Settings → Backup downloads a snapshot of the current database (SQLite uses online `VACUUM INTO`, PostgreSQL uses `pg_dump -Fc`).

### Scheduled scripts (recommended)

```bash
sudo apt install -y sqlite3
chmod +x deploy/backup.sh

# Plain backup, daily at 02:30
30 2 * * * /opt/pmb/deploy/backup.sh >> /var/log/pmb-backup.log 2>&1

# Encrypted backup: store the passphrase in a file first (chmod 600)
echo 'your-backup-passphrase' | sudo tee /etc/pmb/backup.key >/dev/null
sudo chmod 600 /etc/pmb/backup.key
30 2 * * * PMB_BACKUP_KEY_FILE=/etc/pmb/backup.key /opt/pmb/deploy/backup.sh >> /var/log/pmb-backup.log 2>&1
```

Restoring an encrypted backup:

```bash
openssl enc -d -aes-256-cbc -pbkdf2 -iter 200000 \
  -in /var/backups/pmb/pmb-2026-12-23_023000.db.enc \
  -out /var/lib/pmb/restore.db -pass file:/etc/pmb/backup.key

sudo systemctl stop pmb
sudo mv /var/lib/pmb/restore.db /var/lib/pmb/prjmngbom.db
sudo chown pmb:pmb /var/lib/pmb/prjmngbom.db
sudo rm -f /var/lib/pmb/prjmngbom.db-wal /var/lib/pmb/prjmngbom.db-shm
sudo systemctl start pmb
```

PostgreSQL uses `deploy/backup-pg.sh` (`pg_dump -Fc`, restore with `pg_restore --clean`).

### Can SQLite be encrypted?

SQLite itself has **no built-in encryption**, and `sqlite-jdbc` cannot open an encrypted database. The practical options are to swap in a SQLCipher driver (a JDBC-layer change that also has to handle WAL) or to encrypt at the storage layer:

- Full-disk encryption (LUKS or a cloud provider's encrypted volumes): the least work, zero code change
- Mount `gocryptfs` over `/var/lib/pmb`: also works for containers
- Encrypt the backups: `deploy/backup.sh` already does AES-256

Be clear about the boundary: at-rest encryption protects against a stolen disk or a leaked snapshot, not against someone who can log into the server, because the key must live in memory while the service runs. For multi-user or sensitive data, PostgreSQL with a dedicated account on an internal-only listener is far more meaningful than encrypting a local file.

---

## 5. Security Design

| Item | Approach |
| --- | --- |
| Password storage | BCrypt, cost 10, non-reversible |
| Session | Server-side session, cookie `PMBSESSION` with `HttpOnly` + `SameSite=Lax`, 7 days |
| Session fixation | `changeSessionId()` on successful login |
| Live permissions | The user row is re-read on every request, so deletion or demotion takes effect immediately |
| Credential stuffing | Locked for 5 minutes after 8 failures from one IP |
| SQL injection | Fully parameterised; no string-built SQL |
| XSS | All user data escaped via `esc()`; CSP `default-src 'self'`, scripts same-origin only |
| Clickjacking | `X-Frame-Options: DENY` |
| CSRF | Write operations validate same-origin `Origin`/`Referer` |
| Privilege escalation | Role checks in the interceptor: viewers cannot write, and user/backup/system settings are admin-only |
| Information disclosure | The global handler returns only `{"error":"..."}`, never a stack trace; error pages carry no version |
| Uploads | Nothing is written to disk; CSV import is pure text parsing capped at 2 MB |

Production hardening: serve over HTTPS (`deploy/nginx.conf` already sets HSTS) and set `PMB_HOST` to `127.0.0.1` so only the proxy can reach the app.

---

## 6. Layout

```
ProjectManager/
├── pom.xml                     Maven project (Spring Boot 3.4.5, finalName=pmb)
├── src/main/java/com/bcb/pmb/
│   ├── common/                 Values / Maps / CsvUtil / DbUtil / PasswordService / I18n
│   ├── repo/                   ProjectRepo / TaskRepo / MilestoneRepo / BomRepo / SystemRepo (hand-written SQL)
│   ├── security/               AuthInterceptor / LoginGuard / SessionUser
│   ├── config/                 WebConfig / HeadersFilter / GlobalExceptionHandler / DataInitializer / LocaleConfig
│   └── web/                    Auth / Project / Task / Milestone / Bom / Stats / System controllers
├── src/main/resources/
│   ├── static/                 index.html / style.css / app.js / views.js / i18n.js (no build)
│   ├── messages.properties     English messages
│   ├── messages_zh.properties  Chinese messages
│   ├── application*.properties
│   └── schema-sqlite.sql / schema-postgres.sql
├── deploy/
│   ├── install-linux.sh        One-command install (user / unit / firewall / health check)
│   ├── pmb.service             systemd unit for manual installs
│   ├── nginx.conf              Reverse proxy + HTTPS + login rate limiting
│   ├── backup.sh               SQLite backup (optional AES)
│   ├── backup-pg.sh            PostgreSQL backup
│   └── windows/                Windows local deployment
│       ├── install-task.ps1        Install as a boot-time background task (no third-party deps)
│       ├── uninstall-task.ps1      Uninstall
│       ├── installer/              Double-click installer (bundled JRE, port + password wizard)
│       │   ├── ProjectManager.iss      Inno Setup script (Chinese systems get Chinese text)
│       │   ├── setup-service.ps1       Register the task, start it, apply the password, open the port
│       │   ├── uninstall-service.ps1   Stop and remove the task, keep the data
│       │   ├── build.ps1               jlink + ISCC in one step
│       │   └── README.md               Installer notes
│       └── README.md               Windows deployment notes
├── Dockerfile / docker-compose.yml
├── LICENSE                     MIT
└── start.sh / start.bat
```

Tables: `users` `projects` `tasks` `milestones` `bom_items` `dict` `settings` `activity`, plus the view `v_project_cost`.

---

## 7. API Overview

All endpoints are prefixed with `/api` and require a session except `POST /api/auth/login`.

```
POST   /api/auth/login | logout        GET /api/auth/me        POST /api/auth/password
POST   /api/auth/lang                  {"lang":"en"|"zh"}
GET    /api/projects                   returns {items}
POST   /api/projects                   PUT/DELETE /api/projects/{id}
GET    /api/projects/{id}/summary      cost, progress, composition by category
GET    /api/projects/{id}/plan         {project, tasks, milestones, milestone_summary, range{from,to,days,today}}
POST   /api/projects/{id}/archive      archive / unarchive
GET    /api/milestones?project_id=     returns {items, summary{total,done,late,rate}}
POST   /api/milestones                 {project_id, name, kind?, plan_date?, actual_date?, status?, owner?, notes?}
PUT    /api/milestones/{id}            DELETE /api/milestones/{id}
GET    /api/tasks?project_id=&status=&include_archived=0|1
POST   /api/tasks                      PUT/DELETE /api/tasks/{id}   POST /api/tasks/bulk
POST   /api/tasks/{id}/move            {"dir":"up"|"down","same_phase":true|false} → {ok,moved}
GET    /api/bom?project_id=&include_archived=0|1   returns {items,total}
POST   /api/bom                        PUT/DELETE /api/bom/{id}    POST /api/bom/bulk
POST   /api/bom/import                 {project_id, csv, mode: append|replace}
GET    /api/bom/export?project_id=     GET /api/bom/template
GET    /api/stats/overview             GET /api/stats/cost?group_by=category|supplier|project|status
GET    /api/dict?kind=                 POST/PUT/DELETE /api/dict
GET    /api/users                      POST/PUT/DELETE /api/users (admin only)
GET    /api/settings                   PUT /api/settings (admin only)
GET    /api/activity?limit=            GET /api/backup
GET    /api/auth/version               public, returns {version} (the page uses it to confirm a restart came back)
GET    /api/update/status              {current, host, enabled, update_available, latest, runtime, progress, last_result}; checking is automatic, there is no trigger endpoint
POST   /api/update/apply               download and update (admin only)
```

CSV headers are localised: the template and export follow the request language, and the importer accepts both English and Chinese header names.

---

## 8. Verification Log

Real HTTP smoke tests were run against both backends before delivery; "it compiles" was never the bar.

| Scenario | Environment | Result |
| --- | --- | --- |
| SQLite backend | Windows 10 22H2 (19045) / JDK 23 (release 17) / sqlite-jdbc 3.47 | Login, RBAC, project CRUD, BOM amounts (100×0.15+2×35.5=86 matches), bulk status change, CSV import (Chinese headers recognised, empty-name rows skipped), export 484 B, `VACUUM INTO` backup 69 KB, all four grouping dimensions correct |
| PostgreSQL backend | Ubuntu 22.04 / JDK 17 / PostgreSQL 14.25 | Empty database created 7 tables + view `v_project_cost` at startup, primary-key backfill (`RETURNING`) fine, CSV import, in-place price edit (302.6→403.6), `pg_dump -Fc` backup, dictionary/user/settings/audit endpoints all passing |
| Startup performance | 4-core 4 GB cloud host | Cold start 3.9 s, resident about 117 MB |
| Windows service | Windows 10 22H2 (19045) / JRE 23 / Task Scheduler | `install-task.ps1` completes in one command: task Running under SYSTEM, boot trigger in place, data and logs under `C:\ProgramData\pmb`; `Stop-ScheduledTask` makes the site unreachable and `Start-ScheduledTask` restores HTTP 200 within 4 s; firewall rule added automatically |
| Linux one-command install | Ubuntu 22.04 / JDK 17.0.21 / unprivileged user `pmb` | `install-linux.sh`: started in 3.6 s, HTTP 200, data under `/var/lib/pmb` owned by pmb, logs rotated to `logs/pmb.log`; generated unit has `User=pmb`, `ProtectSystem=strict`, `ReadWritePaths=/var/lib/pmb`; re-running preserves data and `--uninstall` takes the site down at once |
| Secure defaults | — | `/api/*` returns 401 when signed out; `auth_disabled` defaults to false; the forced password change on first login cannot be dismissed |
| v1.1 plan & progress (Linux / JDK 17) | Old database upgraded in place, no manual SQL | Startup added `act_start`/`act_end` via `ALTER TABLE`, created `milestones`, and back-filled finish dates for 2 completed tasks; weighted progress 46% vs. 40% by task count; `/plan` returned 5 tasks + 5 milestones over a 67-day range; milestone CRUD and auto-stamping of actual dates both passed |
| v1.1 frontend | Windows 10 22H2 (19045) / Edge headless (real CDP screenshots) | Gantt renders correctly: progress fill, today line on 12-23, 5 milestone diamonds coloured by status; the milestone variance column shows "7 days late" (12-05→12-12); the task table has 14 columns and the global task table 15 |
| v1.1.1 date validation (Linux / JDK 17 → 28080) | Negative cases on `PUT /api/tasks/{id}` | `done_at` before `act_start` returns 400 with both concrete dates; `plan_start` after `plan_end` returns 400; valid values return 200 and read back correctly |
| v1.1.1 frontend (Windows 10 22H2 (19045) / Edge headless) | Late completion and impossible hours | Planned 11-05~11-15 but finished 11-16 → bar turns amber and states "finished 1 day late"; same-day finish logging 30 h → the actual-duration cell shows `1 d ⚠` in amber; Gantt late-done bars are amber while overdue-open ones stay red-outlined; every milestone row can be edited through a pre-filled form |
| v1.2.0 bilingual (Linux / JDK 17) | Real HTTP requests to a fresh database | Login without `Accept-Language` returns the English message, with `zh-CN` the Chinese one, and `en-US,en;q=0.9` stays English; `/api/settings` reports `app_version` 1.2.0 injected from the build; `/api/dict` returns `{v,zh}` pairs; CSV template and export switch headers with the request language and a Chinese-header CSV imports cleanly |
| v1.2.0 old-database migration | Production SQLite copy (5 tasks, 6 BOM lines) | Three automatic steps: `ALTER TABLE dict ADD COLUMN label_zh`, `ALTER TABLE users ADD COLUMN lang`, and 82 dictionary rows rewritten from Chinese to English keys; row counts unchanged, statuses/phases now stored as `Done`/`In Progress`/`Assembly`, `label_zh` holds the Chinese display names |
| v1.2.1 data cleanup (Windows 8080 / cloud 28080 / demo 8090) | Automatic translation on startup | 15 rows in the production database and 18 in the cloud one, plus 13 / 18 audit rows, were translated: project `Smart Distribution Box Controller`, customer `Demo Customer`, admin display name `Administrator`; rows the user had edited were left untouched |
| v1.2.1 UI (Edge headless, real screenshots) | 7 pages per language | The English UI shows no hard-coded leftovers: project list, tasks, Gantt, BOM and Recent Activity all read English (`Sign in` / `Change settings` / `Change password`) with a `$` prefix; the Chinese UI shows its own action names and `¥` |
| v1.2.2 hours guard (demo 8090, JDK 23) | Five constructed cases | Creating 11-15 → 11-15 with 30 h returns 400 `Actual hours (30 h) exceed the elapsed time: 1 day(s) allows at most 24 h`; creating 11-05 → 11-16 with 30 h succeeds, then patching `act_start` to 11-15 returns 400 as well; `act_start` after `done_at` returns 400; 25 h inside an 11-day window is accepted |
| v1.2.2 existing rows (Windows 8080 production) | Startup log plus UI | Log shows `hours migration: task 2 capped from 30.0 h to 24.0 h (1 day(s))` and `1 task(s) had actual hours beyond the elapsed time`; the task row now reads 24 h with an actual duration of 1 d, the bar amber and labelled `Finished 1 d late` |
| v1.2.2 preview (Edge headless, real screenshots) | 7 pages per language | English UI shows `$970.40` / `$5,530.40` and English activity lines; Chinese UI keeps `¥` and its own action names; neither language shows foreign text |
| v1.2.3 planned-hours guard (demo 8090, JDK 23) | Five constructed cases | Plan 11-15 → 11-15 with 30 h returns 400 `Planned hours (30 h) exceed the planned duration: 1 day(s) allows at most 24 h`; the same day with 24 h is accepted; 11-05 → 11-15 with 30 h is accepted; shrinking that plan to one day by patching `plan_end` returns 400; 25 h in a one-day plan returns 400; the actual-hours rule still rejects 1 day with 30 h |
| v1.2.3 existing rows (Windows 8080 production) | Startup log | `hours migration: task 2 planned hours capped from 25.0 h to 24.0 h (1 day(s))` then `1 task(s) had planned hours beyond the elapsed window`; the row now shows Est h 24 with Plan Days 1 d |
| v1.2.4 archive flow (demo 8090, JDK 23) | Seven API cases plus UI screenshots | Archiving an In Progress project yields `status=Archived, archived=1, prev_status=In Progress`; it appears in `archived=1` and disappears from `archived=0`; restoring gives In Progress back, a Done project comes back as Done; setting the status to Archived through the edit endpoint archives it, any other status un-archives it |
| v1.2.4 archive UI (Edge headless, real screenshots, Chinese UI) | Status filter, no checkbox | Picking Archived in the status filter lists the archived project with an Archived badge and a Restore action; the toast after archiving explains where the project went |
| v1.2.4 archive migration (Windows 8080 production) | Startup log | `archive migration: 1 archived project(s) moved to the Archived status`; the row went from `In Progress` to `Archived` with `prev_status=In Progress` |
| v1.2.5 first-login gate and roles (Windows 10 22H2 (19045) / trimmed JDK 17 runtime, port 18080) | Six API cases | Before the change `GET /api/projects` returns 403 "Change the bootstrap password before using the system" while `GET /api/dict` returns 200; after it the same call returns 200; a read-only account changes its own password and language (200) but writing a dictionary entry stays 403, while an administrator can write it (200) |
| v1.2.5 data rules (same instance) | Five API cases | A project ending before its start returns 400 `Plan end (2026-12-01) cannot be earlier than plan start (2026-12-10)`; bulk-completing a task leaves `progress=100` in the row; `/api/projects/abc` returns 400 "Invalid request parameter"; the unknown path `/api/nope` returns 404; demoting the only administrator returns 400 "At least one administrator must remain" |
| v1.2.5 packaging (same machine) | `dist\ProjectManager-Setup-1.2.5.exe` | 63.5 MB, bilingual wizard; the bundled trimmed JRE starts the 1.2.5 jar and `GET /api/auth/me` returns 200; the staged jar hashes equal `target\pmb.jar` |
| v1.2.6 archive cascade, ordering and phase edit (clean data directory, port 18082) | 22 API assertions | Archived project's tasks and BOM rows disappear from the global lists and from `stats/overview`; `include_archived=1` brings them back; an explicit `project_id` query still returns the archived project's own rows; `POST /api/tasks/{id}/move` reorders within a phase and across the list, returning `moved=false` at the edge; a new task gets `sort_order = max+1`; changing a task's phase through `PUT` regroups it |
| v1.2.6 data directory auto-create (fresh nested path) | Startup + log | `--pmb.data-dir` pointing at a non-existent two-level path now starts in 3 s, logs `[pmb] data directory created: ...`, and the database file is created there (previously `SQLException: path to '...prjmngbom.db' does not exist`) |
| v1.2.6 Windows 10 compatibility (this machine, Windows 10 Pro 22H2 build 19045) | PowerShell 5.1 syntax check, staged JRE, packaging | The three deployment scripts parse cleanly under Windows PowerShell 5.1.19041; the staged Temurin 17.0.21.1 runtime starts the jar in 2 s with `/api/auth/me` at 200; the staged runtime ships `msvcp140`/`vcruntime140`/`vcruntime140_1`/`ucrtbase`, so a clean machine needs no VC++ redistributable |
| v1.2.6 icon (built-in browser, real screenshots) | Sign-in page and sidebar | The mark now reads a single **P** at 26 px and 42 px; the installer and shortcut use the same ico (256/128/64/48/32/16 frames) |
| v1.2.6 automatic check (port 18085 instance plus a local fake release feed) | `GET /api/update/status` only; the old `POST /api/update/check` must be gone | 25 s after start-up the status turns into `latest=v1.2.8 / asset_size=37543567` by itself; the top bar shows "Update v1.2.8" with one toast, the Settings card reads only "Current version / Newest release v1.2.8 / Last checked"; `POST /api/update/check` answers **404** and the card has no check button and no channel selector |
| v1.2.6 one-click upgrade (same instance, 1.2.6 → 1.2.8) | "Download and update" in the page, 13 s end to end | The download shows a real percentage while verification, swap and restart show a sliding stripe without a number (no premature 100%); `update.log` records `jar replaced` → `java process started from the recorded command line` → `version 1.2.8 is answering` → `result: ok=True`; `/api/auth/version` answers `1.2.8`, the old jar is kept as `pmb.jar.previous`, the page shows "Updated to v1.2.8 / Update complete / 100% / Sign in again" and the sign-in form keeps the green notice (single `v`) |
| v1.2.6 broken package rollback (1.2.6 → a 1.2.9 with `PmbApplication.class` removed) | A fake release published with the class deleted | The new process exits at once; the script notices within 4 s and restores plus restarts the old build in 18 s; `last-result.json` records `{"ok":false,"version":"1.2.9",...}`, the page reports "Update failed / the previous version was restored", the instance is back on 1.2.6 with the data intact |

---

## 9. FAQ

**Port already in use**: `PMB_PORT=18080 java -jar target/pmb.jar`

**Tight memory (512 MB box)**: `-Xmx320m -XX:+UseSerialGC`, measured around 117 MB resident. `openjdk-17-jre-headless` uses roughly half of a full JDK.

**Garbled Chinese in the Windows console**: a console encoding issue only; pages and API payloads are UTF-8 and fine. Start with `start.bat` (it runs `chcp 65001`).

**Forgotten admin password**:

```bash
sudo systemctl stop pmb
sqlite3 /var/lib/pmb/prjmngbom.db "delete from users where username='admin';"
sudo systemctl start pmb      # recreates admin/admin123 on startup
```

**Frontend changes have no effect**: the frontend is packaged inside the jar, so run `mvn package` and restart (static resources are uncached, a normal refresh is enough afterwards).

**Should I move to PostgreSQL?**: for one to five users and tens of thousands of rows, SQLite is plenty (WAL keeps reads from blocking). Switch when you need heavy concurrent writes, off-site standby or BI tooling; it is one environment variable.

**How do I change the UI language?**: use the button at the bottom of the sidebar. The choice is stored per user and applied on the next sign-in; API messages follow the browser's `Accept-Language`.

**The page says the release ships an installer only (no jar)**: that release has no `.jar` asset, so the updater cannot swap the program; download the `.exe` from the release page and install over the existing copy — data and password are kept.

**The page keeps spinning, or says "the previous version was restored"**: the new build did not answer within two minutes, so the script put the old `pmb.jar` back and restarted it. Look at `update/update.log` (timestamped steps) and `update/last-result.json` in the data directory; usual causes are a corrupt package, another process taking the port, or a data directory the service cannot write. The previous jar stays as `pmb.jar.previous`.

**A new version exists but the button is missing**: only an administrator sees the update button. Also check that the service can write its own folder (`pmb.update.mode` / the card tells you when it cannot).

---

## 10. Contributing & License

### License

Released under the **MIT License**; see [LICENSE](LICENSE) for the full text.

You may use, copy, modify, merge, publish, distribute, sublicense and/or sell copies of this software, **including for commercial and closed-source integration**. The only obligation is to keep the copyright and permission notices. The software is provided "as is", without warranty of any kind.

### Feedback and contributions

- Bug reports and feature requests: open an issue in the repository and include your environment (OS, JDK version, database) plus reproduction steps
- Pull requests: describe the intent in an issue first so the direction can be agreed before you invest the work; make sure `mvn -DskipTests package` passes
- Redistribution: keep the copyright notice in `LICENSE` and this README

### Changelog

See [CHANGELOG.md](CHANGELOG.md).

> This project bundles no third-party commercial components, and the frontend has no external CDN dependencies, so it can be deployed on a fully offline intranet.
