# Windows installer (ProjectManager.exe)

One setup program does everything: it bundles a Java runtime, registers a boot-time background service and lets the wizard set the administrator password. The target machine **needs no Java installed and no command line**.

**This is the server side.** The program runs as a background service on this computer; you and the people on your network open it in a browser, and nothing has to be installed on their machines.

Setup file name: `ProjectManager-Setup-<version>.exe` (for example `ProjectManager-Setup-1.2.6.exe`). It is published as a **Release** asset, never committed to git.

## 0. One installer body, optional variants

`ProjectManager.iss` holds the whole installer; its project links default to this repository and its output is `ProjectManager-Setup-<version>.exe`.

A **variant** is a tiny `ProjectManager-<name>.iss` beside it that only overrides `MyAppURL` and `OutputSuffix`, giving `ProjectManager-Setup-<version>-<name>.exe` for another hosting mirror. Variant files are not part of this repository; the ones you add stay local (or on your own mirror).

Every build — body or variant — shares **the same AppId, service name (`ProjectManager`), install path and data directory**, so installing one over the other is an in-place upgrade that keeps the database and the password. Two builds never coexist.

## 1. Installing (what an end user does)

1. Double-click `ProjectManager-Setup-*.exe` and accept the UAC prompt.
2. Follow the wizard:
   - **Service port**: `8080` by default; pick `8090`, `18080`, … if it is taken.
   - **Administrator password**: at least 8 characters, letters/digits/ASCII punctuation only. The account is always `admin`.
   - Desktop shortcut (ticked by default).
3. The setup then unpacks the program, registers the scheduled task, starts the service, applies the password and opens the firewall port, in about 30 seconds.
4. When it finishes, the browser opens `http://127.0.0.1:<port>`; sign in as `admin` with the password you just set.

When you install over an existing installation, the wizard reports that existing data was found and keeps the current password: the database is not overwritten and the password is not reset. The old instance does not have to be stopped by hand: setup ends it before copying files, installs the new build and starts it again.

Coming from a script-based install of 1.2.5 or older, the old database sits in `C:\ProgramData\pmb\data\prjmngbom.db`. If `C:\ProgramData\ProjectManager\data` holds no database yet, setup copies that one over and keeps using it, leaving the old directory untouched. A database still held by a running instance is not copied; the log asks you to stop that old service and run setup again.

## 2. Where things land

| Item | Path |
| --- | --- |
| Program and bundled JRE | `C:\Program Files\ProjectManager` |
| Database | `C:\ProgramData\ProjectManager\data\prjmngbom.db` |
| Runtime log (10 MB rotation) | `C:\ProgramData\ProjectManager\logs\pmb.log` |
| Install log | `C:\ProgramData\ProjectManager\logs\install.log` |
| Scheduled task | `ProjectManager` (SYSTEM account, starts at boot, retries every minute after a crash) |

Useful commands (elevated PowerShell):

```powershell
Get-ScheduledTask ProjectManager | Get-ScheduledTaskInfo   # state and last result
Stop-ScheduledTask ProjectManager                          # stop
Start-ScheduledTask ProjectManager                         # start
```

Other machines on the LAN reach it at `http://<this-ip>:<port>`, provided the firewall allows it (the setup opens the Domain/Private profiles automatically).

## 3. Upgrading a version that is already installed

Run the newer setup file over the old one. Setup ends the running instance first, then replaces the program files and starts it again; the database and logs under `C:\ProgramData\ProjectManager\data` are untouched, and an older database migrates itself on startup.

There is no need to uninstall the old copy first, and the two entry points (setup file / command-line script) must not coexist on one machine — they share the same data directory.

## 4. Uninstalling

Uninstall `ProjectManager` from Settings → Apps, or run `unins000.exe` in the install folder. The uninstaller stops and removes the scheduled task, deletes the program files, then asks whether the database should go too (kept by default).

## 5. Forgotten password

The database stores a password hash, which cannot be reversed. To reset:

```powershell
Stop-ScheduledTask ProjectManager
Remove-Item "$env:ProgramData\ProjectManager\data\prjmngbom.db*"
Start-ScheduledTask ProjectManager
```

Deleting the database deletes all data: sign in again with `admin / admin123` and change it immediately. If you want to keep the data, export it from the app first.

## 6. Building the installer yourself

Requirements: JDK 17 (with `jlink.exe`; a JRE is not enough) and Inno Setup 6.5 or newer (`ISCC.exe`).

```powershell
cd deploy\windows\installer
powershell -ExecutionPolicy Bypass -File .\build.ps1 `
  -JdkHome 'C:\Program Files\Eclipse Adoptium\jdk-17.0.21.1-hotspot' `
  -JarPath '..\..\..\target\pmb.jar'
```

`build.ps1` trims a runtime with jlink (about 46 MB; the module set covers Spring Boot 3.4 + SQLite), copies `pmb.jar`, then compiles the body plus every `ProjectManager-*.iss` variant it finds, writing into `dist\`:

```
dist\ProjectManager-Setup-<version>.exe               # body
dist\ProjectManager-Setup-<version>-<name>.exe        # each variant present in the folder
```

Body only (no variants):

```powershell
powershell -ExecutionPolicy Bypass -File .\build.ps1 -Variant main
```

Variants are **discovered, not hard-coded**: with none in the folder, `build.ps1` builds just the body instead of failing.

Compiling alone (runtime already prepared):

```powershell
ISCC.exe ProjectManager.iss            # body
ISCC.exe ProjectManager-<name>.iss     # variant (includes the body internally)
```

| File | Purpose |
| --- | --- |
| `ProjectManager.iss` | The installer body: port page, password page, service registration hook, uninstall hook; `MyAppURL` and `OutputSuffix` use `#ifndef` defaults so a variant can override them |
| `setup-service.ps1` | Registers the scheduled task, starts the service, waits for the health check, sets the password through the API, opens the firewall |
| `stop-instance.ps1` | Ends a running instance before an overwrite install and waits until `pmb.jar` is released |
| `uninstall-service.ps1` | Stops and removes the task, removes the firewall rule, keeps the data |
| `build.ps1` | One-shot jlink + ISCC build, discovers variants |
| `app.ico` / `app.png` | Installer and shortcut icons |

## 7. Troubleshooting

- **Port already in use**: change it in the wizard. `setup-service.ps1` checks first and fails with a log line instead of leaving a half-installed service.
- **The service will not start**: read `C:\ProgramData\ProjectManager\logs\pmb.log`; the usual causes are a port conflict or data directory permissions.
- **Unattended install on a server**:

```powershell
ProjectManager-Setup-1.2.6.exe /VERYSILENT /SUPPRESSMSGBOXES /NORESTART /DIR="D:\ProjectManager"
```

A silent install sets no password, so it stays `admin / admin123` until someone signs in and changes it.
