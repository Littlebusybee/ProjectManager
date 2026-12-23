# Windows installer (ProjectManager.exe)

One setup program does everything: it bundles a Java runtime, registers a boot-time background service and lets the wizard set the administrator password. The target machine **needs no Java installed and no command line**.

Setup file name: `ProjectManager-Setup-<version>.exe` (for example `ProjectManager-Setup-1.2.6.exe`). It is published as a **Release** asset, never committed to git.

## 1. Installing (what an end user does)

1. Double-click `ProjectManager-Setup-*.exe` and accept the UAC prompt.
2. Follow the wizard:
   - **Service port**: `8080` by default; pick `8090`, `18080`, … if it is taken.
   - **Administrator password**: at least 8 characters, letters/digits/ASCII punctuation only. The account is always `admin`.
   - Desktop shortcut (ticked by default).
3. The setup then unpacks the program, registers the scheduled task, starts the service, applies the password and opens the firewall port, in about 30 seconds.
4. When it finishes, the browser opens `http://127.0.0.1:<port>`; sign in as `admin` with the password you just set.

When you install over an existing installation, the wizard reports that existing data was found and keeps the current password: the database is not overwritten and the password is not reset.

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

## 3. Uninstalling

Uninstall `ProjectManager` from Settings → Apps, or run `unins000.exe` in the install folder. The uninstaller stops and removes the scheduled task, deletes the program files, then asks whether the database should go too (kept by default).

## 4. Forgotten password

The database stores a password hash, which cannot be reversed. To reset:

```powershell
Stop-ScheduledTask ProjectManager
Remove-Item "$env:ProgramData\ProjectManager\data\prjmngbom.db*"
Start-ScheduledTask ProjectManager
```

Deleting the database deletes all data: sign in again with `admin / admin123` and change it immediately. If you want to keep the data, export it from the app first.

## 5. Building the installer yourself

Requirements: JDK 17 (with `jlink.exe`; a JRE is not enough) and Inno Setup 6.5 or newer (`ISCC.exe`).

```powershell
cd deploy\windows\installer
powershell -ExecutionPolicy Bypass -File .\build.ps1 `
  -JdkHome 'C:\Program Files\Eclipse Adoptium\jdk-17.0.21.1-hotspot' `
  -JarPath '..\..\..\target\pmb.jar'
```

`build.ps1` trims a runtime with jlink (about 46 MB; the module set covers Spring Boot 3.4 + SQLite), copies `pmb.jar`, and calls `ISCC`; the result lands in `dist\ProjectManager-Setup-<version>.exe`.

Compiling alone (runtime already prepared):

```powershell
ISCC.exe ProjectManager.iss
```

| File | Purpose |
| --- | --- |
| `ProjectManager.iss` | The wizard: port page, password page, service registration hook, uninstall hook |
| `setup-service.ps1` | Registers the scheduled task, starts the service, waits for the health check, sets the password through the API, opens the firewall |
| `uninstall-service.ps1` | Stops and removes the task, removes the firewall rule, keeps the data |
| `build.ps1` | One-shot jlink + ISCC build |
| `app.ico` / `app.png` | Installer and shortcut icons |

## 6. Troubleshooting

- **Port already in use**: change it in the wizard. `setup-service.ps1` checks first and fails with a log line instead of leaving a half-installed service.
- **The service will not start**: read `C:\ProgramData\ProjectManager\logs\pmb.log`; the usual causes are a port conflict or data directory permissions.
- **Unattended install on a server**:

```powershell
ProjectManager-Setup-1.2.6.exe /VERYSILENT /SUPPRESSMSGBOXES /NORESTART /DIR="D:\ProjectManager"
```

A silent install sets no password, so it stays `admin / admin123` until someone signs in and changes it.
