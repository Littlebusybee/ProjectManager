# Windows local deployment

Run PrjMngBOM on this machine as a resident service: **starts at boot, no window, restarts itself if it crashes**, reachable from this machine and the LAN through a browser, with no console window left open.

It uses the Windows Task Scheduler and **installs no third-party components** (no WinSW, no NSSM, no Docker).

> **Pick one of two routes first**
>
> - **No Java, no command line** → double-click `ProjectManager-Setup-<version>.exe`, which bundles a JRE and sets the port and password in the wizard. Details in [`installer/README.md`](installer/README.md). It installs to `C:\Program Files\ProjectManager`, keeps data in `C:\ProgramData\ProjectManager`, and names the task `ProjectManager`.
> - **You have the source, or your own Java** → follow the script route below. It installs to `C:\ProgramData\pmb` and names the task `PrjMngBOM`.
>
> The two are separate installs that both default to port `8080`; keep only one of them running on a machine, otherwise they fight over the port.

## 1. Prerequisite: JRE 17

Spring Boot 3.4 requires Java 17 or newer; **17 / 21 / 23 all work**, and a JRE is enough (no JDK).

```powershell
winget install EclipseAdoptium.Temurin.17.JRE
```

You can also download the Windows x64 `.msi` from <https://adoptium.net/temurin/releases/?version=17>, or unzip a portable build into `C:\Program Files\Java\jre17` — the install script scans `JAVA_HOME`, `PATH`, `C:\Program Files\Java`, `C:\Program Files\Eclipse Adoptium`, `C:\Program Files\Microsoft`, Zulu and BellSoft in turn.

## 2. Install with one command

**Get `pmb.jar` first** (the script never builds it):

- Source on the machine: run `mvn -DskipTests package` in the project root; the artifact is `target\pmb.jar` and the script finds it on its own
- Downloaded a `pmb.jar` release: drop it in the project root, or pass `-JarPath` as below
- Without it the script stops with `[error] pmb.jar not found. Run mvn -DskipTests package in the project root, or pass -JarPath.`

Open PowerShell **as administrator** (right-click → Run as administrator):

```powershell
cd '<project folder>\deploy\windows'
powershell -ExecutionPolicy Bypass -File .\install-task.ps1
```

No jar to build? Point at the file directly:

```powershell
powershell -ExecutionPolicy Bypass -File .\install-task.ps1 -JarPath 'D:\download\pmb.jar'
```

The script finds a Java 17+, copies the jar to `C:\ProgramData\pmb`, creates the data and log directories, registers the boot task (SYSTEM account, retry every minute up to 999 times), starts it and health-checks it, opens the firewall port (domain/private networks only), and prints the URL.

When it finishes, open **http://127.0.0.1:8080** with `admin / admin123` (a password change is forced on first sign-in).

### Common flags

```powershell
.\install-task.ps1 -Port 8090                        # different port
.\install-task.ps1 -InstallDir 'D:\pmb'              # different install location (data goes to <install dir>\data)
.\install-task.ps1 -JarPath 'D:\upload\pmb.jar'      # no source on the server, point at the jar directly
.\install-task.ps1 -NoDemo                           # do not seed sample projects
.\install-task.ps1 -NoFirewall                       # leave the firewall alone
```

The script is idempotent: it stops the old task, re-registers and starts again, and the data is untouched.

## 3. Directories and files

| Location | Content |
| --- | --- |
| `C:\ProgramData\pmb\pmb.jar` | The application |
| `C:\ProgramData\pmb\data\prjmngbom.db` | The database (**this is what you back up**) |
| `C:\ProgramData\pmb\logs\pmb.log` | Runtime log, rotating at 10 MB, 7 files kept |
| Task Scheduler → `PrjMngBOM` | The boot task (edit its "action" to change JVM flags or environment variables) |

## 4. Day-to-day operation

```powershell
Get-ScheduledTask PrjMngBOM | Get-ScheduledTaskInfo    # state, last result, next run
Stop-ScheduledTask PrjMngBOM                           # stop
Start-ScheduledTask PrjMngBOM                          # start
Get-Content 'C:\ProgramData\pmb\logs\pmb.log' -Tail 50 -Encoding UTF8   # tail the log
```

> The log is UTF-8. PowerShell 5.1 reads ANSI by default, so **pass `-Encoding UTF8`** or non-ASCII text looks garbled (the file itself is fine). Notepad and VS Code open it correctly.

**Upgrade**: from v1.2.6 on, an administrator can press **Settings → System update → Download and update** and the service replaces its own jar and restarts. By hand, copy the new `pmb.jar` over `<install dir>\pmb.jar`, then `Stop-ScheduledTask` → `Start-ScheduledTask`.

**Backup**: copy the whole `C:\ProgramData\pmb\data` directory (stopping the task first is safest), or download a snapshot from Settings → Backup in the UI.

**Change memory or port**: in Task Scheduler open `PrjMngBOM` → Properties → Actions → Edit and change `-Xmx320m` or `-DPMB_PORT=8080`, or simply re-run `install-task.ps1 -Port 8090`.

**Uninstall**:

```powershell
.\uninstall-task.ps1                # remove the task, keep data
.\uninstall-task.ps1 -RemoveData    # remove the application and data too
```

## 5. LAN access

The task listens on `0.0.0.0` and the script has already opened the firewall (domain/private networks). Colleagues use `http://<this machine's IP>:8080`:

```powershell
ipconfig | findstr IPv4
```

If it does not answer, check in this order:

1. Is the adapter on "Public"? Public networks reject inbound by default; switch it to "Private" or allow the rule manually
2. `Get-NetFirewallRule -DisplayName 'PrjMngBOM (8080)'` to confirm the rule exists and is enabled
3. Is the port taken by something else: `Get-NetTCPConnection -LocalPort 8080 -State Listen`

For public access do not expose the port directly; put nginx or Caddy in front with HTTPS (see `../nginx.conf`).

## 6. Temporary run (no background task)

```powershell
cd '<project folder>'
mvn -DskipTests package     # only needed when the source changed
.\start.bat                 # foreground; closing the window stops it
```

Data goes to `data\` inside the project folder, which is separate from the task's `C:\ProgramData\pmb\data`; the two do not interfere.

## 7. Troubleshooting

**Why Task Scheduler instead of a real service in services.msc?**
A real Windows service needs an exe wrapper (WinSW / NSSM), and those live on GitHub, which is often unreachable from here. Task Scheduler is built in and delivers the same outcome: boot start, SYSTEM privileges, no window, restart on failure. The only difference is that the management entry point is Task Scheduler rather than Services.

**Port 8080 does not open after installing**: read the last 20 lines of `C:\ProgramData\pmb\logs\pmb.log` (with `-Encoding UTF8`). Usually the port is taken or the directory lacks permissions.

**"Access denied"**: PowerShell is not elevated. Registering a boot task requires elevation.

**Switching to PostgreSQL**: SQLite is the default. To use PG, add `-DPMB_PROFILE=postgres -DPMB_PG_URL=jdbc:postgresql://127.0.0.1:5432/pmb -DPMB_PG_USER=pmb -DPMB_PG_PASS=<password>` to the task action when reinstalling, then restart the task.

**The task shows Running but the page does not load**: check `LastTaskResult` in `Get-ScheduledTaskInfo`; a non-zero value means startup failed. It may also be a leftover java process holding the port, so look at `Get-Process java` first.
