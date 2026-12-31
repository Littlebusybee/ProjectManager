<#
.SYNOPSIS
    Registers ProjectManager as a Windows background service and applies the administrator password.
    Called by the installer (ProjectManager-Setup-*.exe); can also be re-run by hand to repair the service.

.DESCRIPTION
    Files live in the application directory (JRE included, no system Java required).
    Data and logs live under %ProgramData%\ProjectManager and survive upgrades.
    The service runs as SYSTEM through Task Scheduler, starts at boot and restarts on failure.

.PARAMETER PassFile
    UTF-8 file holding the initial administrator password. It is deleted as soon as it is applied.

.EXAMPLE
    powershell -ExecutionPolicy Bypass -File setup-service.ps1 -AppDir "C:\Program Files\ProjectManager" `
        -DataDir "C:\ProgramData\ProjectManager" -Port 8080 -PassFile "C:\Temp\pwd.txt"
#>
[CmdletBinding()]
param(
    [Parameter(Mandatory = $true)][string]$AppDir,
    [Parameter(Mandatory = $true)][string]$DataDir,
    [int]$Port = 8080,
    [string]$PassFile = '',
    [string]$TaskName = 'ProjectManager',
    [switch]$NoFirewall
)

$ErrorActionPreference = 'Stop'

# ---------- logging ----------
$LogDir = Join-Path $DataDir 'logs'
New-Item -ItemType Directory -Force -Path $DataDir, $LogDir | Out-Null
$InstallLog = Join-Path $LogDir 'install.log'
function Log([string]$msg, [string]$color = 'Gray') {
    $line = '[{0}] {1}' -f (Get-Date -Format 'yyyy-MM-dd HH:mm:ss'), $msg
    Add-Content -LiteralPath $InstallLog -Value $line -Encoding UTF8
    Write-Host $line -ForegroundColor $color
}
function Fail([string]$msg) {
    Log "[error] $msg" 'Red'
    @{ ok = $false; message = $msg; port = $Port } | ConvertTo-Json |
        Set-Content -LiteralPath (Join-Path $LogDir 'install-result.json') -Encoding UTF8
    exit 1
}

Log "=== ProjectManager setup started (app=$AppDir, data=$DataDir, port=$Port) ==="

# ---------- 1. prerequisites ----------
$principal = New-Object Security.Principal.WindowsPrincipal([Security.Principal.WindowsIdentity]::GetCurrent())
if (-not $principal.IsInRole([Security.Principal.WindowsBuiltInRole]::Administrator)) {
    Fail 'Administrator rights are required to register the service.'
}

$JavaExe = Join-Path $AppDir 'runtime\bin\java.exe'
$JarPath = Join-Path $AppDir 'pmb.jar'
if (-not (Test-Path -LiteralPath $JavaExe)) { Fail "Bundled runtime not found: $JavaExe" }
if (-not (Test-Path -LiteralPath $JarPath)) { Fail "Application jar not found: $JarPath" }

if ($Port -lt 1024 -or $Port -gt 65535) { Fail "Port $Port is out of range (1024-65535)." }
$busy = Get-NetTCPConnection -LocalPort $Port -State Listen -ErrorAction SilentlyContinue
if ($busy) {
    $owner = (Get-Process -Id ($busy | Select-Object -First 1 -ExpandProperty OwningProcess) -ErrorAction SilentlyContinue).ProcessName
    Fail "Port $Port is already in use by '$owner'. Choose another port and run the installer again."
}

# ---------- 2. directories ----------
foreach ($d in @($DataDir, $LogDir)) {
    if (-not (Test-Path -LiteralPath $d)) { New-Item -ItemType Directory -Path $d -Force | Out-Null }
}
# SYSTEM runs the service; administrators keep full access; normal users do not need file access.
& icacls.exe $DataDir /grant '*S-1-5-18:(OI)(CI)F' /grant '*S-1-5-32-544:(OI)(CI)F' /T /Q | Out-Null
Log "data directory ready: $DataDir"

# ---------- 2b. adopt the database of an earlier setup ----------
# Releases up to 1.2.5 were installed by script and kept their database in %ProgramData%\pmb\data.
# When this installation has no database yet, that one is taken over; files are copied, never moved.
function Import-LegacyData {
    param([string]$TargetDir, [string[]]$Sources)
    $targetDb = Join-Path $TargetDir 'prjmngbom.db'
    if (Test-Path -LiteralPath $targetDb) { return $null }
    foreach ($src in $Sources) {
        if (-not $src) { continue }
        $srcDb = Join-Path $src 'prjmngbom.db'
        if (-not (Test-Path -LiteralPath $srcDb)) { continue }
        # A live instance may hold the file; a copy of a database being written to can be inconsistent,
        # so wait for exclusive access instead of copying blind.
        $free = $false
        for ($i = 0; $i -lt 15; $i++) {
            try {
                $fs = [IO.File]::Open($srcDb, [IO.FileMode]::Open, [IO.FileAccess]::ReadWrite, [IO.FileShare]::None)
                $fs.Close()
                $fs.Dispose()
                $free = $true
                break
            } catch {
                Start-Sleep -Milliseconds 800
            }
        }
        if (-not $free) {
            Log "earlier data found at $src but still in use; stop that old service and run setup again to keep it" 'Yellow'
            continue
        }
        foreach ($suffix in @('', '-wal', '-shm')) {
            $from = $srcDb + $suffix
            if (Test-Path -LiteralPath $from) { Copy-Item -LiteralPath $from -Destination ($targetDb + $suffix) -Force }
        }
        Log "existing database taken over from $src" 'Green'
        return $src
    }
    return $null
}

$LegacyDirs = @(
    (Join-Path $env:ProgramData 'pmb\data'),
    (Join-Path $env:ProgramData 'PrjMngBOM\data'),
    (Join-Path $env:ProgramData 'ProjectManager\pmb\data')
)
$Adopted = Import-LegacyData -TargetDir $DataDir -Sources $LegacyDirs
if ($Adopted) {
    Log "this install now uses the data that was in $Adopted; the old copy is left untouched" 'Green'
}

$dbExisted = Test-Path -LiteralPath (Join-Path $DataDir 'prjmngbom.db')

# ---------- 2c. administrator password requested by the setup wizard ----------
# The password is handed over as a file next to the database; the application applies it once at startup
# and deletes it, so it also works on an upgrade whose current password nobody knows any more.
$pwdRequested = ''
if ($PassFile -and (Test-Path -LiteralPath $PassFile)) {
    $pwdRequested = (Get-Content -LiteralPath $PassFile -Raw -Encoding UTF8).Trim()
    Remove-Item -LiteralPath $PassFile -Force -ErrorAction SilentlyContinue
    if ($pwdRequested.Length -lt 8) {
        Log 'the supplied password is shorter than 8 characters, it will be ignored' 'Yellow'
        $pwdRequested = ''
    } else {
        $resetFile = Join-Path $DataDir 'reset-admin-password.txt'
        [IO.File]::WriteAllText($resetFile, $pwdRequested, (New-Object Text.UTF8Encoding($false)))
        Log 'administrator password handed to the application, it is applied when the service starts'
    }
}

# ---------- 3. scheduled task ----------
$appLog = Join-Path $LogDir 'pmb.log'
$argLine = '-Xms128m -Xmx512m -XX:+UseSerialGC -Dfile.encoding=UTF-8 -Duser.timezone=Asia/Shanghai ' +
           "-Dlogging.file.name=`"$appLog`" " +
           "-DPMB_PORT=$Port -DPMB_HOST=0.0.0.0 -DPMB_PROFILE=sqlite -DPMB_DEMO=true " +
           "-DPMB_DATA_DIR=`"$DataDir`" " +
           "-jar `"$JarPath`""

$action = New-ScheduledTaskAction -Execute $JavaExe -Argument $argLine -WorkingDirectory $AppDir
$trigger = New-ScheduledTaskTrigger -AtStartup
$taskPrincipal = New-ScheduledTaskPrincipal -UserId 'SYSTEM' -LogonType ServiceAccount -RunLevel Highest
$settings = New-ScheduledTaskSettingsSet -AllowStartIfOnBatteries -DontStopIfGoingOnBatteries `
    -StartWhenAvailable -RestartCount 999 -RestartInterval (New-TimeSpan -Minutes 1) `
    -ExecutionTimeLimit ([TimeSpan]::Zero) -MultipleInstances IgnoreNew

if (Get-ScheduledTask -TaskName $TaskName -ErrorAction SilentlyContinue) {
    Log "existing service found, restarting it"
    Stop-ScheduledTask -TaskName $TaskName -ErrorAction SilentlyContinue
    Start-Sleep -Seconds 2
    Unregister-ScheduledTask -TaskName $TaskName -Confirm:$false
}
Register-ScheduledTask -TaskName $TaskName -Action $action -Trigger $trigger -Principal $taskPrincipal `
    -Settings $settings -Description 'Project management with BOM cost accounting' | Out-Null
Log 'service registered (SYSTEM, starts at boot, restarts on failure)' 'Green'

Start-ScheduledTask -TaskName $TaskName
Log 'service starting, waiting for the web interface...'

# ---------- 4. health check ----------
$url = "http://127.0.0.1:$Port/api/auth/me"
$up = $false
for ($i = 0; $i -lt 45; $i++) {
    Start-Sleep -Seconds 2
    try {
        if ((Invoke-WebRequest $url -UseBasicParsing -TimeoutSec 5).StatusCode -eq 200) { $up = $true; break }
    } catch { }
}
if (-not $up) {
    Log 'the service did not answer within 90 seconds; see logs\pmb.log' 'Yellow'
    Get-Content -LiteralPath $appLog -Tail 20 -Encoding UTF8 -ErrorAction SilentlyContinue | Out-Null
    Fail "The service did not start. Check $appLog"
}
Log 'web interface is up' 'Green'

# ---------- 5. administrator password ----------
$pwdState = 'kept'
$pwdNote = ''
$resetFile = Join-Path $DataDir 'reset-admin-password.txt'
if ($pwdRequested) {
    # The application deletes the file once it has applied the password; if it is still there, it did not.
    $applied = $false
    for ($i = 0; $i -lt 10; $i++) {
        if (-not (Test-Path -LiteralPath $resetFile)) { $applied = $true; break }
        Start-Sleep -Milliseconds 500
    }
    if ($applied) {
        $pwdState = 'set'
        $pwdNote = if ($dbExisted) { 'The administrator password was changed.' } else { 'Administrator password applied.' }
        Log 'administrator password applied' 'Green'
    } else {
        $pwdState = 'failed'
        $pwdNote = 'The new password could not be applied automatically; sign in with the current password and change it in Settings.'
        Log "the application did not pick up $resetFile" 'Yellow'
    }
} elseif ($dbExisted) {
    $pwdState = 'kept'
    $pwdNote = 'Existing data found: the current password was kept.'
    Log 'existing database detected, password left unchanged' 'Yellow'
} else {
    $pwdState = 'kept'
    $pwdNote = 'No password was supplied: sign in with admin / admin123 and change it right away.'
    Log 'no password supplied by the setup wizard' 'Yellow'
}

# ---------- 6. firewall ----------
if (-not $NoFirewall) {
    try {
        $ruleName = "ProjectManager ($Port)"
        Remove-NetFirewallRule -DisplayName $ruleName -ErrorAction SilentlyContinue
        New-NetFirewallRule -DisplayName $ruleName -Direction Inbound -Protocol TCP -LocalPort $Port `
            -Action Allow -Profile Domain,Private -Description 'Project management with BOM cost accounting' | Out-Null
        Log "firewall opened for TCP $Port (domain/private networks)"
    } catch {
        Log "firewall rule skipped: $($_.Exception.Message)" 'Yellow'
    }
}

# ---------- 7. result ----------
$ips = @(Get-NetIPAddress -AddressFamily IPv4 -ErrorAction SilentlyContinue |
    Where-Object { $_.IPAddress -notlike '127.*' -and $_.IPAddress -notlike '169.254.*' } |
    Select-Object -ExpandProperty IPAddress)
@{
    ok           = $true
    port         = $Port
    password     = $pwdState
    note         = $pwdNote
    url          = "http://127.0.0.1:$Port"
    lan          = $ips
    app_dir      = $AppDir
    data_dir     = $DataDir
    task_name    = $TaskName
} | ConvertTo-Json -Depth 3 | Set-Content -LiteralPath (Join-Path $LogDir 'install-result.json') -Encoding UTF8

Log '=== setup finished successfully ===' 'Green'
exit 0
